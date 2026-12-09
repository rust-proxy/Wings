use std::{collections::HashMap, time::Duration};

use bytes::Bytes;
use eyre::{Context, Result, bail};
use once_cell::sync::OnceCell;
use reqwest::{Client, Method};
use urlencoding::encode;

use crate::{DELAY_TIMEOUT, DELAY_URL};

pub enum Operation<'a> {
    Version,
    Mode,
    Proxies,
    Overview,
    Connections,
    Select {
        group: &'a str,
        name: &'a str,
    },
    Delay {
        name: &'a str,
        url: &'a str,
        timeout: i32,
    },
}

fn proxy_path(name: &str) -> Result<String> {
    if matches!(name, "." | "..") {
        bail!("Cannot address proxy or group named '{name}': reqwest normalizes dot path segments");
    }
    Ok(format!("/proxies/{}", encode(name)))
}

impl<'a> Operation<'a> {
    pub fn default_delay(name: &'a str) -> Self {
        Self::Delay {
            name,
            url: DELAY_URL,
            timeout: DELAY_TIMEOUT,
        }
    }

    pub(crate) fn service_request(&self) -> Result<(&'static str, HashMap<String, String>)> {
        let mut args = HashMap::new();
        let op = match *self {
            Self::Version => "status",
            Self::Mode => "mode",
            Self::Proxies => "proxies",
            Self::Overview => "overview",
            Self::Select { group, name } => {
                args.insert("group".into(), group.into());
                args.insert("name".into(), name.into());
                "select"
            }
            Self::Delay {
                name,
                url: DELAY_URL,
                timeout: DELAY_TIMEOUT,
            } => {
                args.insert("name".into(), name.into());
                "delay"
            }
            Self::Delay { .. } => bail!("TUN service supports only the default delay probe"),
            Self::Connections => bail!("TUN service does not expose connection details"),
        };
        Ok((op, args))
    }
}

enum Endpoint {
    Unix(String),
    Loopback { port: u16, secret: String },
    Worker(String),
}

pub struct HttpController {
    endpoint: Endpoint,
    client: OnceCell<Client>,
}

impl HttpController {
    fn new(endpoint: Endpoint) -> Self {
        Self {
            endpoint,
            client: OnceCell::new(),
        }
    }

    pub(crate) fn unix(path: String) -> Self {
        Self::new(Endpoint::Unix(path))
    }
    pub(crate) fn loopback(port: u16, secret: String) -> Self {
        Self::new(Endpoint::Loopback { port, secret })
    }
    pub fn worker(path: String) -> Self {
        Self::new(Endpoint::Worker(path))
    }

    pub async fn execute(&self, op: Operation<'_>) -> Result<Bytes> {
        let (method, path) = match op {
            Operation::Version => (Method::GET, "/version".into()),
            Operation::Mode => (Method::GET, "/configs".into()),
            Operation::Proxies => (Method::GET, "/proxies".into()),
            Operation::Overview | Operation::Connections => (Method::GET, "/connections".into()),
            Operation::Select { group, .. } => (Method::PUT, proxy_path(group)?),
            Operation::Delay { name, url, timeout } => (
                Method::GET,
                format!(
                    "{}/delay?url={}&timeout={timeout}",
                    proxy_path(name)?,
                    encode(url)
                ),
            ),
        };
        let client = self.client.get_or_try_init(|| {
            let builder = Client::builder()
                .http1_only()
                .no_proxy()
                .redirect(reqwest::redirect::Policy::none())
                .retry(reqwest::retry::never())
                .pool_idle_timeout(Duration::from_secs(15))
                .pool_max_idle_per_host(1);
            let builder = match &self.endpoint {
                Endpoint::Loopback { .. } => builder
                    .connect_timeout(Duration::from_secs(2))
                    .timeout(Duration::from_secs(10)),
                #[cfg(unix)]
                Endpoint::Unix(path) => builder.unix_socket(path.as_str()),
                #[cfg(not(unix))]
                Endpoint::Unix(_path) => {
                    bail!("Unix domain socket transport unavailable on this platform")
                }
                Endpoint::Worker(path) => {
                    let builder = builder.timeout(Duration::from_secs(8));
                    #[cfg(unix)]
                    let builder = builder.unix_socket(path.as_str());
                    #[cfg(windows)]
                    let builder = builder.windows_named_pipe(path.clone());
                    builder
                }
            };
            builder
                .build()
                .wrap_err("Failed to build controller HTTP client")
        })?;
        let mut request = match &self.endpoint {
            Endpoint::Loopback { port, secret } => client
                .request(method, format!("http://127.0.0.1:{port}{path}"))
                .bearer_auth(secret),
            _ => client.request(method, format!("http://localhost{path}")),
        }
        .header(reqwest::header::CONTENT_TYPE, "application/json");
        if let Operation::Select { name, .. } = op {
            request = request.body(serde_json::to_vec(&serde_json::json!({"name":name}))?);
        }
        let response = request.send().await.wrap_err("HTTP request failed")?;
        if !response.status().is_success() {
            bail!("HTTP status error: {}", response.status());
        }
        response
            .bytes()
            .await
            .wrap_err("Failed to read response body")
    }
}
