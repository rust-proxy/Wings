use anyhow::{Context, Result};
use clash_lib::config::{
    config::{BindAddress, Controller},
    listener::{CommonInboundOpts, InboundOpts},
    safe_paths::SafePaths,
};
use std::{
    io::{self, BufRead, Write},
    net::{Ipv4Addr, TcpListener},
    path::PathBuf,
};
use tokio_util::sync::CancellationToken;

// stdout carries only the session handshake. The parent owns stdin: closing
// its end (including when the UI process dies) terminates this core.
#[tokio::main]
async fn main() -> Result<()> {
    let profile = PathBuf::from(std::env::args_os().nth(1).context("Missing profile path")?);
    let directory = std::env::current_dir()?;
    SafePaths::install(&directory, false)?;
    let mut config = clash_lib::Config::File(profile.to_string_lossy().into_owned()).try_parse()?;
    if config.listeners.is_empty() && config.inbound_providers.is_empty() && !config.tun.enable {
        config.listeners.insert(InboundOpts::Mixed {
            common_opts: CommonInboundOpts {
                name: "Wings".into(),
                listen: BindAddress::local(),
                port: 7890,
                allow_lan: false,
                fw_mark: None,
            },
            udp: true,
        });
    }
    // clash-rs starts inbound tasks in the background. Surface occupied
    // proxy ports to the UI even when its controller could still start.
    let mut endpoints = Vec::new();
    let mut probes = Vec::new();
    for listener in &config.listeners {
        let kind = match listener {
            InboundOpts::Mixed { .. } => "HTTP / SOCKS",
            InboundOpts::Http { .. } => "HTTP",
            InboundOpts::Socks { .. } => "SOCKS",
            _ => continue,
        };
        let opts = listener.common_opts();
        let address = std::net::SocketAddr::new(opts.listen.0, opts.port);
        probes.push(
            TcpListener::bind(address)
                .with_context(|| format!("Cannot bind {kind} on {address}"))?,
        );
        let host = match address.ip() {
            std::net::IpAddr::V4(ip) if ip.is_unspecified() => Ipv4Addr::LOCALHOST.into(),
            std::net::IpAddr::V6(ip) if ip.is_unspecified() => std::net::Ipv6Addr::LOCALHOST.into(),
            ip => ip,
        };
        endpoints.push(format!(
            "{kind}  {}",
            std::net::SocketAddr::new(host, opts.port)
        ));
    }
    endpoints.sort();
    let secret = uuid::Uuid::new_v4().to_string();
    let address = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))?.local_addr()?;
    config.general.controller = Controller {
        external_controller: Some(address.to_string()),
        secret: Some(secret.clone()),
        ..Default::default()
    };
    let stop = CancellationToken::new();
    let on_close = stop.clone();
    std::thread::spawn(move || {
        let _ = io::stdin().lock().read_line(&mut String::new());
        on_close.cancel();
    });
    let session = serde_json::json!({
        "port": address.port(), "secret": secret, "endpoints": endpoints,
    });
    writeln!(io::stdout().lock(), "{session}")?;
    let (logs, _) = tokio::sync::broadcast::channel(100);
    drop(probes);
    tokio::select! {
        result = clash_lib::start(config, directory.to_string_lossy().into_owned(), None, logs, stop.clone()) => result?,
        _ = stop.cancelled() => (),
    }
    Ok(())
}
