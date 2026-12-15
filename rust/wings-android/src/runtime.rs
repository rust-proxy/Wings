use crate::CoreInstance;
use std::time::Duration;
use wings_controller::ClashController;

/// Keep kernel errors (which can contain configuration data) inside the host.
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

pub(crate) async fn await_controller(
    core: &CoreInstance,
    controller: &ClashController,
    limit: Duration,
) -> Result<(), SessionError> {
    use tokio::time::sleep;

    // Race even an unresponsive controller against exit, cancellation and the deadline.
    tokio::select! {
        biased;
        result = core.await_stopped() => Err(match result {
            Err(_) => SessionError::StartupFailed,
            Ok(()) => SessionError::StoppedBeforeReady,
        }),
        _ = core.await_shutdown_request() => Err(SessionError::StoppedBeforeReady),
        _ = sleep(limit) => Err(SessionError::ReadyTimeout),
        _ = async {
            while controller.check_ready().await.is_err() {
                sleep(Duration::from_millis(100)).await;
            }
        } => Ok(()),
    }
}

pub(crate) async fn await_shutdown(core: &CoreInstance) -> Result<(), SessionError> {
    match core.await_stopped().await {
        Ok(()) if core.is_shutdown_requested() => Ok(()),
        _ => Err(SessionError::UnexpectedExit),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
            let (result, ()) = tokio::join!(await_controller(&instance, &controller, limit), serve);
            result.unwrap();
        })
        .await
        .unwrap();
        // The listener is still open, but nobody will answer the next request.
        assert_eq!(
            await_controller(&instance, &controller, Duration::from_millis(50)).await,
            Err(SessionError::ReadyTimeout),
        );
        instance.shutdown();
        assert_eq!(
            await_controller(&instance, &controller, limit).await,
            Err(SessionError::StoppedBeforeReady),
        );
        await_shutdown(&instance).await.unwrap();
    }

    #[tokio::test]
    async fn kernel_startup_error_is_reported_by_both_waits() {
        // Fails during component creation, before opening a TUN device.
        let yaml = "interface-name: wings-missing-test-interface\ntun: { enable: true }";
        let config = clash_lib::Config::Str(yaml.into()).try_parse().unwrap();
        let dir = tempfile::tempdir().unwrap();
        let instance = CoreInstance::start(config, dir.path().to_string_lossy().into_owned());
        let controller = ClashController::new("unused.sock".into());
        assert_eq!(
            await_controller(&instance, &controller, Duration::from_secs(5)).await,
            Err(SessionError::StartupFailed),
        );
        assert_eq!(
            await_shutdown(&instance).await,
            Err(SessionError::UnexpectedExit)
        );
    }
}
