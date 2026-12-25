//! Desktop OS helpers shared with the desktop UI via UniFFI.
use crate::{HttpController, Operation, tun};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::VecDeque,
    io::{ErrorKind, Read, Write},
    path::{Path, PathBuf},
    process::Stdio,
    sync::{Arc, Mutex},
    time::Duration,
};
use tokio::{
    io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader},
    process::Command,
    sync::{oneshot, watch},
};

const MAX_VALIDATION_ERROR_BYTES: usize = 4096;
const MAX_VALIDATION_ERROR_CHARS: usize = 240;
const TUN_PROFILE_MAX_BYTES: usize = 2 * 1024 * 1024;
const MANUAL_HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(60);
const MANUAL_READY_TIMEOUT: Duration = Duration::from_secs(60);
const MANUAL_STOP_TIMEOUT: Duration = Duration::from_secs(3);
const CHECK_PROFILE_TIMEOUT: Duration = Duration::from_secs(15);
const DOWNLOAD_SUBSCRIPTION_TIMEOUT: Duration = Duration::from_secs(60);
const SERVICE_HELPER_TIMEOUT: Duration = Duration::from_secs(50);
const SERVICE_MANAGE_TIMEOUT: Duration = Duration::from_secs(180);

#[cfg(unix)]
const MANAGE_UNIX_SCRIPT: &str =
    include_str!("../../../desktop-app/src/main/resources/service/manage-unix.sh");
#[cfg(windows)]
const MANAGE_WINDOWS_SCRIPT: &str =
    include_str!("../../../desktop-app/src/main/resources/service/manage-windows.ps1");

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum DesktopError {
    #[error("Configuration file not found: {path}")]
    MissingProfile { path: String },
    #[error("{detail:?}")]
    StartupExit { detail: Option<String> },
    #[error("Timed out waiting for the core")]
    StartupTimeout,
    #[error("Core exited")]
    CoreExit {
        code: Option<i32>,
        detail: Option<String>,
    },
    #[error("{detail}")]
    Validation { detail: String },
    #[error("Invalid profile")]
    InvalidProfile,
    #[error("TUN profiles are limited to 2 MiB")]
    ProfileSizeLimit,
    #[error("Install and open the Wings MSI under Program Files before setting up TUN")]
    MsiRequired,
    #[error("Timed out waiting for the TUN service or authorization prompt")]
    ServiceTimeout,
    #[error("TUN service operation failed")]
    ServiceFailure { detail: Option<String> },
    #[error("{reason}")]
    Io { reason: String },
}

impl From<std::io::Error> for DesktopError {
    fn from(error: std::io::Error) -> Self {
        Self::Io {
            reason: error.to_string(),
        }
    }
}

