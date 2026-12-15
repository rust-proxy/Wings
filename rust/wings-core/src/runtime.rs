use clash_lib::config::RuntimeConfig;
use futures_util::future::{BoxFuture, FutureExt, Shared};
#[cfg(any(target_os = "android", test))]
use std::time::Duration;
use std::{error::Error, sync::Arc};
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;

type Exit = Result<(), Arc<dyn Error + Send + Sync>>;

/// Keep kernel errors (which can contain configuration data) inside the host.
#[cfg(any(target_os = "android", test))]
#[derive(Debug, PartialEq, thiserror::Error, uniffi::Error)]
pub enum SessionError {
    #[error("Proxy startup failed")]
    StartupFailed,
    #[error("Proxy stopped before becoming ready")]
    StoppedBeforeReady,
    #[error("Timed out waiting for the proxy controller")]
    ReadyTimeout,
    #[error("Proxy exited unexpectedly")]
    UnexpectedExit,
}

/// One running kernel. Clones observe and stop the same instance.
#[derive(Clone)]
pub struct CoreInstance {
    stop: CancellationToken,
    exit: Shared<BoxFuture<'static, Exit>>,
}

impl CoreInstance {
    /// Spawn on the caller's Tokio runtime using the host's prepared configuration.
    /// The host checks readiness via its controller and, for TUN, the interface.
    pub fn start(config: RuntimeConfig, work_dir: String) -> Self {
        let stop = CancellationToken::new();
        let token = stop.clone();
        let task = tokio::spawn(async move {
            if token.is_cancelled() {
                return Ok(());
            }
            let (logs, _) = broadcast::channel(100);
            // The kernel consumes cancellation and stops its listeners before returning.
            // Dropping the start future on cancellation would skip that cleanup.
            clash_lib::start(config, work_dir, None, logs, token).await
        });
        let exit = async move {
            match task.await {
                Ok(result) => result.map_err(|error| Arc::new(error) as _),
                Err(error) => Err(Arc::new(error) as _),
            }
        }
        .boxed()
        .shared();
        Self { stop, exit }
    }

    pub fn shutdown(&self) {
        self.stop.cancel();
    }

    /// Cancel-safe. All waiters see the same result, including late waiters.
    pub async fn await_stopped(&self) -> Exit {
        self.exit.clone().await
    }

    #[cfg(any(target_os = "android", test))]
    pub(crate) async fn await_controller(
        &self,
        controller: &wings_controller::ClashController,
        limit: Duration,
    ) -> Result<(), SessionError> {
        use tokio::time::sleep;

        // Race even an unresponsive controller against exit, cancellation and the deadline.
        tokio::select! {
            biased;
            result = self.await_stopped() => Err(match result {
                Err(_) => SessionError::StartupFailed,
                Ok(()) => SessionError::StoppedBeforeReady,
            }),
            _ = self.stop.cancelled() => Err(SessionError::StoppedBeforeReady),
            _ = sleep(limit) => Err(SessionError::ReadyTimeout),
            _ = async {
                while controller.check_ready().await.is_err() {
                    sleep(Duration::from_millis(100)).await;
                }
            } => Ok(()),
        }
    }

