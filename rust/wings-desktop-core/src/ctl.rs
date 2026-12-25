//! Lightweight NDJSON-over-stdio control server for non-JNI desktop UIs.
//!
//! Each line on stdin is a JSON request `{"id": 1, "method": "...", "params": {...}}`.
//! Requests run concurrently on the Tokio runtime and write single-line JSON responses
//! `{"id": 1, "result": ...}` or `{"id": 1, "error": {...}}` to stdout.
//! When stdin hits EOF, every running manual core and profile task is stopped cleanly.

use std::{
    collections::HashMap,
    sync::{
        Arc,
        atomic::{AtomicU64, Ordering},
    },
};

use anyhow::Result;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use tokio::{
    io::{AsyncBufRead, AsyncBufReadExt, AsyncWrite, AsyncWriteExt, BufReader},
    sync::Mutex,
};
use wings_controller::{
    ClashController, ControllerError,
    desktop::{
        DesktopCoreHandle, DesktopError, DesktopProfileTask, desktop_cleanup_staged_download,
        desktop_delete_download, desktop_file_size, desktop_inspect_file,
        desktop_prepare_subscription_file, desktop_read_profile_index, desktop_tun_manage,
        desktop_tun_start, desktop_write_profile_index,
    },
    tun::tun_request,
};

#[derive(Deserialize)]
struct CtlRequest {
    id: u64,
    method: String,
    #[serde(default)]
    params: Value,
}

#[derive(Serialize)]
struct CtlResponse {
    id: u64,
    #[serde(skip_serializing_if = "Option::is_none")]
    result: Option<Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<CtlError>,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct CtlError {
    kind: String,
    message: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    detail: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    code: Option<i32>,
}

impl From<DesktopError> for CtlError {
    fn from(error: DesktopError) -> Self {
        let message = error.to_string();
        match error {
            DesktopError::MissingProfile { path } => Self {
                kind: "missingProfile".into(),
                message,
                detail: None,
                path: Some(path),
                code: None,
            },
            DesktopError::StartupExit { detail } => Self {
                kind: "startupExit".into(),
                message,
                detail,
                path: None,
                code: None,
            },
            DesktopError::StartupTimeout => Self {
                kind: "startupTimeout".into(),
                message,
                detail: None,
                path: None,
                code: None,
            },
            DesktopError::CoreExit { code, detail } => Self {
                kind: "coreExit".into(),
                message,
                detail,
                path: None,
                code,
            },
            DesktopError::Validation { detail } => Self {
                kind: "validation".into(),
                message,
                detail: Some(detail),
                path: None,
                code: None,
            },
            DesktopError::InvalidProfile => Self {
                kind: "invalidProfile".into(),
                message,
                detail: None,
                path: None,
                code: None,
            },
            DesktopError::ProfileSizeLimit => Self {
                kind: "profileSizeLimit".into(),
                message,
                detail: None,
                path: None,
                code: None,
            },
            DesktopError::MsiRequired => Self {
                kind: "msiRequired".into(),
                message,
                detail: None,
                path: None,
                code: None,
            },
            DesktopError::ServiceTimeout => Self {
                kind: "serviceTimeout".into(),
                message,
                detail: None,
                path: None,
                code: None,
            },
            DesktopError::ServiceFailure { detail } => Self {
                kind: "serviceFailure".into(),
                message,
                detail,
                path: None,
                code: None,
            },
            DesktopError::Io { reason } => Self {
                kind: "io".into(),
                message: reason.clone(),
                detail: Some(reason),
                path: None,
                code: None,
            },
        }
    }
}

impl From<ControllerError> for CtlError {
    fn from(error: ControllerError) -> Self {
        match error {
            ControllerError::Request { reason } => Self {
                kind: "controllerRequest".into(),
                message: reason.clone(),
                detail: Some(reason),
                path: None,
                code: None,
            },
        }
    }
}

impl CtlError {
    fn invalid_request(reason: impl Into<String>) -> Self {
        let message = reason.into();
        Self {
            kind: "invalidRequest".into(),
            message: message.clone(),
            detail: Some(message),
            path: None,
            code: None,
        }
    }
}

struct CtlState {
    executable: String,
    next_id: AtomicU64,
    cores: Mutex<HashMap<u64, Arc<DesktopCoreHandle>>>,
    profile_tasks: Mutex<HashMap<u64, Arc<DesktopProfileTask>>>,
    controllers: Mutex<HashMap<u64, Arc<ClashController>>>,
}

impl CtlState {
    fn new(executable: String) -> Self {
        Self {
            executable,
            next_id: AtomicU64::new(1),
            cores: Mutex::new(HashMap::new()),
            profile_tasks: Mutex::new(HashMap::new()),
            controllers: Mutex::new(HashMap::new()),
        }
    }