#[derive(Debug, Clone, Deserialize, uniffi::Record)]
pub struct DesktopSessionInfo {
    pub port: u16,
    pub secret: String,
    pub endpoints: Vec<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LocalFileInfo {
    pub absolute_path: String,
    pub name: String,
    pub size: u64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct StagedSubscription {
    pub folder_path: String,
    pub file_path: String,
}

#[derive(Debug, Clone, Default)]
struct CoreExitOutcome {
    code: Option<i32>,
    detail: Option<String>,
}

#[derive(uniffi::Object)]
pub struct DesktopCoreHandle {
    session: DesktopSessionInfo,
    stop_tx: Mutex<Option<oneshot::Sender<()>>>,
    exit_rx: watch::Receiver<Option<CoreExitOutcome>>,
}

#[uniffi::export(async_runtime = "tokio")]
impl DesktopCoreHandle {
    #[uniffi::constructor]
    pub async fn start(executable: String, profile: String) -> Result<Arc<Self>, DesktopError> {
        let abs_profile = absolute_path(&profile)?;
        if !std::fs::metadata(&abs_profile).is_ok_and(|meta| meta.is_file()) {
            return Err(DesktopError::MissingProfile {
                path: abs_profile.to_string_lossy().into_owned(),
            });
        }
        let parent = abs_profile.parent().ok_or_else(|| DesktopError::Io {
            reason: "Profile has no parent directory".into(),
        })?;
        let mut child = Command::new(&executable)
            .arg(&abs_profile)
            .current_dir(parent)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true)
            .spawn()?;

        let stdin = child.stdin.take();
        let stdout = child.stdout.take().ok_or_else(|| DesktopError::Io {
            reason: "Missing core stdout pipe".into(),
        })?;
        let stderr = child.stderr.take().ok_or_else(|| DesktopError::Io {
            reason: "Missing core stderr pipe".into(),
        })?;

        let stderr_task = tokio::spawn(async move {
            let mut reader = BufReader::new(stderr);
            let mut tail = VecDeque::<String>::with_capacity(6);
            let mut buf = Vec::new();
            loop {
                buf.clear();
                match reader.read_until(b'\n', &mut buf).await {
                    Ok(0) | Err(_) => break,
                    Ok(_) => {
                        let line = String::from_utf8_lossy(&buf);
                        let line = line.trim_end_matches(['\r', '\n']);
                        if tail.len() == 6 {
                            tail.pop_front();
                        }
                        tail.push_back(line.chars().take(500).collect());
                    }
                }
            }
            tail.into_iter().collect::<Vec<_>>().join("\n")
        });

        let mut stdout_reader = BufReader::new(stdout);
        let mut line = String::new();
        let handshake =
            tokio::time::timeout(MANUAL_HANDSHAKE_TIMEOUT, stdout_reader.read_line(&mut line))
                .await;
        match handshake {
            Ok(Ok(0)) => {
                drop(stdin);
                let _ = child.wait().await;
                let stderr_text = stderr_task.await.unwrap_or_default();
                return Err(DesktopError::StartupExit {
                    detail: non_blank(stderr_text),
                });
            }
            Ok(Ok(_)) => {}
            Ok(Err(error)) => {
                let _ = child.kill().await;
                let _ = child.wait().await;
                return Err(error.into());
            }
            Err(_) => {
                let _ = child.kill().await;
                let _ = child.wait().await;
                return Err(DesktopError::StartupTimeout);
            }
        }

        let session: DesktopSessionInfo =
            serde_json::from_str(line.trim()).map_err(|error| DesktopError::Io {
                reason: error.to_string(),
            })?;

        let (stop_tx, stop_rx) = oneshot::channel::<()>();
        let (exit_tx, exit_rx) = watch::channel::<Option<CoreExitOutcome>>(None);
        tokio::spawn(async move {
            // Keep stdout pipe open/drained so the child never hits EPIPE on writes.
            let stdout_drain = tokio::spawn(async move {
                let mut sink = tokio::io::sink();
                let _ = tokio::io::copy(&mut stdout_reader, &mut sink).await;
            });
            let status = tokio::select! {
                res = child.wait() => res.ok(),
                _ = stop_rx => {
                    drop(stdin);
                    match tokio::time::timeout(MANUAL_STOP_TIMEOUT, child.wait()).await {
                        Ok(res) => res.ok(),
                        Err(_) => {
                            let _ = child.kill().await;
                            child.wait().await.ok()
                        }
                    }
                }
            };
            let _ = stdout_drain.await;
            let stderr_text = stderr_task.await.unwrap_or_default();
            let detail = non_blank(stderr_text);
            let code = status.and_then(|s| s.code());
            let _ = exit_tx.send(Some(CoreExitOutcome { code, detail }));
        });

        let handle = Arc::new(Self {
            session,
            stop_tx: Mutex::new(Some(stop_tx)),
            exit_rx,
        });

        let controller =
            HttpController::loopback(handle.session.port, handle.session.secret.clone());
        let ready = tokio::time::timeout(MANUAL_READY_TIMEOUT, async {
            let mut rx = handle.exit_rx.clone();
            loop {
                if rx.borrow().is_some() {
                    return false;
                }
                if controller.execute(Operation::Version).await.is_ok() {
                    return true;
                }
                tokio::select! {
                    _ = tokio::time::sleep(Duration::from_millis(100)) => {}
                    changed = rx.changed() => {
                        if changed.is_err() || rx.borrow().is_some() {
                            return false;
                        }
                    }
                }
            }
        })
        .await;

        match ready {
            Ok(true) => Ok(handle),
            Ok(false) => {
                let outcome = handle.exit_rx.borrow().clone().unwrap_or_default();
                Err(DesktopError::CoreExit {
                    code: outcome.code,
                    detail: outcome.detail,
                })
            }
            Err(_) => {
                handle.stop().await;
                Err(DesktopError::StartupTimeout)
            }
        }
    }

    pub fn session_info(&self) -> DesktopSessionInfo {
        self.session.clone()
    }

    pub async fn wait_exit(&self) -> Result<(), DesktopError> {
        let mut rx = self.exit_rx.clone();
        while rx.borrow().is_none() {
            if rx.changed().await.is_err() {
                break;
            }
        }
        let outcome = rx.borrow().clone().unwrap_or_default();
        Err(DesktopError::CoreExit {
            code: outcome.code,
            detail: outcome.detail,
        })
    }

    pub async fn stop(&self) {
        if let Ok(mut guard) = self.stop_tx.lock()
            && let Some(tx) = guard.take()
        {
            let _ = tx.send(());
        }
        let mut rx = self.exit_rx.clone();
        while rx.borrow().is_none() {
            if rx.changed().await.is_err() {
                break;
            }
        }
    }
}

impl Drop for DesktopCoreHandle {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.stop_tx.lock()
            && let Some(tx) = guard.take()
        {
            let _ = tx.send(());
        }
    }
}

#[derive(Debug, Clone)]
enum ProfileTaskOutcome {
    Success(u64),
    Validation(String),
    InvalidProfile,
    Cancelled,
}

