//! Keep the physical defaults in main. An explicitly bound uplink socket
//! and its return packets must pass strict IPv4 reverse-path filtering.
use crate::tunnel::DEVICE;
use anyhow::{Context, Result, bail, ensure};
use serde::{Deserialize, Serialize};
use std::{fs, net::IpAddr, path::Path, process::Command};

const TABLE: &str = "30421";
const LEASE: &str = "routing.json";
const FAMILIES: [&str; 2] = ["-4", "-6"];

#[derive(Serialize, Deserialize)]
enum Rule {
    Physical(IpAddr),
    LocalNetworks,
    Tunnel,
}

impl Rule {
    fn priority(&self) -> &'static str {
        match self {
            Self::Physical(_) => "30419",
            Self::LocalNetworks => "30420",
            Self::Tunnel => "30421",
        }
    }
    fn args(&self) -> Vec<String> {
        match self {
            Self::Physical(addr) => vec![
                "from".into(),
                addr.to_string(),
                "lookup".into(),
                "main".into(),
            ],
            Self::LocalNetworks => ["lookup", "main", "suppress_prefixlength", "0"]
                .map(String::from)
                .to_vec(),
            Self::Tunnel => ["iif", "lo", "fwmark", "0", "lookup", TABLE]
                .map(String::from)
                .to_vec(),
        }
    }
}

fn ip(family: &str, args: &[&str]) -> Result<String> {
    let res = Command::new("ip")
        .arg(family)
        .args(args)
        .output()
        .context("Cannot run iproute2")?;
    ensure!(
        res.status.success(),
        "ip {family} {}: {}",
        args.join(" "),
        String::from_utf8_lossy(&res.stderr).trim()
    );
    Ok(String::from_utf8(res.stdout)?)
}

impl Rule {
    fn change(&self, family: &str, action: &str) -> Result<()> {
        let args = self.args();
        let mut cmd = vec!["rule", action, "pref", self.priority()];
        cmd.extend(args.iter().map(String::as_str));
        ip(family, &cmd)?;
        Ok(())
    }
}

pub fn ready() -> Result<bool> {
    for family in FAMILIES {
        if !ip(family, &["route", "show", "table", TABLE, "dev", DEVICE])?
            .lines()
            .any(|line| line.starts_with("default "))
        {
            return Ok(false);
        }
    }
    Ok(true)
}

pub fn install(work: &Path, uplink: &clash_lib::app::net::OutboundInterface) -> Result<()> {
    let mut rules = Vec::new();
    for (family, addr) in [
        ("-4", uplink.addr_v4.map(IpAddr::V4)),
        ("-6", uplink.addr_v6.map(IpAddr::V6)),
    ] {
        let current = ip(family, &["rule", "show"])?;
        ensure!(
            !current.lines().any(|line| ["30419:", "30420:", "30421:"]
                .iter()
                .any(|p| line.starts_with(p))),
            "Wings TUN policy priorities already in use"
        );
        let routes = ip(family, &["-N", "-j", "route", "show", "table", "all"])?;
        let routes: Vec<serde_json::Value> = serde_json::from_str(&routes)?;
        ensure!(
            !routes
                .iter()
                .any(|r| r["table"] == 30421 || r["table"] == TABLE),
            "Wings TUN route table already in use"
        );
        if let Some(ip) = addr {
            rules.push((family, Rule::Physical(ip)));
        }
        rules.push((family, Rule::LocalNetworks));
        rules.push((family, Rule::Tunnel));
    }
    // Write the exact selectors before mutation so the supervisor can recover
    // even if the worker is killed halfway through adding the two families.
    let lease = work.join(LEASE);
    ensure!(!lease.try_exists()?, "Previous TUN rules need cleanup");
    let tmp = work.join("routing.new");
    fs::write(&tmp, serde_json::to_vec(&rules)?)?;
    fs::rename(tmp, lease)?;
    for family in FAMILIES {
        ip(
            family,
            &["route", "add", "default", "dev", DEVICE, "table", TABLE],
        )?;
    }
    for (family, rule) in rules {
        rule.change(family, "add")?;
    }
    Ok(())
}

pub fn recover(work: &Path) -> Result<()> {
    let path = work.join(LEASE);
    if !path.try_exists()? {
        return Ok(());
    }
    let rules: Vec<(String, Rule)> = serde_json::from_slice(&fs::read(&path)?)?;
    let mut failed = None;
    for (family, rule) in rules.iter().rev() {
        ensure!(
            FAMILIES.contains(&family.as_str()),
            "Invalid TUN routing lease"
        );
        if let Err(e) = rule.change(family, "del")
            && !ip(family, &["rule", "show", "pref", rule.priority()])?
                .trim()
                .is_empty()
        {
            failed = Some(e);
        }
    }
    if let Some(e) = failed {
        bail!("Could not restore routing policy: {e}");
    }
    fs::remove_file(path)?;
    Ok(())
}
