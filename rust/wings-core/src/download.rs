use std::{path::Path, time::Duration};

use clash_lib::{Config, Error, config::def::Config as ConfigDef};
use eyre::{Context, Report as EyreError};
use futures_util::StreamExt;
#[cfg(any(target_os = "android", test))]
use tempfile::{NamedTempFile, TempPath};
use tokio::io::AsyncWriteExt;

const SUBSCRIPTION_LIMIT: u64 = 8 * 1024 * 1024;
const TUN_LIMIT: u64 = 2 * 1024 * 1024;

#[cfg(any(target_os = "android", test))]
#[derive(uniffi::Record)]
pub struct DownloadResult {
    pub success: bool,
    pub file_size: u64,
    pub error_message: Option<String>,
}

#[cfg(any(target_os = "android", test))]
#[derive(uniffi::Record)]
pub struct DownloadProgress {
    pub downloaded: u64,
    pub total: u64,
}

#[cfg(any(target_os = "android", test))]
#[uniffi::export(callback_interface)]
pub trait DownloadProgressCallback: Send + Sync {
    fn on_progress(&self, progress: DownloadProgress);
}

#[cfg(any(target_os = "android", test))]
#[uniffi::export(async_runtime = "tokio")]
pub async fn download_file_with_progress(
    url: String,
    output_path: String,
    user_agent: Option<String>,
    proxy_url: Option<String>,
    progress_callback: Option<Box<dyn DownloadProgressCallback>>,
) -> Result<DownloadResult, EyreError> {
    let response = fetch(&url, user_agent, proxy_url).await?;
    if let Some(message) = http_error(&response) {
        return Ok(DownloadResult {
            success: false,
            file_size: 0,
            error_message: Some(message),
        });
    }
    let destination = Path::new(&output_path);
    let (file, staged) = temporary_download(destination)?;
    let file_size = stage_download(response, file, None, progress(progress_callback)).await?;
    staged
        .persist(destination)
        .map_err(std::io::Error::from)
        .wrap_err("Failed to install download")?;
    Ok(DownloadResult {
        success: true,
        file_size,
        error_message: None,
    })
}

#[cfg(any(target_os = "android", test))]
fn progress(callback: Option<Box<dyn DownloadProgressCallback>>) -> impl Fn(u64, u64) {
    move |downloaded, total| {
        if let Some(callback) = &callback {
            callback.on_progress(DownloadProgress { downloaded, total });
        }
    }
}

#[cfg_attr(any(target_os = "android", test), derive(uniffi::Enum))]
pub enum SubscriptionUpdate {
    Updated { file_size: u64 },
    InvalidConfig { detail: String },
}

#[cfg(any(target_os = "android", test))]
#[uniffi::export(async_runtime = "tokio")]
pub async fn update_subscription(
    url: String,
    output_path: String,
    user_agent: Option<String>,
    proxy_url: Option<String>,
    progress_callback: Option<Box<dyn DownloadProgressCallback>>,
) -> Result<SubscriptionUpdate, EyreError> {
    let response = fetch_subscription(&url, user_agent, proxy_url).await?;
    install_subscription(
        response,
        Path::new(&output_path),
        progress(progress_callback),
    )
    .await
}

/// The desktop host owns the new empty staging file and switches its index only
/// on success. Do not leave a second temporary file behind if the CLI is killed.
#[cfg(any(windows, target_os = "linux", target_os = "macos"))]
pub async fn download_subscription(
    url: &str,
    destination: &Path,
    user_agent: Option<String>,
    proxy_url: Option<String>,
    tun: bool,
    validate_mode: impl FnOnce(&str) -> bool,
) -> Result<u64, String> {
    let file = std::fs::OpenOptions::new()
        .write(true)
        .open(destination)
        .map_err(|_| "Cannot open subscription staging file")?;
    if !file.metadata().is_ok_and(|m| m.is_file() && m.len() == 0) {
        return Err("Expected an empty subscription staging file".into());
    }
    let response = fetch_subscription(url, user_agent, proxy_url)
        .await
        .map_err(|e| e.to_string())?;
    match stage_subscription(response, file, destination, tun, |_, _| {}, validate_mode).await {
        Ok(SubscriptionUpdate::Updated { file_size }) => Ok(file_size),
        Ok(SubscriptionUpdate::InvalidConfig { detail }) => Err(detail),
        Err(error) => Err(error.to_string()),
    }
}

