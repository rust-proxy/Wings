#![cfg(any(target_os = "android", test))]

use wings_runtime::{CoreInstance, validate_proxy_groups};

mod android_config;
mod download;
#[cfg(target_os = "android")]
mod initialization;
#[cfg(target_os = "android")]
mod instance;
#[cfg(target_os = "android")]
mod log;
#[cfg(target_os = "android")]
mod profile_transfer;
mod runtime;
#[cfg(target_os = "android")]
mod tproxy;
mod update;

uniffi::setup_scaffolding!();
wings_controller::uniffi_reexport_scaffolding!();

#[cfg(all(target_os = "android", feature = "jemallocator"))]
#[global_allocator]
static GLOBAL: tikv_jemallocator::Jemalloc = tikv_jemallocator::Jemalloc;

#[cfg(all(target_os = "android", feature = "mimalloc"))]
#[global_allocator]
static GLOBAL: ::mimalloc::MiMalloc = ::mimalloc::MiMalloc;

type EyreError = eyre::Error;

#[uniffi::remote(Object)]
pub struct EyreError;

#[uniffi::export]
pub fn format_eyre_error(err: &EyreError) -> String {
    err.to_string()
}
