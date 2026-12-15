use crate::{
    CoreInstance, EyreError,
    android_config::{AndroidConfig, ProfileOverride, build_config},
    runtime::{SessionError, await_controller, await_shutdown},
};
use clash_lib::config::def::Config as ConfigDef;
use std::{net::SocketAddr, path::PathBuf, sync::Arc, time::Duration};
use tracing::info;
use wings_controller::ClashController;

#[derive(uniffi::Object)]
pub struct ClashInstance {
    mixed_port: u16,
    core: CoreInstance,
    controller: Arc<ClashController>,
}

#[uniffi::export(async_runtime = "tokio")]
impl ClashInstance {
    /// The configured mixed HTTP/SOCKS port, or zero when none is configured.
    pub fn mixed_port(&self) -> u16 {
        self.mixed_port
    }

    pub async fn await_ready(&self) -> Result<(), SessionError> {
        await_controller(&self.core, &self.controller, Duration::from_secs(20)).await
    }

    pub async fn await_stopped(&self) -> Result<(), SessionError> {
        await_shutdown(&self.core).await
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
    let socket = config
        .general
        .controller
        .external_controller_ipc
        .clone()
        .ok_or_else(|| eyre::eyre!("Missing Android controller socket"))?;
    info!(tun_fd = ?over.tun_fd, "Starting Android core");

    Ok((
        Arc::new(ClashInstance {
            mixed_port,
            controller: ClashController::new(socket),
            core: CoreInstance::start(config, work_dir),
        }),
        tcp_dns,
    ))
}
