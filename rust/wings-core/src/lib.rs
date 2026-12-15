mod proxy_groups;
mod runtime;
pub use proxy_groups::validate_proxy_groups;
pub use runtime::CoreInstance;

#[cfg(target_os = "ios")]
mod mobile;
#[cfg(target_os = "ios")]
uniffi::setup_scaffolding!();
#[cfg(target_os = "ios")]
wings_controller::uniffi_reexport_scaffolding!();

#[cfg(any(
    target_os = "android",
    windows,
    target_os = "linux",
    target_os = "macos"
))]
pub mod download;
#[cfg(any(windows, target_os = "linux", target_os = "macos"))]
pub use download::{download_subscription, verify_subscription};