pub fn verify_subscription(text: &str, tun: bool) -> Result<(), Error> {
    // Parsing errors may include the entire subscription. Never forward those to a host.
    let invalid = |_| Error::InvalidConfig("Invalid Clash subscription".into());
    let def = text.parse::<ConfigDef>().map_err(invalid)?;
    // Check before the kernel inserts defaults. Desktop TUN replaces the inbounds.
    let inbounds = def.mixed_port.is_some()
        || def.port.is_some()
        || def.socks_port.is_some()
        || def.redir_port.is_some()
        || def.tproxy_port.is_some()
        || def.listeners.as_ref().is_some_and(|v| !v.is_empty())
        || def.inbound_provider.as_ref().is_some_and(|v| !v.is_empty())
        || def.tunnels.as_ref().is_some_and(|v| !v.is_empty());
    let usable = (!tun && inbounds)
        || def.proxy.as_ref().is_some_and(|v| !v.is_empty())
        || def.proxy_group.as_ref().is_some_and(|v| !v.is_empty())
        || def.proxy_provider.as_ref().is_some_and(|v| !v.is_empty())
        || def.rule.as_ref().is_some_and(|v| !v.is_empty())
        || def.dns.enable
        || !def.hosts.is_empty();
    if !usable {
        return Err(Error::InvalidConfig("Empty subscription".into()));
    }
    let config = Config::Def(def).try_parse().map_err(invalid)?;
    crate::validate_proxy_groups(&config)
}

async fn fetch_subscription(
    url: &str,
    user_agent: Option<String>,
    proxy_url: Option<String>,
) -> Result<reqwest::Response, EyreError> {
    let proxy_url = proxy_url.map(|proxy| match proxy.split_once("://") {
        Some((scheme, rest)) if scheme.eq_ignore_ascii_case("socks") => format!("socks5://{rest}"),
        _ => proxy,
    });
    download_client(user_agent, proxy_url)?
        .redirect(reqwest::redirect::Policy::custom(|attempt| {
            if attempt.url().scheme() != "https"
                && attempt
                    .previous()
                    .last()
                    .is_some_and(|url| url.scheme() == "https")
            {
                attempt.error("Refusing insecure subscription redirect")
            } else {
                reqwest::redirect::Policy::limited(10).redirect(attempt)
            }
        }))
        .connect_timeout(Duration::from_secs(10))
        .read_timeout(Duration::from_secs(15))
        .timeout(Duration::from_secs(45))
        .build()
        .map_err(|_| eyre::eyre!("Failed to build HTTP client"))?
        .get(url)
        .send()
        .await
        .map_err(|_| eyre::eyre!("Failed to send download request"))
}

#[cfg(any(target_os = "android", test))]
async fn install_subscription(
    response: reqwest::Response,
    destination: &Path,
    progress: impl Fn(u64, u64),
) -> Result<SubscriptionUpdate, EyreError> {
    let (file, staged) = temporary_download(destination)?;
    let result = stage_subscription(response, file, &staged, false, progress, |_| true).await?;
    if matches!(result, SubscriptionUpdate::Updated { .. }) {
        // Drop the failed TempPath here instead of retaining it in a Kotlin exception.
        staged
            .persist(destination)
            .map_err(std::io::Error::from)
            .wrap_err("Failed to replace subscription")?;
    }
    Ok(result)
}

async fn stage_subscription(
    response: reqwest::Response,
    file: std::fs::File,
    staged: &Path,
    tun: bool,
    progress: impl Fn(u64, u64),
    validate_mode: impl FnOnce(&str) -> bool,
) -> Result<SubscriptionUpdate, EyreError> {
    eyre::ensure!(
        response.status() == reqwest::StatusCode::OK
            && !response
                .headers()
                .contains_key(reqwest::header::CONTENT_RANGE),
        "HTTP {} - expected a complete subscription",
        response.status()
    );
    let limit = if tun { TUN_LIMIT } else { SUBSCRIPTION_LIMIT };
    let file_size = stage_download(response, file, Some(limit), progress).await?;
    let valid = std::fs::read_to_string(staged).is_ok_and(|text| {
        verify_subscription(&text, tun).is_ok() && (!tun || validate_mode(&text))
    });
    if !valid {
        return Ok(SubscriptionUpdate::InvalidConfig {
            detail: "Invalid or empty Clash subscription".into(),
        });
    }
    Ok(SubscriptionUpdate::Updated { file_size })
}

