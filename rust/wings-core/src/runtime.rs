use clash_lib::config::RuntimeConfig;
use futures_util::future::{BoxFuture, FutureExt, Shared};
use std::{error::Error, sync::Arc};
use tokio::sync::broadcast;
use tokio_util::sync::CancellationToken;

type Exit = Result<(), Arc<dyn Error + Send + Sync>>;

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

    /// Wait for shutdown to be requested, even when kernel cleanup is still in progress.
    pub async fn await_shutdown_request(&self) {
        self.stop.cancelled().await;
    }

    pub fn is_shutdown_requested(&self) -> bool {
        self.stop.is_cancelled()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
        assert!(!instance.is_shutdown_requested());
        instance.shutdown();
        other.await_shutdown_request().await;
        assert!(other.is_shutdown_requested());
        let (first, second) = tokio::join!(instance.await_stopped(), other.await_stopped());
        first.unwrap();
        second.unwrap();
        other.shutdown();
        other.await_stopped().await.unwrap();
    }
}
