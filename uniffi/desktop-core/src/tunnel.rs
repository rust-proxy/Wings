use anyhow::{Context, Result, bail, ensure};
use clash_lib::config::{InternalConfig, config::Controller, safe_paths::SafePaths};
use network_interface::{NetworkInterface, NetworkInterfaceConfig};
use serde_json::{Value, json};
use std::{io::BufRead, path::Path, time::Duration};
use tokio_util::sync::CancellationToken;

pub const DEVICE: &str = if cfg!(target_os = "macos") {
    "utun198"
} else {
    "WingsTun"
};
const NETWORKS: [&str; 4] = ["0.0.0.0", "128.0.0.0", "::", "8000::"];

fn keys(value: &Value, allowed: &[&str], section: &str) -> Result<()> {
    for key in value
        .as_object()
        .context("Expected a configuration mapping")?
        .keys()
    {
        ensure!(
            allowed.contains(&key.as_str()),
            "Unsupported TUN {section} field: {key}"
        );
    }
    Ok(())
}

// Only inline data crosses the privilege boundary. Never let a user profile
// select a driver, controller, listener, provider cache, executable or asset path.
fn config(profile: &str, controller: &str) -> Result<InternalConfig> {
    let mut doc: Value =
        yaml_serde::from_str(profile).map_err(|_| anyhow::anyhow!("Invalid YAML profile"))?;
    let obj = doc
        .as_object_mut()
        .context("Expected a Clash configuration")?;
    for key in [
        "tun",
        "port",
        "socks-port",
        "mixed-port",
        "allow-lan",
        "bind-address",
        "external-controller",
        "secret",
        "log-level",
        "ipv6",
    ] {
        obj.remove(key);
    }
    keys(
        &doc,
        &["mode", "proxies", "proxy-groups", "rules", "dns", "hosts"],
        "profile",
    )?;
    if let Some(proxies) = doc.get("proxies") {
        for p in proxies.as_array().context("Expected inline proxies")? {
            let kind = p["type"].as_str().context("Missing proxy type")?;
            ensure!(
                matches!(
                    kind,
                    "http"
                        | "socks5"
                        | "ss"
                        | "trojan"
                        | "vmess"
                        | "vless"
                        | "tuic"
                        | "hysteria2"
                        | "anytls"
                        | "naive"
                ),
                "Unsupported TUN proxy type: {kind}"
            );
            keys(
                p,
                &[
                    "type",
                    "name",
                    "server",
                    "port",
                    "username",
                    "password",
                    "cipher",
                    "udp",
                    "tls",
                    "sni",
                    "servername",
                    "skip-cert-verify",
                    "uuid",
                    "alterId",
                    "alter-id",
                    "network",
                    "flow",
                    "alpn",
                    "congestion-controller",
                    "udp-relay-mode",
                    "disable-sni",
                    "reduce-rtt",
                    "heartbeat-interval",
                    "udp-over-stream",
                    "up",
                    "down",
                    "obfs",
                    "obfs-password",
                    "client-fingerprint",
                    "fingerprint",
                    "encryption",
                    "ws-opts",
                    "grpc-opts",
                    "reality-opts",
                ],
                "proxy",
            )?;
            for (key, fields) in [
                ("ws-opts", &["path", "headers"][..]),
                ("grpc-opts", &["grpc-service-name"]),
                ("reality-opts", &["public-key", "short-id"]),
            ] {
                if let Some(opts) = p.get(key) {
                    keys(opts, fields, key)?;
                }
            }
        }
    }
    if let Some(groups) = doc.get("proxy-groups") {
        for g in groups.as_array().context("Expected inline proxy groups")? {
            keys(
                g,
                &[
                    "name",
                    "type",
                    "proxies",
                    "url",
                    "interval",
                    "tolerance",
                    "lazy",
                    "strategy",
                ],
                "group",
            )?;
        }
    }
    if let Some(dns) = doc.get("dns") {
        keys(
            dns,
            &[
                "enable",
                "ipv6",
                "nameserver",
                "default-nameserver",
                "fallback",
                "enhanced-mode",
                "fake-ip-range",
                "fake-ip-range6",
                "fake-ip-filter",
                "use-hosts",
            ],
            "DNS",
        )?;
    }
    doc["ipv6"] = json!(true);
    // All routes belong to the new non-persistent link. Losing the worker
    // releases them even on SIGKILL, without deleting a physical default,
    // a shared policy rule or a system DNS setting.
    doc["tun"] = json!({"enable":true,"device-id":DEVICE,"auto-route":false,"mtu":1500,
        "gateway":"198.18.0.1/30","gateway-v6":"fdfe:5747::1/126",
        "routes":NETWORKS.map(|ip| format!("{ip}/1")),
        "dns-hijack":cfg!(windows) && doc["dns"]["enable"] == true});
    #[cfg(target_os = "linux")]
    {
        doc["tun"]["routes"] = json!([]);
        doc["tun"]["so-mark"] = json!(30421);
        doc["routing-mark"] = json!(30421);
    }
    let mut cfg = clash_lib::Config::Str(doc.to_string())
        .try_parse()
        .map_err(|_| anyhow::anyhow!("Invalid inline Clash configuration"))?;
    cfg.general.controller = Controller {
        external_controller_ipc: Some(controller.into()),
        #[cfg(windows)]
        pipe_sddl: Some("D:P(A;;GA;;;SY)".into()),
        ..Default::default()
    };
    Ok(cfg)
}