    fn alloc_id(&self) -> u64 {
        self.next_id.fetch_add(1, Ordering::Relaxed)
    }

    async fn shutdown(&self) {
        let cores: Vec<_> = self.cores.lock().await.drain().map(|(_, v)| v).collect();
        for core in cores {
            core.stop().await;
        }
        let tasks: Vec<_> = self
            .profile_tasks
            .lock()
            .await
            .drain()
            .map(|(_, v)| v)
            .collect();
        for task in tasks {
            task.cancel_and_wait().await;
        }
        self.controllers.lock().await.clear();
    }
}

pub async fn run() -> Result<()> {
    let executable = std::env::current_exe()?.to_string_lossy().into_owned();
    let stdin = BufReader::new(tokio::io::stdin());
    let stdout = tokio::io::stdout();
    serve(stdin, stdout, executable).await
}

async fn serve<R, W>(mut reader: R, writer: W, executable: String) -> Result<()>
where
    R: AsyncBufRead + Unpin,
    W: AsyncWrite + Unpin + Send + 'static,
{
    let state = Arc::new(CtlState::new(executable));
    let out = Arc::new(Mutex::new(writer));
    let mut line = String::new();
    let mut in_flight = tokio::task::JoinSet::new();

    loop {
        line.clear();
        let read = reader.read_line(&mut line).await?;
        if read == 0 {
            break;
        }
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let req: CtlRequest = match serde_json::from_str(trimmed) {
            Ok(req) => req,
            Err(err) => {
                let response = CtlResponse {
                    id: 0,
                    result: None,
                    error: Some(CtlError::invalid_request(format!(
                        "Malformed request: {err}"
                    ))),
                };
                write_response(&out, &response).await?;
                continue;
            }
        };
        let state = Arc::clone(&state);
        let out = Arc::clone(&out);
        in_flight.spawn(async move {
            let response = match dispatch(&state, &req.method, req.params).await {
                Ok(result) => CtlResponse {
                    id: req.id,
                    result: Some(result),
                    error: None,
                },
                Err(error) => CtlResponse {
                    id: req.id,
                    result: None,
                    error: Some(error),
                },
            };
            let _ = write_response(&out, &response).await;
        });
    }

    state.shutdown().await;
    while in_flight.join_next().await.is_some() {}
    Ok(())
}

async fn write_response<W: AsyncWrite + Unpin>(
    out: &Mutex<W>,
    response: &CtlResponse,
) -> Result<()> {
    let mut payload = serde_json::to_vec(response)?;
    payload.push(b'\n');
    let mut guard = out.lock().await;
    guard.write_all(&payload).await?;
    guard.flush().await?;
    Ok(())
}

fn parse_params<T: for<'de> Deserialize<'de>>(params: Value) -> Result<T, CtlError> {
    serde_json::from_value(params).map_err(|err| CtlError::invalid_request(err.to_string()))
}

async fn run_blocking<F, T>(f: F) -> Result<T, CtlError>
where
    F: FnOnce() -> Result<T, DesktopError> + Send + 'static,
    T: Send + 'static,
{
    tokio::task::spawn_blocking(f)
        .await
        .map_err(|err| {
            CtlError::from(DesktopError::Io {
                reason: err.to_string(),
            })
        })?
        .map_err(CtlError::from)
}

async fn dispatch(state: &CtlState, method: &str, params: Value) -> Result<Value, CtlError> {
    match method {
        "ping" => Ok(json!({ "ok": true })),

        // --- Profile filesystem helpers ---
        "readProfileIndex" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                directory: String,
            }
            let p: P = parse_params(params)?;
            let content = run_blocking(move || desktop_read_profile_index(p.directory)).await?;
            Ok(json!({ "content": content }))
        }
        "writeProfileIndex" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                directory: String,
                content: String,
            }
            let p: P = parse_params(params)?;
            run_blocking(move || desktop_write_profile_index(p.directory, p.content)).await?;
            Ok(json!({}))
        }
        "inspectFile" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                path: String,
            }
            let p: P = parse_params(params)?;
            let info = run_blocking(move || desktop_inspect_file(p.path)).await?;
            Ok(json!({
                "absolutePath": info.absolute_path,
                "name": info.name,
                "size": info.size,
            }))
        }
        "fileSize" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                path: String,
            }
            let p: P = parse_params(params)?;
            let size = tokio::task::spawn_blocking(move || desktop_file_size(p.path))
                .await
                .map_err(|err| {
                    CtlError::from(DesktopError::Io {
                        reason: err.to_string(),
                    })
                })?;
            Ok(json!({ "size": size }))
        }
        "prepareSubscriptionFile" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                directory: String,
                profile_id: String,
            }
            let p: P = parse_params(params)?;
            let staged =
                run_blocking(move || desktop_prepare_subscription_file(p.directory, p.profile_id))
                    .await?;
            Ok(json!({
                "folderPath": staged.folder_path,
                "filePath": staged.file_path,
            }))
        }
        "deleteDownload" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                directory: String,
                profile_id: String,
                file_path: String,
            }
            let p: P = parse_params(params)?;
            run_blocking(move || desktop_delete_download(p.directory, p.profile_id, p.file_path))
                .await?;
            Ok(json!({}))
        }
        "cleanupStagedDownload" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                file_path: String,
                remove_folder: bool,
            }
            let p: P = parse_params(params)?;
            tokio::task::spawn_blocking(move || {
                desktop_cleanup_staged_download(p.file_path, p.remove_folder);
            })
            .await
            .map_err(|err| {
                CtlError::from(DesktopError::Io {
                    reason: err.to_string(),
                })
            })?;
            Ok(json!({}))
        }

        // --- Profile async tasks ---
        "startCheckProfile" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                file_path: String,
                tun: bool,
                remote: bool,
            }
            let p: P = parse_params(params)?;
            let task = DesktopProfileTask::check_profile(
                state.executable.clone(),
                p.file_path,
                p.tun,
                p.remote,
            )
            .await?;
            let task_id = state.alloc_id();
            state.profile_tasks.lock().await.insert(task_id, task);
            Ok(json!({ "taskId": task_id }))
        }
        "startDownloadSubscription" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                file_path: String,
                url: String,
                user_agent: String,
                proxy_url: Option<String>,
                tun: bool,
            }
            let p: P = parse_params(params)?;
            let task = DesktopProfileTask::download_subscription(
                state.executable.clone(),
                p.file_path,
                p.url,
                p.user_agent,
                p.proxy_url,
                p.tun,
            )
            .await?;
            let task_id = state.alloc_id();
            state.profile_tasks.lock().await.insert(task_id, task);
            Ok(json!({ "taskId": task_id }))
        }
        "awaitProfileTask" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                task_id: u64,
            }
            let p: P = parse_params(params)?;
            let task = state
                .profile_tasks
                .lock()
                .await
                .get(&p.task_id)
                .cloned()
                .ok_or_else(|| CtlError::invalid_request("Unknown profile task"))?;
            let size = task.await_result().await?;
            Ok(json!({ "size": size }))
        }
        "cancelProfileTask" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                task_id: u64,
            }
            let p: P = parse_params(params)?;
            if let Some(task) = state.profile_tasks.lock().await.get(&p.task_id).cloned() {
                task.cancel_and_wait().await;
            }
            Ok(json!({}))
        }
        "closeProfileTask" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                task_id: u64,
            }
            let p: P = parse_params(params)?;
            state.profile_tasks.lock().await.remove(&p.task_id);
            Ok(json!({}))
        }

        // --- Manual core lifecycle ---
        "coreStart" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                profile_path: String,
            }
            let p: P = parse_params(params)?;
            let handle = DesktopCoreHandle::start(state.executable.clone(), p.profile_path).await?;
            let info = handle.session_info();
            let core_id = state.alloc_id();
            state.cores.lock().await.insert(core_id, handle);
            Ok(json!({
                "coreId": core_id,
                "port": info.port,
                "secret": info.secret,
                "endpoints": info.endpoints,
            }))
        }
        "coreWaitExit" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                core_id: u64,
            }
            let p: P = parse_params(params)?;
            let handle = state
                .cores
                .lock()
                .await
                .get(&p.core_id)
                .cloned()
                .ok_or_else(|| CtlError::invalid_request("Unknown core handle"))?;
            handle.wait_exit().await?;
            Ok(json!({}))
        }
        "coreStop" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                core_id: u64,
            }
            let p: P = parse_params(params)?;
            if let Some(handle) = state.cores.lock().await.remove(&p.core_id) {
                handle.stop().await;
            }
            Ok(json!({}))
        }

        // --- TUN service ---
        "tunRequest" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                request: String,
            }
            let p: P = parse_params(params)?;
            let response = tun_request(p.request).await?;
            Ok(json!({ "response": response }))
        }
        "tunStart" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                file_path: String,
                name: String,
            }
            let p: P = parse_params(params)?;
            let response = desktop_tun_start(p.file_path, p.name).await?;
            Ok(json!({ "response": response }))
        }
        "tunManage" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                install: bool,
            }
            let p: P = parse_params(params)?;
            desktop_tun_manage(state.executable.clone(), p.install).await?;
            Ok(json!({}))
        }

        // --- ClashController RPC ---
        "controllerOpenLoopback" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                port: u16,
                secret: String,
            }
            let p: P = parse_params(params)?;
            let controller = ClashController::loopback(p.port, p.secret);
            let controller_id = state.alloc_id();
            state
                .controllers
                .lock()
                .await
                .insert(controller_id, controller);
            Ok(json!({ "controllerId": controller_id }))
        }
        "controllerOpenTun" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                id: String,
            }
            let p: P = parse_params(params)?;
            let controller = ClashController::desktop_tun(p.id);
            let controller_id = state.alloc_id();
            state
                .controllers
                .lock()
                .await
                .insert(controller_id, controller);
            Ok(json!({ "controllerId": controller_id }))
        }
        "controllerClose" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                controller_id: u64,
            }
            let p: P = parse_params(params)?;
            state.controllers.lock().await.remove(&p.controller_id);
            Ok(json!({}))
        }
        "controllerCheckReady" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                controller_id: u64,
            }
            let p: P = parse_params(params)?;
            let controller = get_controller(state, p.controller_id).await?;
            controller.check_ready().await?;
            Ok(json!({}))
        }
        "controllerOverview" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                controller_id: u64,
            }
            let p: P = parse_params(params)?;
            let controller = get_controller(state, p.controller_id).await?;
            let overview = controller.get_overview().await?;
            Ok(json!({
                "memory": {
                    "inuse": overview.memory.inuse,
                    "oslimit": overview.memory.oslimit,
                },
                "connectionCount": overview.connection_count,
                "downloadTotal": overview.download_total,
                "uploadTotal": overview.upload_total,
            }))
        }
        "controllerProxies" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                controller_id: u64,
            }
            let p: P = parse_params(params)?;
            let controller = get_controller(state, p.controller_id).await?;
            let proxies = controller.get_proxies().await?;
            Ok(serde_json::to_value(proxies)
                .map_err(|err| CtlError::invalid_request(err.to_string()))?)
        }
        "controllerSelectProxy" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                controller_id: u64,
                group_name: String,
                proxy_name: String,
            }
            let p: P = parse_params(params)?;
            let controller = get_controller(state, p.controller_id).await?;
            controller.select_proxy(p.group_name, p.proxy_name).await?;
            Ok(json!({}))
        }
        "controllerProxyDelay" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                controller_id: u64,
                name: String,
                url: Option<String>,
                timeout: Option<i32>,
            }
            let p: P = parse_params(params)?;
            let controller = get_controller(state, p.controller_id).await?;
            let delay = controller.get_proxy_delay(p.name, p.url, p.timeout).await?;
            Ok(json!({ "delay": delay.delay }))
        }
        "controllerConnections" => {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct P {
                controller_id: u64,
            }
            let p: P = parse_params(params)?;
            let controller = get_controller(state, p.controller_id).await?;
            let snapshot = controller.get_connections().await?;
            Ok(serde_json::to_value(snapshot)
                .map_err(|err| CtlError::invalid_request(err.to_string()))?)
        }

        _ => Err(CtlError::invalid_request(format!(
            "Unknown ctl method: {method}"
        ))),
    }
}

