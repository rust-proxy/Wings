mod proxy_groups;
mod runtime;
pub use proxy_groups::validate_proxy_groups;
pub use runtime::CoreInstance;

#[cfg(not(target_os = "android"))]
mod mobile;

uniffi::setup_scaffolding!();

#[cfg(all(target_os = "android", feature = "jemallocator"))]
#[global_allocator]
static GLOBAL: tikv_jemallocator::Jemalloc = tikv_jemallocator::Jemalloc;

#[cfg(all(target_os = "android", feature = "mimalloc"))]
#[global_allocator]
static GLOBAL: ::mimalloc::MiMalloc = ::mimalloc::MiMalloc;

#[cfg(any(target_os = "android", test))]
mod android_config;
wings_controller::uniffi_reexport_scaffolding!();
#[cfg(any(
    target_os = "android",
    windows,
    target_os = "linux",
    target_os = "macos",
    test
))]
mod download;
#[cfg(any(windows, target_os = "linux", target_os = "macos"))]
pub use download::{download_subscription, verify_subscription};
#[cfg(target_os = "android")]
mod initialization;
#[cfg(target_os = "android")]
mod instance;
#[cfg(target_os = "android")]
mod log;
#[cfg(target_os = "android")]
mod profile_transfer;
#[cfg(target_os = "android")]
mod tproxy;
#[cfg(any(target_os = "android", test))]
mod update;

#[cfg(any(target_os = "android", test))]
type EyreError = eyre::Error;
#[cfg(any(target_os = "android", test))]
#[uniffi::remote(Object)]
pub struct EyreError;

#[cfg(any(target_os = "android", test))]
#[uniffi::export]
pub fn format_eyre_error(err: &EyreError) -> String {
    err.to_string()
}