#[derive(uniffi::Object)]
pub struct DesktopProfileTask {
    cancel_tx: Mutex<Option<oneshot::Sender<()>>>,
    done_rx: watch::Receiver<Option<ProfileTaskOutcome>>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct DownloadRequest {
    url: String,
    user_agent: String,
    proxy_url: Option<String>,
}

#[uniffi::export(async_runtime = "tokio")]
impl DesktopProfileTask {
    #[uniffi::constructor]
    pub async fn check_profile(
        executable: String,
        file_path: String,
        tun: bool,
        remote: bool,
    ) -> Result<Arc<Self>, DesktopError> {
        let path = PathBuf::from(&file_path);
        if !std::fs::metadata(&path).is_ok_and(|meta| meta.is_file()) {
            return Err(DesktopError::MissingProfile { path: file_path });
        }
        let mut args = vec![
            "--check-profile".to_owned(),
            file_path.clone(),
            if tun { "tun" } else { "manual" }.to_owned(),
        ];
        if remote {
            args.push("remote".to_owned());
        }
        Self::spawn_task(executable, path, args, None, CHECK_PROFILE_TIMEOUT).await
    }

    #[uniffi::constructor]
    pub async fn download_subscription(
        executable: String,
        file_path: String,
        url: String,
        user_agent: String,
        proxy_url: Option<String>,
        tun: bool,
    ) -> Result<Arc<Self>, DesktopError> {
        let validated_url = validate_subscription_url(&url)?;
        let validated_proxy = match proxy_url {
            Some(proxy) => sanitize_proxy_url(&proxy)?,
            None => None,
        };
        let path = PathBuf::from(&file_path);
        if !std::fs::metadata(&path).is_ok_and(|meta| meta.is_file()) {
            return Err(DesktopError::MissingProfile { path: file_path });
        }
        // Subscription URLs and download options must never appear in the command line.
        let payload = serde_json::to_string(&DownloadRequest {
            url: validated_url,
            user_agent,
            proxy_url: validated_proxy,
        })
        .map_err(|_| DesktopError::InvalidProfile)?;
        let args = vec![
            "--download-subscription".to_owned(),
            file_path,
            if tun { "tun" } else { "manual" }.to_owned(),
        ];
        Self::spawn_task(
            executable,
            path,
            args,
            Some(format!("{payload}\n")),
            DOWNLOAD_SUBSCRIPTION_TIMEOUT,
        )
        .await
    }

    pub async fn await_result(&self) -> Result<u64, DesktopError> {
        let mut rx = self.done_rx.clone();
        while rx.borrow().is_none() {
            if rx.changed().await.is_err() {
                return Err(DesktopError::InvalidProfile);
            }
        }
        match rx
            .borrow()
            .clone()
            .unwrap_or(ProfileTaskOutcome::InvalidProfile)
        {
            ProfileTaskOutcome::Success(size) => Ok(size),
            ProfileTaskOutcome::Validation(detail) => Err(DesktopError::Validation { detail }),
            ProfileTaskOutcome::InvalidProfile | ProfileTaskOutcome::Cancelled => {
                Err(DesktopError::InvalidProfile)
            }
        }
    }

    pub async fn cancel_and_wait(&self) {
        if let Ok(mut guard) = self.cancel_tx.lock()
            && let Some(tx) = guard.take()
        {
            let _ = tx.send(());
        }
        let mut rx = self.done_rx.clone();
        while rx.borrow().is_none() {
            if rx.changed().await.is_err() {
                break;
            }
        }
    }
}

impl DesktopProfileTask {
    async fn spawn_task(
        executable: String,
        file: PathBuf,
        args: Vec<String>,
        stdin_payload: Option<String>,
        timeout: Duration,
    ) -> Result<Arc<Self>, DesktopError> {
        let parent = file.parent().ok_or_else(|| DesktopError::Io {
            reason: "Profile has no parent directory".into(),
        })?;
        let mut child = Command::new(&executable)
            .args(&args)
            .current_dir(parent)
            .stdin(Stdio::piped())
            .stdout(Stdio::null())
            .stderr(Stdio::piped())
            .kill_on_drop(true)
            .spawn()?;

        let stdin = child.stdin.take();
        let stderr = child.stderr.take();
        let stderr_task = tokio::spawn(async move {
            let Some(stream) = stderr else {
                return Vec::new();
            };
            let mut buf = Vec::new();
            let _ = stream
                .take(MAX_VALIDATION_ERROR_BYTES as u64)
                .read_to_end(&mut buf)
                .await;
            buf
        });

        let (cancel_tx, cancel_rx) = oneshot::channel::<()>();
        let (done_tx, done_rx) = watch::channel::<Option<ProfileTaskOutcome>>(None);

        tokio::spawn(async move {
            if let Some(mut pipe) = stdin {
                if let Some(payload) = stdin_payload {
                    let _ = pipe.write_all(payload.as_bytes()).await;
                    let _ = pipe.shutdown().await;
                }
                drop(pipe);
            }

            let wait_result = tokio::select! {
                res = tokio::time::timeout(timeout, child.wait()) => Some(res),
                _ = cancel_rx => None,
            };

            let outcome = match wait_result {
                None => {
                    let _ = child.kill().await;
                    let _ = child.wait().await;
                    let _ = stderr_task.await;
                    ProfileTaskOutcome::Cancelled
                }
                Some(Err(_)) => {
                    let _ = child.kill().await;
                    let _ = child.wait().await;
                    let _ = stderr_task.await;
                    ProfileTaskOutcome::InvalidProfile
                }
                Some(Ok(Ok(status))) if status.success() => {
                    let _ = stderr_task.await;
                    match std::fs::metadata(&file) {
                        Ok(meta) => ProfileTaskOutcome::Success(meta.len()),
                        Err(_) => ProfileTaskOutcome::InvalidProfile,
                    }
                }
                Some(Ok(_)) => {
                    let stderr_bytes = tokio::time::timeout(Duration::from_secs(1), stderr_task)
                        .await
                        .ok()
                        .and_then(|res| res.ok())
                        .unwrap_or_default();
                    let stderr_text = String::from_utf8_lossy(&stderr_bytes);
                    match extract_validation_detail(&stderr_text) {
                        Some(detail) => ProfileTaskOutcome::Validation(detail),
                        None => ProfileTaskOutcome::InvalidProfile,
                    }
                }
            };
            let _ = done_tx.send(Some(outcome));
        });

        Ok(Arc::new(Self {
            cancel_tx: Mutex::new(Some(cancel_tx)),
            done_rx,
        }))
    }
}

impl Drop for DesktopProfileTask {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.cancel_tx.lock()
            && let Some(tx) = guard.take()
        {
            let _ = tx.send(());
        }
    }
}

