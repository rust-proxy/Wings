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
            let (logs, _) = broadcast::channel(100);
            tokio::select! {
                biased;
                _ = token.cancelled() => Ok(()),
                result = clash_lib::start(config, work_dir, None, logs, token.child_token()) => result,
            }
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
}

#[cfg(test)]
mod tests {
    use super::*;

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
        instance.shutdown();
        let (first, second) = tokio::join!(instance.await_stopped(), other.await_stopped());
        first.unwrap();
        second.unwrap();
        other.shutdown();
        other.await_stopped().await.unwrap();
    }
}
