use crate::{platform, tunnel};
use anyhow::{Context, Result, bail, ensure};
use serde::Deserialize;
use serde_json::{Value, json};
use std::{
    io::{Read, Write},
    path::{Path, PathBuf},
    process::Stdio,
    time::Duration,
};
use tokio::{
    io::{AsyncBufReadExt, AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, BufReader},
    process::{Child, Command},
    time::timeout,
};
use tokio_util::sync::CancellationToken;

pub const LIMIT: usize = 8 * 1024 * 1024;

#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "camelCase", deny_unknown_fields)]
pub enum Request {
    Status,
    Start {
        profile: String,
        name: String,
    },
    Stop {
        id: String,
    },
    Mode {
        id: String,
    },
    Proxies {
        id: String,
    },
    Overview {
        id: String,
    },
    Select {
        id: String,
        group: String,
        name: String,
    },
    Delay {
        id: String,
        name: String,
    },
}

async fn frame(stream: impl AsyncRead + Unpin) -> Result<Vec<u8>> {
    let mut data = Vec::new();
    timeout(
        Duration::from_secs(45),
        BufReader::new(stream.take((LIMIT + 1) as u64)).read_until(b'\n', &mut data),
    )
    .await??;
    ensure!(
        data.len() <= LIMIT && data.last() == Some(&b'\n'),
        "Invalid control frame"
    );
    Ok(data)
}

pub async fn client() -> Result<()> {
    let mut data = Vec::new();
    std::io::stdin()
        .take((LIMIT + 1) as u64)
        .read_to_end(&mut data)?;
    ensure!(
        data.len() < LIMIT,
        "Profile exceeds the control message limit"
    );
    let req: Request = serde_json::from_slice(&data)?;
    let Some(mut socket) = platform::connect(matches!(req, Request::Start { .. })).await? else {
        ensure!(matches!(req, Request::Status), "TUN service unavailable");
        println!("{}", json!({"ok":{"installed":platform::installed()?}}));
        return Ok(());
    };
    socket.write_all(data.trim_ascii_end()).await?;
    socket.write_all(b"\n").await?;
    let reply = frame(socket).await?;
    std::io::stdout().write_all(&reply)?;
    Ok(())
}

struct Session {
    child: Child,
    id: String,
    name: String,
    client: reqwest::Client,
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
        let client = tunnel::api(&endpoint)?;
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
            id,
            name,
            client,
        })
    }

    async fn stop(mut self) -> Result<()> {
        drop(self.child.stdin.take());
        match timeout(Duration::from_secs(5), self.child.wait()).await {
            Ok(result) => {
                result?;
            }
            Err(_) => self.child.kill().await?,
        }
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
        json!({"installed":true,"id":self.id,"pid":self.child.id(),"name":self.name,"supportsOverview":true})
    }

    async fn proxy(&self, op: Request) -> Result<Value> {
        let (id, name) = match &op {
            Request::Mode { id } | Request::Proxies { id } | Request::Overview { id } => (id, None),
            Request::Select { id, group, .. } => (id, Some(group)),
            Request::Delay { id, name } => (id, Some(name)),
            _ => bail!("Invalid proxy operation"),
        };
        ensure!(id == &self.id, "Stale TUN session");
        let mut url = url::Url::parse("http://localhost/proxies")?;
        if let Some(name) = name {
            ensure!(
                !name.is_empty() && name != "." && name != ".." && name.len() <= 1024,
                "Invalid proxy name"
            );
            url.path_segments_mut().unwrap().push(name);
        }
        let request = match &op {
            Request::Select { name, .. } => self.client.put(url).json(&json!({"name":name})),
            Request::Mode { .. } => self.client.get("http://localhost/configs"),
            Request::Overview { .. } => self.client.get("http://localhost/connections"),
            Request::Delay { .. } => {
                url.path_segments_mut().unwrap().push("delay");
                url.query_pairs_mut()
                    .append_pair("timeout", "5000")
                    .append_pair("url", "http://www.gstatic.com/generate_204");
                self.client.get(url)
            }
            _ => self.client.get(url),
        };
        let response = request.send().await?.error_for_status()?;
        if matches!(op, Request::Select { .. }) {
            return Ok(Value::Null);
        }
        if matches!(op, Request::Overview { .. }) {
            #[derive(Deserialize)]
            #[serde(rename_all = "camelCase")]
            struct Snapshot {
                connections: Vec<serde::de::IgnoredAny>,
                memory: u64,
                download_total: u64,
                upload_total: u64,
            }
            let snapshot: Snapshot = response.json().await?;
            return Ok(json!({
                "connectionCount": snapshot.connections.len(),
                "memory": snapshot.memory,
                "downloadTotal": snapshot.download_total,
                "uploadTotal": snapshot.upload_total,
            }));
        }
        let value: Value = response.json().await?;
        if matches!(op, Request::Mode { .. }) {
            return Ok(json!({"mode":value["mode"]}));
        }
        Ok(value)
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

    async fn dispatch(&mut self, work: &Path, req: Request) -> Result<Value> {
        self.reap(work)?;
        match req {
            Request::Status => Ok(self
                .session
                .as_ref()
                .map(Session::info)
                .unwrap_or_else(|| json!({"installed":true,"error":self.failure}))),
            Request::Start { profile, name } => {
                ensure!(
                    self.session.is_none(),
                    "A TUN session is already running. Reconnect to it."
                );
                self.session = Some(Session::start(work, profile, name).await?);
                self.failure = None;
                Ok(self.session.as_ref().unwrap().info())
            }
            Request::Stop { id } => {
                ensure!(
                    self.session.as_ref().is_some_and(|s| s.id == id),
                    "Stale TUN session"
                );
                self.session.take().unwrap().stop().await?;
                recover(work)?;
                Ok(Value::Null)
            }
            op => {
                self.session
                    .as_ref()
                    .context("TUN session stopped")?
                    .proxy(op)
                    .await
            }
        }
    }

    async fn handle(
        &mut self,
        mut socket: impl AsyncRead + AsyncWrite + Unpin,
        work: &Path,
    ) -> Result<()> {
        let result = async {
            let data = frame(&mut socket).await?;
            let request = serde_json::from_slice(&data).context("Invalid control operation")?;
            self.dispatch(work, request).await
        }
        .await;
        let reply = match result {
            Ok(value) => json!({"ok":value}),
            Err(error) => json!({"error":format!("{error:#}")}),
        };
        let mut bytes = serde_json::to_vec(&reply)?;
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
    let mut host = Host::default();
    let mut tick = tokio::time::interval(Duration::from_secs(2));
    loop {
        tokio::select! {
            _ = stop.cancelled() => break,
            _ = tick.tick() => host.reap(&work)?,
            result = listener.accept() => {
                if let Some(socket) = result? {
                    tokio::select! {
                        _ = stop.cancelled() => break,
                        _ = host.handle(socket, &work) => (),
                    }
                }
            },
        }
    }
    if let Some(s) = host.session.take() {
        s.stop().await?;
    }
    recover(&work)
}

fn recover(_work: &Path) -> Result<()> {
    #[cfg(target_os = "linux")]
    crate::linux_routes::recover(_work)?;
    Ok(())
}
