mod http;
#[cfg(any(windows, target_os = "linux", target_os = "macos"))]
pub mod tun;

use std::{collections::HashMap, sync::Arc, time::Duration};

use bytes::Bytes;
use eyre::Context;
use serde::{Deserialize, Serialize};

pub use http::{HttpController, Operation};

uniffi::setup_scaffolding!();

const STATS_REQUEST_TIMEOUT: Duration = Duration::from_secs(10);
const DELAY_URL: &str = "http://www.gstatic.com/generate_204";
const DELAY_TIMEOUT: i32 = 5000;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum ControllerError {
    #[error("{reason}")]
    Request { reason: String },
}

impl From<eyre::Report> for ControllerError {
    fn from(error: eyre::Report) -> Self {
        Self::Request {
            reason: error.to_string(),
        }
    }
}

/// An authenticated, session-bound TUN service channel.
#[uniffi::export(callback_interface)]
#[async_trait::async_trait]
pub trait TunControlChannel: Send + Sync {
    async fn request(
        &self,
        operation: String,
        arguments: HashMap<String, String>,
    ) -> Result<String, ControllerError>;
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "lowercase")]
enum Mode {
    Rule,
    Global,
    Direct,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct Proxy {
    /// Proxy name
    pub name: String,
    /// Proxy type (e.g., Selector, URLTest, Fallback, Direct, Reject, etc.)
    #[serde(rename = "type")]
    pub proxy_type: String,
    /// All proxy node names contained in the proxy group (only for proxy
    /// groups)
    #[serde(default)]
    pub all: Vec<String>,
    /// Currently selected proxy node name (only for proxy groups)
    pub now: Option<String>,
    /// Delay test history records
    #[serde(default)]
    pub history: Vec<DelayHistory>,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct DelayHistory {
    pub time: String,
    pub delay: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct DelayResponse {
    pub delay: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct MemoryResponse {
    pub inuse: i64,
    pub oslimit: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct Connection {
    pub id: String,
    pub metadata: Metadata,
    pub upload: i64,
    pub download: i64,
    pub start: String,
    pub chains: Vec<String>,
    pub rule: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct Metadata {
    pub network: String,
    #[serde(rename = "type")]
    pub metadata_type: String,
    #[serde(rename = "sourceIP")]
    pub source_ip: String,
    #[serde(rename = "destinationIP")]
    pub destination_ip: String,
    #[serde(rename = "destinationPort")]
    pub destination_port: u16,
    pub host: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
pub struct ConnectionsResponse {
    #[serde(rename = "downloadTotal")]
    pub download_total: i64,
    #[serde(rename = "uploadTotal")]
    pub upload_total: i64,
    pub connections: Vec<Connection>,
}

/// Only the fields displayed by the home screen cross the FFI boundary.
#[derive(Debug, Clone, uniffi::Record)]
pub struct OverviewResponse {
    pub memory: MemoryResponse,
    pub connection_count: u64,
    pub download_total: i64,
    pub upload_total: i64,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OverviewSnapshot {
    memory: i64,
    download_total: i64,
    upload_total: i64,
    #[serde(
        rename(serialize = "connectionCount", deserialize = "connections"),
        deserialize_with = "count_connections"
    )]
    connection_count: u64,
}

fn count_connections<'de, D: serde::Deserializer<'de>>(deserializer: D) -> Result<u64, D::Error> {
    struct Count;

    impl<'de> serde::de::Visitor<'de> for Count {
        type Value = u64;

        fn expecting(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            formatter.write_str("an array of connections")
        }

        fn visit_seq<A: serde::de::SeqAccess<'de>>(self, mut seq: A) -> Result<u64, A::Error> {
            let mut count = 0;
            while seq.next_element::<serde::de::IgnoredAny>()?.is_some() {
                count += 1;
            }
            Ok(count)
        }
    }

    deserializer.deserialize_seq(Count)
}

impl From<OverviewSnapshot> for OverviewResponse {
    fn from(snapshot: OverviewSnapshot) -> Self {
        Self {
            memory: MemoryResponse {
                inuse: snapshot.memory,
                // The core's /memory endpoint also reports no OS limit.
                oslimit: 0,
            },
            connection_count: snapshot.connection_count,
            download_total: snapshot.download_total,
            upload_total: snapshot.upload_total,
        }
    }
}

#[derive(Debug, Deserialize)]
struct ConfigResponse {
    mode: Option<Mode>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct ProxiesResponse {
    pub proxies: indexmap::IndexMap<String, Proxy>,
}

enum Backend {
    Http(HttpController),
    Tun(Box<dyn TunControlChannel>),
}

#[derive(uniffi::Object)]
pub struct ClashController {
    backend: Backend,
}

#[uniffi::export(async_runtime = "tokio")]
impl ClashController {
    #[uniffi::constructor]
    pub fn new(socket_path: String) -> Arc<Self> {
        Arc::new(Self {
            backend: Backend::Http(HttpController::unix(socket_path)),
        })
    }

    #[uniffi::constructor]
    pub fn loopback(port: u16, secret: String) -> Arc<Self> {
        Arc::new(Self {
            backend: Backend::Http(HttpController::loopback(port, secret)),
        })
    }

    #[uniffi::constructor]
    pub fn tun(channel: Box<dyn TunControlChannel>) -> Arc<Self> {
        Arc::new(Self {
            backend: Backend::Tun(channel),
        })
    }

    pub async fn check_ready(&self) -> Result<(), ControllerError> {
        self.bytes(Operation::Version).await.map(|_| ())
    }

    pub async fn get_proxies(&self) -> Result<Vec<Proxy>, ControllerError> {
        let mode = self.get_mode().await?.unwrap_or(Mode::Rule);
        if matches!(mode, Mode::Direct) {
            return Ok(vec![Proxy {
                name: "DIRECT".into(),
                proxy_type: "Direct".into(),
                all: vec![],
                now: None,
                history: vec![],
            }]);
        }
        let ProxiesResponse { mut proxies } = self.request(Operation::Proxies).await?;
        let mut ordered = Vec::with_capacity(proxies.len());
        if let Some(global) = proxies.shift_remove("GLOBAL") {
            let order: indexmap::IndexSet<String> =
                global.all.iter().chain(proxies.keys()).cloned().collect();
            if matches!(mode, Mode::Global) {
                ordered.push(global);
            }
            ordered.extend(order.iter().filter_map(|name| proxies.swap_remove(name)));
        } else {
            ordered.extend(proxies.into_values());
        }
        Ok(ordered)
    }

    pub async fn select_proxy(
        &self,
        group_name: String,
        proxy_name: String,
    ) -> Result<(), ControllerError> {
        self.bytes(Operation::Select {
            group: &group_name,
            name: &proxy_name,
        })
        .await
        .map(|_| ())
    }

    pub async fn get_proxy_delay(
        &self,
        name: String,
        url: Option<String>,
        timeout: Option<i32>,
    ) -> Result<DelayResponse, ControllerError> {
        self.request(Operation::Delay {
            name: &name,
            url: url.as_deref().unwrap_or(DELAY_URL),
            timeout: timeout.unwrap_or(DELAY_TIMEOUT),
        })
        .await
    }

    pub async fn get_connections(&self) -> Result<ConnectionsResponse, ControllerError> {
        tokio::time::timeout(STATS_REQUEST_TIMEOUT, self.request(Operation::Connections))
            .await
            .wrap_err("Connection statistics request timed out")?
    }

    pub async fn get_overview(&self) -> Result<OverviewResponse, ControllerError> {
        let bytes = tokio::time::timeout(STATS_REQUEST_TIMEOUT, self.bytes(Operation::Overview))
            .await
            .wrap_err("Overview statistics request timed out")??;
        match self.backend {
            Backend::Http(_) => Ok(parse::<OverviewSnapshot>(&bytes)?.into()),
            Backend::Tun(_) => {
                #[derive(Deserialize)]
                #[serde(rename_all = "camelCase")]
                struct ServiceOverview {
                    memory: i64,
                    connection_count: u64,
                    download_total: i64,
                    upload_total: i64,
                }
                let summary: ServiceOverview = parse(&bytes)?;
                Ok(OverviewSnapshot {
                    memory: summary.memory,
                    connection_count: summary.connection_count,
                    download_total: summary.download_total,
                    upload_total: summary.upload_total,
                }
                .into())
            }
        }
    }
}

impl ClashController {
    async fn get_mode(&self) -> Result<Option<Mode>, ControllerError> {
        let config: ConfigResponse = self.request(Operation::Mode).await?;
        Ok(config.mode)
    }

    async fn request<T: serde::de::DeserializeOwned>(
        &self,
        op: Operation<'_>,
    ) -> Result<T, ControllerError> {
        parse(&self.bytes(op).await?)
    }

    async fn bytes(&self, op: Operation<'_>) -> Result<Bytes, ControllerError> {
        match &self.backend {
            Backend::Http(http) => Ok(http.execute(op).await?),
            Backend::Tun(channel) => {
                let (name, args) = op.service_request()?;
                Ok(channel.request(name.into(), args).await?.into())
            }
        }
    }
}

fn parse<T: serde::de::DeserializeOwned>(bytes: &[u8]) -> Result<T, ControllerError> {
    Ok(serde_json::from_slice(bytes).wrap_err_with(|| {
        format!(
            "Failed to parse JSON response: {}",
            String::from_utf8_lossy(bytes)
        )
    })?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn overview_preserves_totals_and_counts_without_connection_schema() {
        // Overview does not need the detail fields or their schema. Nested and
        // escaped values must be skipped without mistaking them for records.
        let snapshot: OverviewSnapshot = serde_json::from_str(
            r#"{
                "downloadTotal": 4294967296,
                "uploadTotal": 123,
                "memory": 987654,
                "connections": [
                    {"metadata": {"host": "a,]\"b", "extra": [1, {"x": true}]}},
                    {"id": "second", "chains": ["DIRECT"]}
                ],
                "futureField": {"ignored": true}
            }"#,
        )
        .unwrap();
        let overview: OverviewResponse = snapshot.into();
        assert_eq!(overview.connection_count, 2);
        assert_eq!(overview.download_total, 4294967296);
        assert_eq!(overview.upload_total, 123);
        assert_eq!(overview.memory.inuse, 987654);
        assert_eq!(overview.memory.oslimit, 0);
    }

    #[test]
    fn overview_handles_empty_and_large_connection_lists() {
        for count in [0, 10_000] {
            let entries = std::iter::repeat_n(r#"{"metadata":{"host":"example.com"}}"#, count)
                .collect::<Vec<_>>()
                .join(",");
            let json = format!(
                r#"{{"downloadTotal":0,"uploadTotal":0,"memory":0,"connections":[{entries}]}}"#,
            );
            let snapshot: OverviewSnapshot = serde_json::from_str(&json).unwrap();
            assert_eq!(snapshot.connection_count, count as u64);
        }
    }

    #[test]
    fn overview_rejects_missing_or_malformed_statistics() {
        for json in [
            r#"{"downloadTotal":0,"uploadTotal":0,"memory":0}"#,
            r#"{"downloadTotal":0,"uploadTotal":0,"connections":[]}"#,
            r#"{"downloadTotal":0,"uploadTotal":0,"memory":0,"connections":null}"#,
            r#"{"downloadTotal":0,"uploadTotal":0,"memory":0,"connections":{}}"#,
            r#"{"downloadTotal":0,"uploadTotal":0,"memory":0,"connections":[{"broken":]}"#,
        ] {
            assert!(serde_json::from_str::<OverviewSnapshot>(json).is_err());
        }
    }
}

#[cfg(all(test, unix))]
mod unix_tests;