#[cfg(any(target_os = "android", test))]
fn http_error(response: &reqwest::Response) -> Option<String> {
    let status = response.status();
    (!status.is_success()).then(|| {
        format!(
            "HTTP {} - {}",
            status.as_u16(),
            status.canonical_reason().unwrap_or("Unknown")
        )
    })
}

#[cfg(any(target_os = "android", test))]
async fn fetch(
    url: &str,
    user_agent: Option<String>,
    proxy_url: Option<String>,
) -> Result<reqwest::Response, EyreError> {
    download_client(user_agent, proxy_url)?
        .build()
        .map_err(|e| eyre::eyre!("Failed to build HTTP client: {}", e))?
        .get(url)
        .send()
        .await
        .wrap_err("Failed to send download request")
}

pub(crate) fn download_client(
    user_agent: Option<String>,
    proxy_url: Option<String>,
) -> Result<reqwest::ClientBuilder, EyreError> {
    let ua = user_agent.unwrap_or_else(|| "clash-android/1.0".to_string());

    // Build reqwest client. Its `rustls` feature verifies certificates with
    // `rustls-platform-verifier`, i.e. the OS trust store (the Android verifier
    // is initialised in `java_init`), instead of bundled webpki roots.
    let mut client_builder = reqwest::Client::builder()
        .user_agent(&ua)
        .redirect(reqwest::redirect::Policy::limited(10));

    // Add proxy if provided
    if let Some(proxy) = proxy_url {
        let proxy = reqwest::Proxy::all(proxy).map_err(|_| eyre::eyre!("Invalid proxy URL"))?;
        client_builder = client_builder.proxy(proxy);
    }

    Ok(client_builder)
}

#[cfg(any(target_os = "android", test))]
fn temporary_download(destination: &Path) -> Result<(std::fs::File, TempPath), EyreError> {
    let parent = destination
        .parent()
        .ok_or_else(|| eyre::eyre!("Invalid output path"))?;
    Ok(NamedTempFile::new_in(parent)
        .wrap_err("Failed to create temporary download")?
        .into_parts())
}