#[uniffi::export]
pub fn desktop_read_profile_index(directory: String) -> Result<Option<String>, DesktopError> {
    let index = Path::new(&directory).join("profiles.json");
    match std::fs::read_to_string(&index) {
        Ok(text) => Ok(Some(text)),
        Err(error) if error.kind() == ErrorKind::NotFound => Ok(None),
        Err(error) => Err(error.into()),
    }
}

#[uniffi::export]
pub fn desktop_write_profile_index(directory: String, content: String) -> Result<(), DesktopError> {
    let dir = Path::new(&directory);
    ensure_private_dir(dir)?;
    let mut temp = tempfile::Builder::new()
        .prefix("profiles-")
        .suffix(".tmp")
        .tempfile_in(dir)?;
    temp.write_all(content.as_bytes())?;
    temp.as_file().sync_all()?;
    temp.persist(dir.join("profiles.json"))
        .map_err(|err| DesktopError::Io {
            reason: err.error.to_string(),
        })?;
    Ok(())
}

#[uniffi::export]
pub fn desktop_inspect_file(path: String) -> Result<LocalFileInfo, DesktopError> {
    let abs = absolute_path(&path)?;
    let meta = std::fs::metadata(&abs).map_err(|_| DesktopError::MissingProfile {
        path: abs.to_string_lossy().into_owned(),
    })?;
    if !meta.is_file() {
        return Err(DesktopError::MissingProfile {
            path: abs.to_string_lossy().into_owned(),
        });
    }
    let name = abs
        .file_name()
        .map(|value| value.to_string_lossy().into_owned())
        .unwrap_or_default();
    Ok(LocalFileInfo {
        absolute_path: abs.to_string_lossy().into_owned(),
        name,
        size: meta.len(),
    })
}

#[uniffi::export]
pub fn desktop_file_size(path: String) -> u64 {
    std::fs::metadata(path).map(|meta| meta.len()).unwrap_or(0)
}

#[uniffi::export]
pub fn desktop_prepare_subscription_file(
    directory: String,
    profile_id: String,
) -> Result<StagedSubscription, DesktopError> {
    let dir = Path::new(&directory);
    ensure_private_dir(dir)?;
    let folder = download_folder(dir, &profile_id)?;
    ensure_private_dir(&folder)?;
    let (_file, file_path) = tempfile::Builder::new()
        .prefix("download-")
        .suffix(".yaml")
        .tempfile_in(&folder)?
        .keep()
        .map_err(|err| DesktopError::Io {
            reason: err.error.to_string(),
        })?;
    Ok(StagedSubscription {
        folder_path: folder.to_string_lossy().into_owned(),
        file_path: file_path.to_string_lossy().into_owned(),
    })
}

#[uniffi::export]
pub fn desktop_delete_download(
    directory: String,
    profile_id: String,
    file_path: String,
) -> Result<(), DesktopError> {
    let dir = Path::new(&directory);
    let folder = download_folder(dir, &profile_id)?;
    let file = Path::new(&file_path);
    let matches_pattern = file.parent() == Some(folder.as_path())
        && file
            .file_name()
            .and_then(|name| name.to_str())
            .is_some_and(|name| name.starts_with("download-") && name.ends_with(".yaml"));
    if matches_pattern {
        let _ = std::fs::remove_file(file);
        let _ = std::fs::remove_dir(&folder);
    }
    Ok(())
}