    #[cfg(any(target_os = "android", test))]
    pub(crate) async fn await_shutdown(&self) -> Result<(), SessionError> {
        match self.await_stopped().await {
            Ok(()) if self.stop.is_cancelled() => Ok(()),
            _ => Err(SessionError::UnexpectedExit),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use wings_controller::ClashController;

    #[tokio::test]
    async fn readiness_waits_for_a_successful_controller_response() {
        use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};

        let listener = tokio::net::TcpListener::bind(("127.0.0.1", 0))
            .await
            .unwrap();
        let controller =
            ClashController::loopback(listener.local_addr().unwrap().port(), String::new());
        let dir = tempfile::tempdir().unwrap();
        let config = clash_lib::Config::Str("{}".into()).try_parse().unwrap();
        let instance = CoreInstance::start(config, dir.path().to_string_lossy().into_owned());
        let serve = async {
            for status in ["503 Unavailable", "200 OK"] {
                let (stream, _) = listener.accept().await.unwrap();
                let mut reader = BufReader::new(stream);
                let mut headers = String::new();
                while !headers.ends_with("\r\n\r\n") {
                    assert_ne!(reader.read_line(&mut headers).await.unwrap(), 0);
                }
                assert!(headers.starts_with("GET /version "));
                let reply =
                    format!("HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                reader.get_mut().write_all(reply.as_bytes()).await.unwrap();
            }
        };
        let limit = Duration::from_secs(5);
        tokio::time::timeout(limit, async {
            let (result, ()) = tokio::join!(instance.await_controller(&controller, limit), serve);
            result.unwrap();
        })
        .await
        .unwrap();
        // The listener is still open, but nobody will answer the next request.
        assert_eq!(
            instance
                .await_controller(&controller, Duration::from_millis(50))
                .await,
            Err(SessionError::ReadyTimeout),
        );
        instance.shutdown();
        assert_eq!(
            instance.await_controller(&controller, limit).await,
            Err(SessionError::StoppedBeforeReady),
        );
        instance.await_shutdown().await.unwrap();
    }

    #[tokio::test]
    async fn stopped_kernel_releases_its_listener_before_restart() {
        use std::net::{Ipv4Addr, TcpListener};
        use tokio::time::{Duration, sleep, timeout};

        let address = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))
            .unwrap()
            .local_addr()
            .unwrap();
        let dir = tempfile::tempdir().unwrap();
        for _ in 0..2 {
            let config = clash_lib::Config::Str(format!(
                "mixed-port: {}\nbind-address: 127.0.0.1\nrules: [\"MATCH,DIRECT\"]\n",
                address.port()
            ))
            .try_parse()
            .unwrap();
            let instance = CoreInstance::start(config, dir.path().to_string_lossy().into_owned());
            timeout(Duration::from_secs(10), async {
                loop {
                    match TcpListener::bind(address) {
                        Err(e) if e.kind() == std::io::ErrorKind::AddrInUse => break,
                        Err(e) => panic!("cannot probe listener: {e}"),
                        Ok(listener) => drop(listener),
                    }
                    sleep(Duration::from_millis(20)).await;
                }
            })
            .await
            .expect("kernel did not open the listener");

            instance.shutdown();
            timeout(Duration::from_secs(10), instance.await_stopped())
                .await
                .expect("kernel did not stop")
                .unwrap();
            TcpListener::bind(address).expect("listener still in use after await_stopped");
        }
    }

    #[tokio::test]
    async fn all_waiters_receive_kernel_startup_errors() {
        // Fails during component creation, before opening a TUN device.
        let yaml = "interface-name: wings-missing-test-interface\ntun: { enable: true }";
        let config = clash_lib::Config::Str(yaml.into()).try_parse().unwrap();
        let dir = tempfile::tempdir().unwrap();
        let instance = CoreInstance::start(config, dir.path().to_string_lossy().into_owned());
        let controller = ClashController::new("unused.sock".into());
        assert_eq!(
            instance
                .await_controller(&controller, Duration::from_secs(5))
                .await,
            Err(SessionError::StartupFailed),
        );
        assert_eq!(
            instance.await_shutdown().await,
            Err(SessionError::UnexpectedExit)
        );
        let (first, second) = tokio::join!(instance.await_stopped(), instance.await_stopped());
        let error = first.unwrap_err();
        assert!(error.to_string().contains("wings-missing-test-interface"));
        assert!(Arc::ptr_eq(&error, &second.unwrap_err()));
    }

    #[tokio::test]
    async fn stopping_before_startup_wakes_all_waiters() {
        let config = clash_lib::Config::Str("{}".into()).try_parse().unwrap();
        let dir = tempfile::tempdir().unwrap();
        let instance = CoreInstance::start(config, dir.path().to_string_lossy().into_owned());
        let other = instance.clone();
        instance.shutdown();
        let (first, second) = tokio::join!(instance.await_stopped(), other.await_stopped());
        first.unwrap();
        second.unwrap();
        other.shutdown();
        other.await_stopped().await.unwrap();
    }
}