pub fn interface() -> Result<Option<u32>> {
    Ok(NetworkInterface::show()?
        .into_iter()
        .find(|i| i.name == DEVICE)
        .map(|i| i.index))
}

#[cfg(not(target_os = "linux"))]
pub fn routes_ready() -> Result<bool> {
    let Some(index) = interface()? else {
        return Ok(false);
    };
    let routes = route_manager::RouteManager::new()?.list()?;
    Ok(NETWORKS.iter().all(|net| {
        let ip: std::net::IpAddr = net.parse().unwrap();
        routes.iter().any(|r| {
            r.prefix() == 1
                && r.destination() == ip
                && (r.if_index() == Some(index) || r.if_name().is_some_and(|name| name == DEVICE))
        })
    }))
}

pub fn api(endpoint: &str) -> Result<reqwest::Client> {
    let builder = reqwest::Client::builder()
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(Duration::from_secs(8));
    #[cfg(unix)]
    let builder = builder.unix_socket(std::path::PathBuf::from(endpoint));
    #[cfg(windows)]
    let builder = builder.windows_named_pipe(endpoint.to_owned());
    Ok(builder.build()?)
}

pub async fn worker(endpoint: String) -> Result<()> {
    let cwd = std::env::current_dir()?;
    SafePaths::install(&cwd, false)?;
    let mut line = String::new();
    std::io::stdin().lock().read_line(&mut line)?;
    let profile: String = serde_json::from_str(&line)?;
    let cfg = config(&profile, &endpoint)?;
    ensure!(
        interface()?.is_none(),
        "TUN interface {DEVICE} already exists"
    );
    #[cfg(target_os = "linux")]
    let uplink =
        clash_lib::app::net::get_outbound_interface().context("No TUN uplink available")?;
    #[cfg(target_os = "linux")]
    let mut policy_installed = false;
    let stop = CancellationToken::new();
    let closed = stop.clone();
    std::thread::spawn(move || {
        let _ = std::io::stdin().lock().read_line(&mut String::new());
        closed.cancel();
    });
    let (logs, _) = tokio::sync::broadcast::channel(16);
    let client = api(&endpoint)?;
    let core = clash_lib::start(
        cfg,
        cwd.to_string_lossy().into_owned(),
        None,
        logs,
        stop.clone(),
    );
    tokio::pin!(core);
    tokio::select! {
        result = &mut core => result?,
        _ = stop.cancelled() => (),
        result = async {
            tokio::time::timeout(Duration::from_secs(30), async {
                loop {
                    #[cfg(target_os="linux")]
                    if !policy_installed && interface()?.is_some() {
                        crate::linux_routes::install(&cwd, &uplink)?;
                        policy_installed = true;
                    }
                    if interface()?.is_some() && routes_ready()? && client.get("http://localhost/version").send().await.is_ok_and(|r|r.status().is_success()) { break; }
                    tokio::time::sleep(Duration::from_millis(150)).await;
                }
                anyhow::Ok(())
            }).await.context("Timed out waiting for dual-stack TUN routes and controller")??;
            println!("ready");
            loop {
                tokio::time::sleep(Duration::from_secs(2)).await;
                if !routes_ready()? { bail!("TUN routes disappeared"); }
            }
        } => return result,
    }
    Ok(())
}

pub fn endpoint(work: &Path, id: &str) -> String {
    if cfg!(windows) {
        format!(r"\\.\pipe\wings-core-{id}")
    } else {
        work.join("controller.sock").to_string_lossy().into_owned()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn rejects_external_assets_and_privileged_operations() {
        for text in [
            "proxy-providers: {}",
            "listeners: []",
            "external-ui: /tmp",
            "proxies: [{type: naive, cronet-lib-path: /tmp/library}]",
            "dns: {listen: '0.0.0.0:53'}",
        ] {
            assert!(config(text, "internal").is_err());
        }
    }
    #[test]
    fn replaces_profile_device_and_controller() {
        let cfg = config(
            "tun: {device: fd://2}\nexternal-controller: '0.0.0.0:80'\nmixed-port: 80",
            "internal",
        )
        .unwrap();
        assert_eq!(cfg.tun.device_id, DEVICE);
        assert_eq!(
            cfg.tun.routes.len(),
            if cfg!(target_os = "linux") { 0 } else { 4 }
        );
        assert!(cfg.general.controller.external_controller.is_none());
        assert!(cfg.listeners.is_empty());
    }
}

#[cfg(target_os = "linux")]
use crate::linux_routes::ready as routes_ready;
