use std::path::Path;

pub(crate) use wings_runtime::download::download_client;
use wings_runtime::download::{self, DownloadResult, SubscriptionUpdate};

use crate::EyreError;

#[uniffi::remote(Record)]
pub struct DownloadResult {
    pub success: bool,
    pub file_size: u64,
    pub error_message: Option<String>,
}

#[uniffi::remote(Enum)]
pub enum SubscriptionUpdate {
    Updated { file_size: u64 },
    InvalidConfig { detail: String },
}

#[derive(uniffi::Record)]
pub struct DownloadProgress {
    pub downloaded: u64,
    pub total: u64,
}

#[uniffi::export(callback_interface)]
pub trait DownloadProgressCallback: Send + Sync {
    fn on_progress(&self, progress: DownloadProgress);
}

fn progress(callback: Option<Box<dyn DownloadProgressCallback>>) -> impl Fn(u64, u64) {
    move |downloaded, total| {
        if let Some(callback) = &callback {
            callback.on_progress(DownloadProgress { downloaded, total });
        }
    }
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn download_file_with_progress(
    url: String,
    output_path: String,
    user_agent: Option<String>,
    proxy_url: Option<String>,
    progress_callback: Option<Box<dyn DownloadProgressCallback>>,
) -> Result<DownloadResult, EyreError> {
    download::download_file(
        &url,
        Path::new(&output_path),
        user_agent,
        proxy_url,
        progress(progress_callback),
    )
    .await
}

#[uniffi::export(async_runtime = "tokio")]
pub async fn update_subscription(
    url: String,
    output_path: String,
    user_agent: Option<String>,
    proxy_url: Option<String>,
    progress_callback: Option<Box<dyn DownloadProgressCallback>>,
) -> Result<SubscriptionUpdate, EyreError> {
    download::update_subscription(
        &url,
        Path::new(&output_path),
        user_agent,
        proxy_url,
        progress(progress_callback),
    )
    .await
}