async fn stage_download(
    response: reqwest::Response,
    file: std::fs::File,
    limit: Option<u64>,
    progress: impl Fn(u64, u64),
) -> Result<u64, EyreError> {
    let expected = response.content_length();
    if let (Some(size), Some(max)) = (expected, limit) {
        eyre::ensure!(size <= max, "Subscription exceeds size limit");
    }
    let total_size = expected.unwrap_or(0);
    progress(0, total_size);

    let mut file = tokio::fs::File::from_std(file);
    let mut stream = response.bytes_stream();
    let mut downloaded = 0;
    while let Some(chunk) = stream.next().await {
        let chunk = chunk.map_err(|_| eyre::eyre!("Failed to read download"))?;
        if let Some(max) = limit {
            eyre::ensure!(
                chunk.len() as u64 <= max - downloaded,
                "Subscription exceeds size limit"
            );
        }
        file.write_all(&chunk)
            .await
            .wrap_err("Failed to write download")?;
        downloaded += chunk.len() as u64;
        progress(downloaded, total_size);
    }
    if limit.is_some() {
        eyre::ensure!(
            expected.is_none_or(|size| size == downloaded),
            "Failed to read download: incomplete subscription"
        );
    }
    file.flush().await.wrap_err("Failed to flush download")?;
    file.sync_all().await.wrap_err("Failed to sync download")?;
    drop(file);
    Ok(downloaded)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::{io::AsyncReadExt, net::TcpListener};

    async fn reply(status: u16, headers: &str, body: &str) -> Result<reqwest::Response, EyreError> {
        let listener = TcpListener::bind("127.0.0.1:0").await?;
        let url = format!("http://{}/", listener.local_addr()?);
        let server = async {
            let (mut stream, _) = listener.accept().await.unwrap();
            let mut request = [0; 4096];
            assert!(stream.read(&mut request).await.unwrap() > 0);
            let reply =
                format!("HTTP/1.1 {status} Reply\r\n{headers}Connection: close\r\n\r\n{body}");
            stream.write_all(reply.as_bytes()).await.unwrap();
        };
        let client = reqwest::Client::builder().no_proxy().build()?;
        let ((), response) = tokio::join!(server, client.get(url).send());
        Ok(response?)
    }

    async fn install(
        destination: &Path,
        status: u16,
        headers: &str,
        body: &str,
    ) -> Result<SubscriptionUpdate, EyreError> {
        let headers = format!("{headers}Content-Length: {}\r\n", body.len());
        install_subscription(reply(status, &headers, body).await?, destination, |_, _| {}).await
    }

    #[tokio::test]
    async fn incomplete_or_oversized_subscriptions_keep_the_last_good_file() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("profile.yaml");
        let good = "mixed-port: 7890\n";
        std::fs::write(&path, good).unwrap();
        for (length, expected) in [
            (100, "Failed to read download"),
            (SUBSCRIPTION_LIMIT + 1, "Subscription exceeds size limit"),
        ] {
            let response = reply(
                200,
                &format!("Content-Length: {length}\r\n"),
                "mixed-port: 7891\n",
            )
            .await
            .unwrap();
            let error = install_subscription(response, &path, |_, _| {})
                .await
                .err()
                .unwrap();
            assert!(error.to_string().starts_with(expected));
            assert_eq!(std::fs::read_to_string(&path).unwrap(), good);
            assert_eq!(dir.path().read_dir().unwrap().count(), 1);
        }
    }

    #[tokio::test]
    async fn streaming_limit_and_progress_apply_without_content_length() {
        for limit in [3, 4] {
            let response = reply(
                200,
                "Transfer-Encoding: chunked\r\n",
                "2\r\nab\r\n2\r\ncd\r\n0\r\n\r\n",
            )
            .await
            .unwrap();
            let file = tempfile::NamedTempFile::new().unwrap();
            let progress = std::cell::RefCell::new(Vec::new());
            let result =
                stage_download(response, file.reopen().unwrap(), Some(limit), |n, total| {
                    progress.borrow_mut().push((n, total))
                })
                .await;
            assert_eq!(progress.borrow().first(), Some(&(0, 0)));
            assert!(file.as_file().metadata().unwrap().len() <= limit);
            if limit == 4 {
                assert_eq!(result.unwrap(), limit);
                assert_eq!(progress.borrow().last(), Some(&(4, 0)));
            } else {
                assert!(result.unwrap_err().to_string().contains("size limit"));
            }
        }
    }

    #[tokio::test]
    async fn endpoint_and_invalid_yaml_are_not_exposed_by_errors() {
        let secret = "private-subscription-value";
        let url = format!("http://[invalid/{secret}");
        let error = fetch_subscription(&url, None, None).await.unwrap_err();
        assert!(!format!("{error:?}").contains(secret));
        let malformed = format!("rules: [\n# {secret}");
        let error = verify_subscription(&malformed, false).unwrap_err();
        assert!(!error.to_string().contains(secret));
    }

    #[tokio::test]
    async fn only_complete_subscriptions_replace_the_previous_profile() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("profile.yaml");
        let original = b"mixed-port: 7890\n";
        let updated = "mixed-port: 7891\n";
        std::fs::write(&path, original).unwrap();
        for (status, headers, body) in [
            (204, "", ""),
            (206, "", updated),
            (503, "", updated),
            (200, "Content-Range: bytes 0-16/42\r\n", updated),
        ] {
            assert!(install(&path, status, headers, body).await.is_err());
            assert_eq!(std::fs::read(&path).unwrap(), original);
        }
        for body in [
            "",
            "{}",
            "error: expired",
            "proxies: []",
            "rules: [",
            "proxy-groups: [{name: Group, type: select, proxies: [MISSING]}]",
        ] {
            assert!(
                matches!(
                    install(&path, 200, "", body).await.unwrap(),
                    SubscriptionUpdate::InvalidConfig { .. }
                ),
                "{body}"
            );
            assert_eq!(std::fs::read(&path).unwrap(), original);
        }
        assert_eq!(dir.path().read_dir().unwrap().count(), 1);
        for body in [updated, "rules: [\"MATCH,DIRECT\"]\n"] {
            assert!(
                matches!(install(&path, 200, "", body).await.unwrap(), SubscriptionUpdate::Updated { file_size } if file_size == body.len() as u64)
            );
            assert_eq!(std::fs::read(&path).unwrap(), body.as_bytes());
        }
    }
}