#[uniffi::export]
pub fn desktop_cleanup_staged_download(file_path: String, remove_folder: bool) {
    let file = Path::new(&file_path);
    remove_with_retry(file, false);
    if remove_folder && let Some(parent) = file.parent() {
        remove_with_retry(parent, true);
    }
}

#[uniffi::export]
pub fn desktop_file_sha256(path: String) -> Result<String, DesktopError> {
    file_sha256(Path::new(&path))
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn desktop_tun_start(file_path: String, name: String) -> Result<String, DesktopError> {
    let path = PathBuf::from(file_path);
    let profile = tokio::task::spawn_blocking(move || read_tun_profile(&path))
        .await
        .map_err(|error| DesktopError::Io {
            reason: error.to_string(),
        })??;
    let payload = serde_json::json!({
        "op": "start",
        "profile": profile,
        "name": name,
    });
    let reply_bytes = tun::request(payload.to_string().as_bytes())
        .await
        .map_err(|error| DesktopError::ServiceFailure {
            detail: Some(format!("{error:#}")),
        })?;
    let reply: serde_json::Value =
        serde_json::from_slice(&reply_bytes).map_err(|error| DesktopError::ServiceFailure {
            detail: Some(error.to_string()),
        })?;
    if let Some(error) = reply.get("error").and_then(|value| value.as_str()) {
        return Err(DesktopError::ServiceFailure {
            detail: Some(error.to_owned()),
        });
    }
    reply
        .get("ok")
        .map(|value| value.to_string())
        .ok_or(DesktopError::ServiceFailure { detail: None })
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn desktop_tun_manage(core_path: String, install: bool) -> Result<(), DesktopError> {
    let action = if install { "install" } else { "uninstall" };
    #[cfg(windows)]
    {
        manage_windows(&core_path, action, install).await
    }
    #[cfg(unix)]
    {
        manage_unix(&core_path, action).await
    }
}

#[cfg(unix)]
async fn manage_unix(core_path: &str, action: &str) -> Result<(), DesktopError> {
    let uid = run_helper("/usr/bin/id", &["-u"], SERVICE_HELPER_TIMEOUT)
        .await?
        .trim()
        .to_owned();
    let core = PathBuf::from(core_path);
    let core_for_hash = core.clone();
    let digest = tokio::task::spawn_blocking(move || file_sha256(&core_for_hash))
        .await
        .map_err(|error| DesktopError::Io {
            reason: error.to_string(),
        })??;
    let abs_core = absolute_path(core_path)?;
    let abs_core_str = abs_core.to_string_lossy().into_owned();
    let script_args = vec![
        "/bin/sh".to_owned(),
        "-c".to_owned(),
        MANAGE_UNIX_SCRIPT.to_owned(),
        "wings-tun".to_owned(),
        action.to_owned(),
        uid,
        abs_core_str,
        digest,
    ];
    if cfg!(target_os = "macos") {
        let authorize = concat!(
            "on run argv\n",
            "\tset cmd to \"\"\n",
            "\trepeat with a in argv\n",
            "\t\tset cmd to cmd & \" \" & quoted form of a\n",
            "\tend repeat\n",
            "\tdo shell script cmd with administrator privileges\n",
            "end run"
        );
        let mut args = vec!["-e".to_owned(), authorize.to_owned(), "--".to_owned()];
        args.extend(script_args);
        let arg_refs: Vec<&str> = args.iter().map(String::as_str).collect();
        run_helper("/usr/bin/osascript", &arg_refs, SERVICE_MANAGE_TIMEOUT).await?;
    } else {
        let arg_refs: Vec<&str> = script_args.iter().map(String::as_str).collect();
        run_helper("/usr/bin/pkexec", &arg_refs, SERVICE_MANAGE_TIMEOUT).await?;
    }
    Ok(())
}

#[cfg(windows)]
async fn manage_windows(core_path: &str, action: &str, install: bool) -> Result<(), DesktopError> {
    if install {
        let program_files = std::env::var_os("ProgramFiles").ok_or(DesktopError::MsiRequired)?;
        let packaged = PathBuf::from(program_files)
            .join("Wings")
            .join("app")
            .join("resources")
            .join("wings-desktop-core.exe");
        let canonical_core =
            std::fs::canonicalize(core_path).map_err(|_| DesktopError::MsiRequired)?;
        let canonical_packaged =
            std::fs::canonicalize(&packaged).map_err(|_| DesktopError::MsiRequired)?;
        if canonical_core != canonical_packaged {
            return Err(DesktopError::MsiRequired);
        }
    }
    let system_root =
        std::env::var_os("SystemRoot").ok_or(DesktopError::ServiceFailure { detail: None })?;
    let system = PathBuf::from(system_root).join("System32");
    let whoami = system.join("whoami.exe");
    let whoami_out = run_helper(
        &whoami.to_string_lossy(),
        &["/user", "/fo", "csv", "/nh"],
        SERVICE_HELPER_TIMEOUT,
    )
    .await?;
    let sid =
        extract_windows_sid(&whoami_out).ok_or(DesktopError::ServiceFailure { detail: None })?;
    let ps = system
        .join("WindowsPowerShell")
        .join("v1.0")
        .join("powershell.exe");
    let elevated = encode_utf16le_base64(&format!(
        "& {{\n{MANAGE_WINDOWS_SCRIPT}\n}} '{action}' '{sid}'"
    ));
    let launch = format!(
        "try {{ exit (Start-Process -FilePath ([Diagnostics.Process]::GetCurrentProcess().MainModule.FileName) \
         -ArgumentList '-NoProfile -NonInteractive -EncodedCommand {elevated}' \
         -Verb RunAs -WindowStyle Hidden -Wait -PassThru).ExitCode }} catch {{ Write-Error $_; exit 1 }}"
    );
    let encoded_launch = encode_utf16le_base64(&launch);
    run_helper(
        &ps.to_string_lossy(),
        &[
            "-NoProfile",
            "-NonInteractive",
            "-EncodedCommand",
            &encoded_launch,
        ],
        SERVICE_MANAGE_TIMEOUT,
    )
    .await?;
    Ok(())
}

async fn run_helper(
    program: &str,
    args: &[&str],
    timeout: Duration,
) -> Result<String, DesktopError> {
    let mut child = Command::new(program)
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true)
        .spawn()?;

    let stdout = child.stdout.take();
    let stderr = child.stderr.take();
    let out_task = tokio::spawn(async move {
        let mut buf = Vec::new();
        if let Some(mut stream) = stdout {
            let _ = stream.read_to_end(&mut buf).await;
        }
        buf
    });
    let err_task = tokio::spawn(async move {
        let mut buf = Vec::new();
        if let Some(mut stream) = stderr {
            let _ = stream.read_to_end(&mut buf).await;
        }
        buf
    });

    let status = match tokio::time::timeout(timeout, child.wait()).await {
        Ok(Ok(status)) => status,
        Ok(Err(error)) => return Err(error.into()),
        Err(_) => {
            let _ = child.kill().await;
            let _ = child.wait().await;
            return Err(DesktopError::ServiceTimeout);
        }
    };

    let out_bytes = out_task.await.unwrap_or_default();
    let err_bytes = err_task.await.unwrap_or_default();
    let out_text = String::from_utf8_lossy(&out_bytes).trim().to_owned();
    let err_text = String::from_utf8_lossy(&err_bytes).trim().to_owned();

    if !status.success() {
        let combined = match (out_text.is_empty(), err_text.is_empty()) {
            (false, false) => format!("{out_text}\n{err_text}"),
            (false, true) => out_text,
            (true, false) => err_text,
            (true, true) => String::new(),
        };
        let detail = non_blank(combined.chars().take(1200).collect());
        return Err(DesktopError::ServiceFailure { detail });
    }
    Ok(out_text)
}

fn read_tun_profile(path: &Path) -> Result<String, DesktopError> {
    let file = std::fs::File::open(path)?;
    let mut bytes = Vec::new();
    file.take((TUN_PROFILE_MAX_BYTES + 1) as u64)
        .read_to_end(&mut bytes)?;
    if bytes.len() > TUN_PROFILE_MAX_BYTES {
        return Err(DesktopError::ProfileSizeLimit);
    }
    String::from_utf8(bytes).map_err(|error| DesktopError::Io {
        reason: error.to_string(),
    })
}

fn file_sha256(path: &Path) -> Result<String, DesktopError> {
    let mut file = std::fs::File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let count = file.read(&mut buf)?;
        if count == 0 {
            break;
        }
        hasher.update(&buf[..count]);
    }
    Ok(hex::encode(hasher.finalize()))
}

