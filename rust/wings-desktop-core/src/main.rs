mod ctl;
#[cfg(target_os = "linux")]
mod linux_routes;
#[cfg(unix)]
#[path = "unix.rs"]
mod platform;
#[cfg(windows)]
#[path = "windows.rs"]
mod platform;
mod service;
mod tunnel;
use anyhow::{Context, Result};
use clash_lib::config::{
    config::{BindAddress, Controller},
    listener::{CommonInboundOpts, InboundOpts},
    safe_paths::SafePaths,
};
use std::{
    io::{self, BufRead, Read, Write},
    net::{Ipv4Addr, TcpListener},
    path::{Path, PathBuf},
};
use wings_core::CoreInstance;

fn main() -> Result<()> {
    let arg = std::env::args_os()
        .nth(1)
        .context("Missing profile path or command")?;
    match arg.to_str() {
        #[cfg(target_os = "linux")]
        Some("--recover-routes") => {
            linux_routes::recover(std::path::Path::new("/var/lib/wings-tun/runtime"))
        }
        Some(command @ ("--check-profile" | "--download-subscription")) => {
            let mut args = std::env::args_os().skip(2);
            let path = PathBuf::from(args.next().context("Missing profile path")?);
            let mode = args.next();
            let tun = mode.as_deref() == Some(std::ffi::OsStr::new("tun"));
            SafePaths::install(&std::env::current_dir()?, false)?;
            if command == "--download-subscription" {
                anyhow::ensure!(
                    tun || mode.as_deref() == Some(std::ffi::OsStr::new("manual")),
                    "Missing subscription mode"
                );
                return download_subscription(&path, tun);
            }
            check_profile(std::fs::read_to_string(path)?, tun, args.next().is_some())
        }
        Some("--ctl") => tokio::runtime::Runtime::new()?.block_on(ctl::run()),
        Some("--request") => tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()?
            .block_on(service::client()),
        Some("--tun-worker") => tokio::runtime::Runtime::new()?.block_on(tunnel::worker(
            std::env::args()
                .nth(2)
                .context("Missing internal endpoint")?,
        )),
        #[cfg(unix)]
        Some("--service") => tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()?
            .block_on(platform::run()),
        #[cfg(windows)]
        Some("--service") => platform::run(),
        _ => tokio::runtime::Runtime::new()?.block_on(manual(PathBuf::from(arg))),
    }
}

// The UI owns the profile index. Only write its new, unpublished file.
fn download_subscription(path: &Path, tun: bool) -> Result<()> {
    #[derive(serde::Deserialize)]
    #[serde(rename_all = "camelCase", deny_unknown_fields)]
    struct Download {
        url: String,
        user_agent: String,
        proxy_url: Option<String>,
    }
    let target = path.symlink_metadata()?;
    anyhow::ensure!(
        target.is_file() && target.len() == 0,
        "Expected a new subscription file"
    );
    // Never put subscription URLs in process arguments or parser diagnostics.
    let input: Download = serde_json::from_reader(io::stdin().lock().take(64 * 1024))
        .map_err(|_| anyhow::anyhow!("Invalid subscription request"))?;
    tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?
        .block_on(wings_core::download_subscription(
            &input.url,
            path,
            Some(input.user_agent),
            input.proxy_url,
            tun,
            |text| tunnel::config(text, "wings-check").is_ok(),
        ))
        .map_err(anyhow::Error::msg)?;
    Ok(())
}

// Validate without opening listeners or starting a service.
fn check_profile(text: String, tun: bool, remote: bool) -> Result<()> {
    if remote {
        wings_core::verify_subscription(&text, tun)?;
        if !tun {
            return Ok(());
        }
    }
    let config = if tun {
        anyhow::ensure!(text.len() <= 2 * 1024 * 1024, "TUN profile too large");
        tunnel::config(&text, "wings-check")?
    } else {
        clash_lib::Config::Str(text)
            .try_parse()
            .map_err(|e| anyhow::anyhow!("Invalid Clash profile: {e}"))?
    };
    wings_core::validate_proxy_groups(&config)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn check_profile_resolves_static_group_dependencies_before_install() {
        for tun in [false, true] {
            for remote in [false, true] {
                for (member, expected) in [
                    ("MISSING", "not found"),
                    ("Group", "circular"),
                    ("", "no proxies"),
                ] {
                    let profile = format!(
                        "proxy-groups: [{{name: Group, type: select, proxies: [{member}]}}]\nrules: [\"MATCH,Group\"]"
                    );
                    let err = check_profile(profile, tun, remote).unwrap_err();
                    assert!(err.to_string().contains(expected), "{err}");
                }
                let nested = "proxy-groups:\n  - {name: Group, type: select, proxies: [Nested, REJECT]}\n  - {name: Nested, type: select, proxies: [DIRECT]}\nrules: [\"MATCH,Group\"]";
                check_profile(nested.into(), tun, remote).unwrap();
                let cycle = nested.replace("[DIRECT]", "[Group]");
                assert!(check_profile(cycle, tun, remote).is_err());
            }
        }
    }

    #[test]
    fn check_profile_distinguishes_providers_from_static_members() {
        let dynamic = "proxy-providers:\n  sub: {type: file, path: ./sub.yaml}\nproxy-groups: [{name: Group, type: select, use: [sub]}]";
        check_profile(dynamic.into(), false, true).unwrap();
        for invalid in [
            dynamic.replace("[sub]", "[unknown]"),
            dynamic.replace("use:", "proxies:"),
        ] {
            assert!(check_profile(invalid, false, true).is_err());
        }
    }

    #[test]
    fn remote_profiles_must_have_settings_used_by_the_selected_mode() {
        check_profile("mixed-port: 7890".into(), false, true).unwrap();
        assert!(check_profile("mixed-port: 7890".into(), true, true).is_err());
        for tun in [false, true] {
            check_profile("hosts: {example.test: 127.0.0.1}".into(), tun, true).unwrap();
            for empty in ["{}", "error: expired", "rules: []", "proxies: []"] {
                assert!(check_profile(empty.into(), tun, true).is_err());
            }
        }
    }

    #[test]
    fn check_profile_reports_specific_tun_and_manual_errors() {
        let tun = "proxy-providers: {}\nrules: [\"MATCH,DIRECT\"]\n";
        let err = check_profile(tun.into(), true, false).unwrap_err();
        assert!(
            err.to_string()
                .contains("Unsupported TUN profile field: proxy-providers"),
            "unexpected error: {err}"
        );

        let err = check_profile("mixed-port: [\n".into(), false, false).unwrap_err();
        assert!(
            err.to_string().contains("Invalid Clash profile"),
            "unexpected error: {err}"
        );

        let err = check_profile("error: expired\n".into(), false, true).unwrap_err();
        assert!(
            err.to_string().contains("Empty subscription"),
            "unexpected error: {err}"
        );

        assert!(check_profile("rules: [\"MATCH,DIRECT\"]".into(), true, true).is_ok());
    }
}

// A manual HTTP/SOCKS session belongs to the parent UI and ends on stdin EOF.
async fn manual(profile: PathBuf) -> Result<()> {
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
    let session = serde_json::json!({
        "port": address.port(), "secret": secret, "endpoints": endpoints,
    });
    writeln!(io::stdout().lock(), "{session}")?;
    drop(probes);
    let core = CoreInstance::start(config, directory.to_string_lossy().into_owned());
    let on_close = core.clone();
    std::thread::spawn(move || {
        let _ = io::stdin().lock().read_line(&mut String::new());
        on_close.shutdown();
    });
    core.await_stopped().await?;
    Ok(())
}