async fn get_controller(state: &CtlState, id: u64) -> Result<Arc<ClashController>, CtlError> {
    state
        .controllers
        .lock()
        .await
        .get(&id)
        .cloned()
        .ok_or_else(|| CtlError::invalid_request("Unknown controller handle"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::BTreeMap;

    async fn exchange_all(lines: &[Value]) -> BTreeMap<u64, Value> {
        let mut input = String::new();
        for line in lines {
            input.push_str(&line.to_string());
            input.push('\n');
        }
        let reader = BufReader::new(std::io::Cursor::new(input.into_bytes()));
        let (client_read, server_write) = tokio::io::duplex(64 * 1024);
        let serve_task = tokio::spawn(async move {
            serve(reader, server_write, "wings-desktop-core".into())
                .await
                .unwrap();
        });
        let mut out_reader = BufReader::new(client_read);
        let mut replies = BTreeMap::new();
        let mut buf = String::new();
        while out_reader.read_line(&mut buf).await.unwrap() > 0 {
            let value: Value = serde_json::from_str(buf.trim()).unwrap();
            let id = value["id"].as_u64().unwrap();
            replies.insert(id, value);
            buf.clear();
        }
        serve_task.await.unwrap();
        replies
    }

    #[tokio::test]
    async fn ctl_handles_profile_store_roundtrip_and_errors() {
        let dir = tempfile::tempdir().unwrap();
        let dir_str = dir.path().to_string_lossy().into_owned();
        let sample = dir.path().join("sample.yaml");
        std::fs::write(&sample, "mixed-port: 7890\n").unwrap();
        let sample_str = sample.to_string_lossy().into_owned();

        let replies = exchange_all(&[
            json!({"id": 1, "method": "ping", "params": {}}),
            json!({"id": 2, "method": "readProfileIndex", "params": {"directory": dir_str}}),
            json!({"id": 3, "method": "writeProfileIndex", "params": {"directory": dir_str, "content": "[1]"}}),
            json!({"id": 4, "method": "inspectFile", "params": {"path": sample_str}}),
            json!({"id": 5, "method": "fileSize", "params": {"path": sample_str}}),
            json!({"id": 6, "method": "inspectFile", "params": {"path": dir.path().join("missing.yaml").to_string_lossy()}}),
            json!({"id": 7, "method": "unknownOp", "params": {}}),
        ])
        .await;

        assert_eq!(replies[&1]["result"]["ok"], json!(true));
        assert!(replies[&2]["error"].is_null());
        assert!(replies[&3]["error"].is_null());
        assert_eq!(replies[&4]["result"]["name"], json!("sample.yaml"));
        assert_eq!(replies[&4]["result"]["size"], json!(17));
        assert_eq!(replies[&5]["result"]["size"], json!(17));
        assert_eq!(replies[&6]["error"]["kind"], json!("missingProfile"));
        assert_eq!(replies[&7]["error"]["kind"], json!("invalidRequest"));

        // Verify readProfileIndex sees what writeProfileIndex persisted.
        let read_back = exchange_all(&[
            json!({"id": 10, "method": "readProfileIndex", "params": {"directory": dir_str}}),
        ])
        .await;
        assert_eq!(read_back[&10]["result"]["content"], json!("[1]"));
    }

    #[tokio::test]
    async fn ctl_handles_staged_subscription_lifecycle() {
        let dir = tempfile::tempdir().unwrap();
        let dir_str = dir.path().to_string_lossy().into_owned();
        let profile_id = "123e4567-e89b-12d3-a456-426614174000";

        let prepared = exchange_all(&[json!({
            "id": 1,
            "method": "prepareSubscriptionFile",
            "params": {"directory": dir_str, "profileId": profile_id}
        })])
        .await;
        let file_path = prepared[&1]["result"]["filePath"]
            .as_str()
            .unwrap()
            .to_owned();
        assert!(std::path::Path::new(&file_path).is_file());

        let deleted = exchange_all(&[json!({
            "id": 2,
            "method": "deleteDownload",
            "params": {"directory": dir_str, "profileId": profile_id, "filePath": file_path}
        })])
        .await;
        assert!(deleted[&2]["error"].is_null());
        assert!(!std::path::Path::new(&file_path).exists());
    }
}