fn ensure_private_dir(path: &Path) -> Result<(), DesktopError> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::DirBuilderExt;
        std::fs::DirBuilder::new()
            .recursive(true)
            .mode(0o700)
            .create(path)?;
    }
    #[cfg(not(unix))]
    {
        std::fs::create_dir_all(path)?;
    }
    Ok(())
}

fn download_folder(directory: &Path, profile_id: &str) -> Result<PathBuf, DesktopError> {
    let parsed = uuid::Uuid::parse_str(profile_id).map_err(|_| DesktopError::InvalidProfile)?;
    if parsed.hyphenated().to_string() != profile_id {
        return Err(DesktopError::InvalidProfile);
    }
    let folder = directory.join(profile_id);
    if let Ok(meta) = std::fs::symlink_metadata(&folder)
        && meta.file_type().is_symlink()
    {
        return Err(DesktopError::InvalidProfile);
    }
    Ok(folder)
}

fn remove_with_retry(path: &Path, is_dir: bool) {
    // Windows may briefly retain the killed child's working directory after exit.
    for attempt in 0..6 {
        let removed = if is_dir {
            std::fs::remove_dir(path)
        } else {
            std::fs::remove_file(path)
        };
        match removed {
            Ok(()) => return,
            Err(error) if error.kind() == ErrorKind::NotFound => return,
            Err(_) if attempt < 5 => std::thread::sleep(Duration::from_millis(10)),
            Err(_) => return,
        }
    }
}

