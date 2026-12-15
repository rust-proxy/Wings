//! Desktop TUN service protocol shared by the native controller and CLI.
#[cfg(unix)]
#[path = "tun/unix.rs"]
mod platform;
#[cfg(windows)]
#[path = "tun/windows.rs"]
mod platform;

use crate::{ClashController, ControllerError, TunControlChannel};
use anyhow::{Context, Result, ensure};
use serde::Deserialize;
use serde_json::{json, value::RawValue};
use std::{collections::HashMap, sync::Arc, time::Duration};
use tokio::{
    io::{AsyncBufReadExt, AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, BufReader},
    sync::Semaphore,
    time::timeout,
};

#[cfg(unix)]
pub use platform::SOCKET;
#[cfg(windows)]
pub use platform::{NAME, PIPE};

pub const LIMIT: usize = 8 * 1024 * 1024;
/// Bound batch probes before opening IPC connections and again at the worker.
pub const MAX_DELAYS: usize = 8;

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
    Connections {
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

pub async fn frame(stream: impl AsyncRead + Unpin) -> Result<Vec<u8>> {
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

/// The CLI and UniFFI both keep the v1 JSON envelope intact.
pub async fn request(data: &[u8]) -> Result<Vec<u8>> {
    ensure!(
        data.len() < LIMIT,
        "Profile exceeds the control message limit"
    );
    let req: Request = serde_json::from_slice(data)?;
    timeout(Duration::from_secs(50), async {
        let Some(socket) = platform::connect(matches!(req, Request::Start { .. })).await? else {
            ensure!(matches!(req, Request::Status), "TUN service unavailable");
            let installed = platform::installed().await?;
            return Ok(format!("{}\n", json!({"ok":{"installed":installed}})).into_bytes());
        };
        exchange(socket, data).await
    })
    .await
    .context("TUN service request timed out")?
}

async fn exchange(mut socket: impl AsyncRead + AsyncWrite + Unpin, data: &[u8]) -> Result<Vec<u8>> {
    socket.write_all(data.trim_ascii_end()).await?;
    socket.write_all(b"\n").await?;
    frame(socket).await
}

impl From<anyhow::Error> for ControllerError {
    fn from(error: anyhow::Error) -> Self {
        Self::Request {
            reason: format!("{error:#}"),
        }
    }
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn tun_request(request: String) -> Result<String, ControllerError> {
    Ok(String::from_utf8(self::request(request.as_bytes()).await?)
        .context("Invalid TUN response")?)
}

#[uniffi::export]
impl ClashController {
    #[uniffi::constructor]
    pub fn desktop_tun(id: String) -> Arc<Self> {
        Self::tun(Box::new(DesktopTun::new(id)))
    }
}

struct DesktopTun {
    id: String,
    delays: Semaphore,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
enum Reply<'a> {
    #[serde(borrow)]
    Ok(&'a RawValue),
    Error(String),
}

impl DesktopTun {
    fn new(id: String) -> Self {
        Self {
            id,
            delays: Semaphore::new(MAX_DELAYS),
        }
    }

    fn encode(&self, operation: String, mut arguments: HashMap<String, String>) -> Result<Vec<u8>> {
        if operation != "status" {
            arguments.insert("id".into(), self.id.clone());
        }
        arguments.insert("op".into(), operation);
        Ok(serde_json::to_vec(&arguments)?)
    }

    fn decode(&self, status: bool, bytes: &[u8]) -> Result<String> {
        let body = match serde_json::from_slice(bytes)? {
            Reply::Ok(body) => body.get(),
            Reply::Error(reason) => anyhow::bail!("{reason}"),
        };
        if status {
            let value: serde_json::Value = serde_json::from_str(body)?;
            ensure!(value["id"].as_str() == Some(&self.id), "Stale TUN session");
        }
        Ok(body.to_owned())
    }
}

#[async_trait::async_trait]
impl TunControlChannel for DesktopTun {
    async fn request(
        &self,
        operation: String,
        arguments: HashMap<String, String>,
    ) -> Result<String, ControllerError> {
        // Queue a large group locally so probes do not occupy every service connection.
        let _slot = if operation == "delay" {
            Some(
                self.delays
                    .acquire()
                    .await
                    .context("TUN controller closed")?,
            )
        } else {
            None
        };
        let status = operation == "status";
        let message = self.encode(operation, arguments)?;
        let reply = request(&message).await?;
        Ok(self.decode(status, &reply)?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Operation;

    #[test]
    fn session_requests_match_the_v1_service_protocol() {
        let channel = DesktopTun::new("active".into());
        for (operation, expected) in [
            (Operation::Version, json!({"op":"status"})),
            (Operation::Mode, json!({"op":"mode","id":"active"})),
            (Operation::Proxies, json!({"op":"proxies","id":"active"})),
            (
                Operation::Connections,
                json!({"op":"connections","id":"active"}),
            ),
            (Operation::Overview, json!({"op":"overview","id":"active"})),
            (
                Operation::default_delay("A"),
                json!({"op":"delay","id":"active","name":"A"}),
            ),
            (
                Operation::Select {
                    group: "组 /?",
                    name: "A",
                },
                json!({"op":"select","id":"active","group":"组 /?","name":"A"}),
            ),
        ] {
            let (name, args) = operation.service_request().unwrap();
            let wire = channel.encode(name.into(), args).unwrap();
            serde_json::from_slice::<Request>(&wire).unwrap();
            assert_eq!(
                serde_json::from_slice::<serde_json::Value>(&wire).unwrap(),
                expected
            );
        }
    }

    #[test]
    fn session_responses_check_status_and_preserve_service_errors() {
        let channel = DesktopTun::new("active".into());
        channel
            .decode(true, br#"{"ok":{"id":"active","installed":true}}"#)
            .unwrap();
        for stale in [
            br#"{"ok":{"id":"other"}}"#.as_slice(),
            br#"{"ok":{"installed":false}}"#,
        ] {
            assert_eq!(
                channel.decode(true, stale).unwrap_err().to_string(),
                "Stale TUN session"
            );
        }
        assert_eq!(channel.decode(false, br#"{"ok":null}"#).unwrap(), "null");
        assert_eq!(
            channel
                .decode(false, br#"{"error":"TUN session stopped"}"#)
                .unwrap_err()
                .to_string(),
            "TUN session stopped"
        );
    }

    #[tokio::test]
    async fn queued_probes_wait_before_ipc_without_blocking_other_operations() {
        let channel = DesktopTun::new("active".into());
        let slots = channel
            .delays
            .acquire_many(MAX_DELAYS as u32)
            .await
            .unwrap();
        // Missing arguments make each request fail validation before contacting the OS service.
        let mut cx = std::task::Context::from_waker(std::task::Waker::noop());
        let mut probe = channel.request("delay".into(), HashMap::new());
        assert!(probe.as_mut().poll(&mut cx).is_pending());
        let mut select = channel.request("select".into(), HashMap::new());
        assert!(select.as_mut().poll(&mut cx).is_ready());
        drop(slots);
        assert!(probe.as_mut().poll(&mut cx).is_ready());
        assert_eq!(channel.delays.available_permits(), MAX_DELAYS);
    }

    #[tokio::test]
    async fn desktop_ipc_exchanges_one_framed_message_per_connection() {
        #[cfg(windows)]
        let (client, mut server) = {
            use tokio::net::windows::named_pipe::{ClientOptions, ServerOptions};
            let name = format!(r"\\.\pipe\wings-tun-test-{}", std::process::id());
            let server = ServerOptions::new()
                .first_pipe_instance(true)
                .create(&name)
                .unwrap();
            let client = ClientOptions::new().open(&name).unwrap();
            server.connect().await.unwrap();
            (client, server)
        };
        #[cfg(unix)]
        let (client, mut server) = tokio::net::UnixStream::pair().unwrap();
        let payload = b"{\"op\":\"status\"}\n";
        let response = b"{\"ok\":{\"installed\":true}}\n";
        let serve = async {
            assert_eq!(frame(&mut server).await.unwrap(), payload);
            server.write_all(response).await.unwrap();
        };
        let (_, result) = tokio::join!(serve, exchange(client, payload));
        assert_eq!(result.unwrap(), response);
    }

    #[tokio::test]
    async fn rejects_invalid_requests_before_connecting_and_incomplete_replies() {
        assert!(tun_request(r#"{"op":"stop"}"#.into()).await.is_err());
        assert!(request(&vec![b' '; LIMIT]).await.is_err());
        assert!(frame(b"{}".as_slice()).await.is_err());
    }
}
