use crate::{platform, tunnel};
use anyhow::{Context, Result, bail, ensure};
use serde_json::{Value, json};
use std::{
    io::{Read, Write},
    path::{Path, PathBuf},
    process::Stdio,
    sync::Arc,
    time::Duration,
};
use tokio::{
    io::{AsyncBufReadExt, AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, BufReader},
    process::{Child, Command},
    sync::{Mutex, Semaphore},
    task::JoinSet,
    time::timeout,
};
use tokio_util::sync::CancellationToken;
use wings_controller::{
    ConnectionsResponse, HttpController, Operation, OverviewSnapshot,
    tun::{LIMIT, MAX_DELAYS, Request, frame, request},
};

const MAX_CONNECTIONS: usize = 32;
const MAX_QUERIES: usize = 4;

pub async fn client() -> Result<()> {
    let mut data = Vec::new();
    std::io::stdin()
        .take((LIMIT + 1) as u64)
        .read_to_end(&mut data)?;
    let reply = request(&data).await?;
    std::io::stdout().write_all(&reply)?;
    Ok(())
}

struct Session {
    child: Child,
    name: String,
    control: Arc<Control>,
}

struct Control {
    id: String,
    client: HttpController,
    closed: CancellationToken,
    pending: Semaphore,
    queries: Semaphore,
    delays: Semaphore,
    selections: Semaphore,
}

impl Drop for Session {
    fn drop(&mut self) {
        // Also reached when the worker exits unexpectedly.
        self.control.closed.cancel();
    }
}

impl Session {
    async fn start(work: &Path, profile: String, name: String) -> Result<Self> {
        ensure!(
            name.len() <= 1024 && !name.chars().any(char::is_control),
            "Invalid profile name"
        );
        ensure!(
            profile.len() <= 2 * 1024 * 1024,
            "TUN profiles are limited to 2 MiB"
        );
        let id = uuid::Uuid::new_v4().to_string();
        let endpoint = tunnel::endpoint(work, &id);
        let client = HttpController::worker(endpoint.clone());
        let mut cmd = Command::new(std::env::current_exe()?);
        cmd.arg("--tun-worker")
            .arg(endpoint)
            .current_dir(work)
            .env_clear()
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        #[cfg(unix)]
        cmd.env("PATH", "/usr/sbin:/usr/bin:/sbin:/bin")
            .env("HOME", work);
        #[cfg(windows)]
        for key in ["SystemRoot", "ProgramFiles", "ProgramData", "TEMP", "TMP"] {
            if let Some(val) = std::env::var_os(key) {
                cmd.env(key, val);
            }
        }
        let mut child = cmd.spawn()?;
        let input = child.stdin.as_mut().context("Missing worker stdin")?;
        input.write_all(&serde_json::to_vec(&profile)?).await?;
        input.write_all(b"\n").await?;
        let mut output = BufReader::new(child.stdout.take().context("Missing worker stdout")?);
        let mut line = String::new();
        timeout(Duration::from_secs(35), output.read_line(&mut line))
            .await
            .context("TUN worker startup timed out")??;
        if line.trim() != "ready" {
            let mut error = String::new();
            if let Some(stderr) = child.stderr.take() {
                stderr.take(2048).read_to_string(&mut error).await?;
            }
            bail!("TUN startup failed: {}", error.trim());
        }
        Ok(Self {
            child,
            name,
            control: Arc::new(Control::new(id, client)),
        })
    }

    async fn stop(mut self) -> Result<()> {
        self.control.closed.cancel();
        drop(self.child.stdin.take());
        match timeout(Duration::from_secs(5), self.child.wait()).await {
            Ok(result) => {
                result?;
            }
            Err(_) => self.child.kill().await?,
        }
        // Test workers have no TUN. Never wait for an unrelated live interface.
        #[cfg(not(test))]
        timeout(Duration::from_secs(5), async {
            while tunnel::interface()?.is_some() {
                tokio::time::sleep(Duration::from_millis(80)).await;
            }
            anyhow::Ok(())
        })
        .await
        .context("TUN interface still present after shutdown")??;
        Ok(())
    }

    fn info(&self) -> Value {
        json!({"installed":true,"id":self.control.id,"pid":self.child.id(),"name":self.name,"supportsOverview":true,"supportsConnections":true})
    }
}

impl Control {
    fn new(id: String, client: HttpController) -> Self {
        Self {
            id,
            client,
            closed: CancellationToken::new(),
            // Leave room for lifecycle requests even if other clients submit a burst.
            pending: Semaphore::new(MAX_CONNECTIONS - 8),
            queries: Semaphore::new(MAX_QUERIES),
            delays: Semaphore::new(MAX_DELAYS),
            selections: Semaphore::new(1),
        }
    }