fn absolute_path(path: &str) -> Result<PathBuf, DesktopError> {
    Ok(std::path::absolute(path)?)
}

fn validate_subscription_url(url: &str) -> Result<String, DesktopError> {
    let trimmed = url.trim();
    if trimmed.is_empty()
        || trimmed
            .chars()
            .any(|ch| ch.is_control() || ch.is_whitespace())
    {
        return Err(DesktopError::InvalidProfile);
    }
    let parsed = url::Url::parse(trimmed).map_err(|_| DesktopError::InvalidProfile)?;
    if !matches!(parsed.scheme(), "http" | "https")
        || parsed.host().is_none()
        || !parsed.username().is_empty()
        || parsed.password().is_some()
    {
        return Err(DesktopError::InvalidProfile);
    }
    Ok(trimmed.to_owned())
}

fn sanitize_proxy_url(proxy_url: &str) -> Result<Option<String>, DesktopError> {
    let trimmed = proxy_url.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    if trimmed
        .chars()
        .any(|ch| ch.is_control() || ch.is_whitespace())
    {
        return Err(DesktopError::InvalidProfile);
    }
    let parsed = url::Url::parse(trimmed).map_err(|_| DesktopError::InvalidProfile)?;
    let scheme = parsed.scheme().to_ascii_lowercase();
    if !matches!(scheme.as_str(), "http" | "socks" | "socks5" | "socks5h")
        || parsed.host().is_none()
        || !parsed.username().is_empty()
        || parsed.password().is_some()
        || !matches!(parsed.path(), "" | "/")
        || parsed.query().is_some()
        || parsed.fragment().is_some()
    {
        return Err(DesktopError::InvalidProfile);
    }
    let has_explicit_port = match parsed.port() {
        Some(port) => port >= 1,
        None => {
            // `url::Url` normalizes default port 80 for http to None; verify `:80` was explicit.
            let authority = trimmed
                .split_once("://")
                .map(|(_, rest)| rest.split('/').next().unwrap_or(""))
                .unwrap_or("");
            scheme == "http" && authority.ends_with(":80")
        }
    };
    if !has_explicit_port {
        return Err(DesktopError::InvalidProfile);
    }
    Ok(Some(trimmed.to_owned()))
}

fn non_blank(value: String) -> Option<String> {
    let trimmed = value.trim();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed.to_owned())
    }
}

pub(crate) fn hide_urls(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = String::with_capacity(input.len());
    let mut i = 0;
    while i < bytes.len() {
        let rest = &input[i..];
        let is_http = rest.len() >= 7 && rest[..7].eq_ignore_ascii_case("http://");
        let is_https = rest.len() >= 8 && rest[..8].eq_ignore_ascii_case("https://");
        if is_http || is_https {
            let prefix_len = if is_https { 8 } else { 7 };
            let after_prefix = &rest[prefix_len..];
            let url_body_len = after_prefix
                .find(char::is_whitespace)
                .unwrap_or(after_prefix.len());
            if url_body_len > 0 {
                out.push('…');
                i += prefix_len + url_body_len;
                continue;
            }
        }
        if let Some(ch) = rest.chars().next() {
            out.push(ch);
            i += ch.len_utf8();
        } else {
            break;
        }
    }
    out
}

pub(crate) fn extract_validation_detail(stderr: &str) -> Option<String> {
    let line = stderr
        .lines()
        .map(str::trim)
        .find(|line| !line.is_empty())?;
    let stripped = line.strip_prefix("Error:").unwrap_or(line).trim();
    let collapsed = stripped.split_whitespace().collect::<Vec<_>>().join(" ");
    let redacted = hide_urls(&collapsed);
    let truncated: String = redacted.chars().take(MAX_VALIDATION_ERROR_CHARS).collect();
    if truncated.is_empty() {
        None
    } else {
        Some(truncated)
    }
}

#[cfg(any(windows, test))]
fn extract_windows_sid(output: &str) -> Option<String> {
    let bytes = output.as_bytes();
    for start in 0..bytes.len() {
        if output[start..].starts_with("S-1-") {
            let rest = &output[start + 4..];
            let len = rest
                .find(|ch: char| !ch.is_ascii_digit() && ch != '-')
                .unwrap_or(rest.len());
            if len > 0 {
                return Some(output[start..start + 4 + len].to_owned());
            }
        }
    }
    None
}

