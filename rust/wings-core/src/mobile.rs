use crate::CoreInstance;
use std::sync::Arc;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("{reason}")]
    Failed { reason: String },
}

#[derive(uniffi::Object)]
pub struct ClashInstance(CoreInstance);

/// Start with the extension's prepared Clash YAML and writable working directory.
#[uniffi::export(async_runtime = "tokio")]
async fn start_clash(profile: String, work_dir: String) -> Result<Arc<ClashInstance>, CoreError> {
    let config = clash_lib::Config::Str(profile)
        .try_parse()
        .map_err(|e| CoreError::Failed {
            reason: e.to_string(),
        })?;
    Ok(Arc::new(ClashInstance(CoreInstance::start(
        config, work_dir,
    ))))
}

#[uniffi::export(async_runtime = "tokio")]
impl ClashInstance {
    pub fn shutdown(&self) {
        self.0.shutdown();
    }

    pub async fn await_stopped(&self) -> Result<(), CoreError> {
        self.0.await_stopped().await.map_err(|e| CoreError::Failed {
            reason: e.to_string(),
        })
    }
}