    async fn proxy(&self, op: Request) -> Result<Value> {
        let (id, name) = match &op {
            Request::Connections { id }
            | Request::Mode { id }
            | Request::Proxies { id }
            | Request::Overview { id } => (id, None),
            Request::Select { id, group, .. } => (id, Some(group)),
            Request::Delay { id, name } => (id, Some(name)),
            _ => bail!("Invalid proxy operation"),
        };
        ensure!(id == &self.id, "Stale TUN session");
        if let Some(name) = name {
            ensure!(
                !name.is_empty() && name != "." && name != ".." && name.len() <= 1024,
                "Invalid proxy name"
            );
        }
        let operation = match &op {
            Request::Select { group, name, .. } => Operation::Select { group, name },
            Request::Mode { .. } => Operation::Mode,
            Request::Connections { .. } => Operation::Connections,
            Request::Overview { .. } => Operation::Overview,
            Request::Delay { name, .. } => Operation::default_delay(name),
            Request::Proxies { .. } => Operation::Proxies,
            _ => bail!("Invalid proxy operation"),
        };
        let _pending = self.pending.try_acquire().context("TUN service busy")?;
        let slots = match op {
            Request::Delay { .. } => &self.delays,
            Request::Select { .. } => &self.selections,
            _ => &self.queries,
        };
        let bytes = tokio::select! {
            biased;
            _ = self.closed.cancelled() => bail!("TUN session stopped"),
            result = async {
                let _slot = slots.acquire().await?;
                self.client.execute(operation).await.map_err(|e| anyhow::anyhow!("{e:#}"))
            } => result?,
        };
        match op {
            Request::Select { .. } => Ok(Value::Null),
            Request::Connections { .. } => {
                // Forward only the fields used by the UI.
                let snapshot: ConnectionsResponse = serde_json::from_slice(&bytes)?;
                Ok(serde_json::to_value(snapshot)?)
            }
            Request::Overview { .. } => Ok(serde_json::to_value(serde_json::from_slice::<
                OverviewSnapshot,
            >(&bytes)?)?),
            Request::Mode { .. } => {
                let config: Value = serde_json::from_slice(&bytes)?;
                Ok(json!({"mode":config["mode"]}))
            }
            _ => Ok(serde_json::from_slice(&bytes)?),
        }
    }
}

#[derive(Default)]
struct Host {
    session: Option<Session>,
    failure: Option<String>,
}

impl Host {
    fn reap(&mut self, work: &Path) -> Result<()> {
        if let Some(s) = &mut self.session
            && let Some(status) = s.child.try_wait()?
        {
            self.failure = Some(format!("TUN worker exited ({status})"));
            self.session = None;
        }
        if self.session.is_none() {
            recover(work)?;
        }
        Ok(())
    }
}

struct Service {
    host: Mutex<Host>,
    work: PathBuf,
}

impl Service {
    async fn dispatch(&self, req: Request) -> Result<Value> {
        let mut host = self.host.lock().await;
        host.reap(&self.work)?;
        match req {
            Request::Status => Ok(host
                .session
                .as_ref()
                .map(Session::info)
                .unwrap_or_else(|| json!({"installed":true,"error":host.failure}))),
            Request::Start { profile, name } => {
                ensure!(
                    host.session.is_none(),
                    "A TUN session is already running. Reconnect to it."
                );
                host.session = Some(Session::start(&self.work, profile, name).await?);
                host.failure = None;
                Ok(host.session.as_ref().unwrap().info())
            }
            Request::Stop { id } => {
                ensure!(
                    host.session.as_ref().is_some_and(|s| s.control.id == id),
                    "Stale TUN session"
                );
                host.session.take().unwrap().stop().await?;
                recover(&self.work)?;
                Ok(Value::Null)
            }
            op => {
                let control = host
                    .session
                    .as_ref()
                    .context("TUN session stopped")?
                    .control
                    .clone();
                // Never hold the lifecycle lock while queued or talking to the worker.
                drop(host);
                control.proxy(op).await
            }
        }
    }

    async fn handle(&self, mut socket: impl AsyncRead + AsyncWrite + Unpin) -> Result<()> {
        let result = async {
            let data = frame(&mut socket).await?;
            let request = serde_json::from_slice(&data).context("Invalid control operation")?;
            self.dispatch(request).await
        }
        .await;
        let reply = match result {
            Ok(value) => json!({"ok":value}),
            Err(error) => json!({"error":format!("{error:#}")}),
        };
        let mut bytes = serde_json::to_vec(&reply)?;
        if bytes.len() >= LIMIT {
            bytes = br#"{"error":"TUN response exceeds the control message limit"}"#.to_vec();
        }
        bytes.push(b'\n');
        timeout(Duration::from_secs(5), socket.write_all(&bytes)).await??;
        Ok(())
    }
}

pub async fn serve(owner: &str, work: PathBuf, stop: CancellationToken) -> Result<()> {
    let work = work.join("runtime");
    std::fs::create_dir_all(&work)?;
    let mut listener = platform::Listener::bind(owner)?;
    recover(&work)?;
    let service = Arc::new(Service {
        host: Mutex::default(),
        work,
    });
    let mut handlers = JoinSet::new();
    let mut tick = tokio::time::interval(Duration::from_secs(2));
    loop {
        tokio::select! {
            _ = stop.cancelled() => break,
            _ = tick.tick() => {
                if let Ok(mut host) = service.host.try_lock() {
                    host.reap(&service.work)?;
                }
            }
            Some(_) = handlers.join_next() => (),
            result = listener.accept(), if handlers.len() < MAX_CONNECTIONS => {
                if let Some(socket) = result? {
                    let service = service.clone();
                    handlers.spawn(async move { service.handle(socket).await });
                }
            },
        }
    }
    handlers.shutdown().await;
    if let Some(s) = service.host.lock().await.session.take() {
        s.stop().await?;
    }
    recover(&service.work)
}

fn recover(_work: &Path) -> Result<()> {
    #[cfg(target_os = "linux")]
    crate::linux_routes::recover(_work)?;
    Ok(())
}

#[cfg(test)]
mod tests;