#[cfg(any(windows, test))]
fn encode_utf16le_base64(text: &str) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut bytes = Vec::with_capacity(text.len() * 2);
    for unit in text.encode_utf16() {
        bytes.extend_from_slice(&unit.to_le_bytes());
    }
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = *chunk.get(1).unwrap_or(&0) as u32;
        let b2 = *chunk.get(2).unwrap_or(&0) as u32;
        let triple = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((triple >> 18) & 0x3f) as usize] as char);
        out.push(TABLE[((triple >> 12) & 0x3f) as usize] as char);
        out.push(if chunk.len() > 1 {
            TABLE[((triple >> 6) & 0x3f) as usize] as char
        } else {
            '='
        });
        out.push(if chunk.len() > 2 {
            TABLE[(triple & 0x3f) as usize] as char
        } else {
            '='
        });
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn redacts_urls_and_extracts_first_validation_line() {
        let url = "https://example.invalid/sub?private=value";
        assert_eq!(
            extract_validation_detail(&format!("Error: Invalid Clash profile: {url}\n{url}")),
            Some("Invalid Clash profile: …".into())
        );
        assert_eq!(
            hide_urls("Failed HTTP://Example.Test/secret?a=1 ok"),
            "Failed … ok"
        );
        assert_eq!(extract_validation_detail("   \n\t  "), None);
    }

    #[test]
    fn validates_subscription_and_proxy_urls() {
        assert!(validate_subscription_url("https://example.com/sub").is_ok());
        assert!(validate_subscription_url("http://127.0.0.1:8080/feed").is_ok());
        assert!(validate_subscription_url("ftp://example.com/sub").is_err());
        assert!(validate_subscription_url("https://user:pass@example.com/sub").is_err());
        assert!(validate_subscription_url("https://example.com/sub bad").is_err());

        for scheme in ["http", "socks", "socks5", "socks5h"] {
            let value = format!("{scheme}://127.0.0.1:9000");
            assert_eq!(sanitize_proxy_url(&value).unwrap(), Some(value));
        }
        assert_eq!(
            sanitize_proxy_url("http://127.0.0.1:80").unwrap(),
            Some("http://127.0.0.1:80".into())
        );
        assert!(sanitize_proxy_url("http://127.0.0.1").is_err());
        assert!(sanitize_proxy_url("http://127.0.0.1:8080/path").is_err());
        assert!(sanitize_proxy_url("http://user@127.0.0.1:8080").is_err());
        assert_eq!(sanitize_proxy_url("   ").unwrap(), None);
    }

    #[test]
    fn atomic_profile_index_and_private_permissions() {
        let dir = tempfile::tempdir().unwrap();
        let nested = dir.path().join("profiles");
        let path_str = nested.to_string_lossy().into_owned();
        assert_eq!(desktop_read_profile_index(path_str.clone()).unwrap(), None);

        desktop_write_profile_index(path_str.clone(), "[1]".into()).unwrap();
        assert_eq!(
            desktop_read_profile_index(path_str.clone()).unwrap(),
            Some("[1]".into())
        );
        desktop_write_profile_index(path_str.clone(), "[2]".into()).unwrap();
        assert_eq!(
            desktop_read_profile_index(path_str.clone()).unwrap(),
            Some("[2]".into())
        );
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = std::fs::metadata(&nested).unwrap().permissions().mode() & 0o777;
            assert_eq!(mode, 0o700);
        }
    }

    #[test]
    fn prepare_subscription_rejects_invalid_uuid_and_symlinks() {
        let dir = tempfile::tempdir().unwrap();
        let dir_str = dir.path().to_string_lossy().into_owned();
        assert!(desktop_prepare_subscription_file(dir_str.clone(), "../escape".into()).is_err());
        let id = "123e4567-e89b-12d3-a456-426614174000";
        #[cfg(unix)]
        {
            let target = dir.path().join("outside");
            std::fs::create_dir(&target).unwrap();
            std::os::unix::fs::symlink(&target, dir.path().join(id)).unwrap();
            assert!(desktop_prepare_subscription_file(dir_str.clone(), id.into()).is_err());
            std::fs::remove_file(dir.path().join(id)).unwrap();
        }
        let staged = desktop_prepare_subscription_file(dir_str.clone(), id.into()).unwrap();
        assert!(Path::new(&staged.file_path).is_file());
        desktop_delete_download(dir_str, id.into(), staged.file_path.clone()).unwrap();
        assert!(!Path::new(&staged.file_path).exists());
        assert!(!Path::new(&staged.folder_path).exists());
    }

    #[test]
    fn sha256_and_tun_profile_limit_checks() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("sample.bin");
        std::fs::write(&file, b"abc").unwrap();
        assert_eq!(
            desktop_file_sha256(file.to_string_lossy().into_owned()).unwrap(),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        let huge = dir.path().join("huge.yaml");
        std::fs::write(&huge, vec![b'x'; TUN_PROFILE_MAX_BYTES + 1]).unwrap();
        assert!(matches!(
            read_tun_profile(&huge),
            Err(DesktopError::ProfileSizeLimit)
        ));
    }

    #[test]
    fn windows_helpers_parse_sid_and_encode_utf16le_base64() {
        assert_eq!(
            extract_windows_sid("\"HOST\\User\",\"S-1-5-21-12345-67890-1001\"\r\n"),
            Some("S-1-5-21-12345-67890-1001".into())
        );
        assert_eq!(encode_utf16le_base64("hi"), "aABpAA==");
    }
}
