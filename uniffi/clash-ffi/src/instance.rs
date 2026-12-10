use crate::CoreInstance;
use crate::{
    EyreError,
    android_config::{AndroidConfig, ProfileOverride, build_config},
};
use clash_lib::config::def::Config as ConfigDef;
use std::{net::SocketAddr, path::PathBuf, sync::Arc};
use tracing::{error, info};

#[derive(uniffi::Object)]
pub struct ClashInstance {
    mixed_port: u16,
    core: CoreInstance,
}

#[uniffi::export(async_runtime = "tokio")]
impl ClashInstance {
    /// The configured mixed HTTP/SOCKS port, or zero when none is configured.
    pub fn mixed_port(&self) -> u16 {
        self.mixed_port
    }

    pub async fn await_stopped(&self) {
        if let Err(error) = self.core.await_stopped().await {
            error!("clash-rs exited: {error}");
        }
    }

    /// Shut down clash-rs and cancel the background task
    pub fn shutdown(&self) {
        self.core.shutdown();
        info!("clash-rs shutdown");
    }
}

#[uniffi::export(async_runtime = "tokio")]
async fn run_clash(
    config_path: String,
    work_dir: String,
    over: ProfileOverride,
) -> Result<Arc<ClashInstance>, EyreError> {
    let (core, _) = start_android_core(config_path, work_dir, over, None).await?;
    Ok(core)
}

pub(crate) async fn start_android_core(
    config_path: String,
    work_dir: String,
    over: ProfileOverride,
    tproxy_dns: Option<bool>,
) -> Result<(Arc<ClashInstance>, Option<SocketAddr>), EyreError> {
    std::env::set_current_dir(&work_dir)?;
    let AndroidConfig {
        core: config,
        mixed_port,
        tcp_dns,
    } = build_config(
        ConfigDef::try_from(PathBuf::from(&config_path))?,
        &work_dir,
        &over,
        tproxy_dns,
    )?;
    info!(config_path, tun_fd = ?over.tun_fd, "Starting Android core");

    Ok((
        Arc::new(ClashInstance {
            mixed_port,
            core: CoreInstance::start(config, work_dir),
        }),
        tcp_dns,
    ))
}
