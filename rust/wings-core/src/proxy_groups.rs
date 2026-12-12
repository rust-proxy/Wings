use clash_lib::{
    Error,
    config::{
        RuntimeConfig,
        proxy::{OutboundGroupProtocol as Group, OutboundProxy},
    },
};
use std::collections::HashMap;

/// Check the dependencies that Clash resolves at startup, without opening
/// listeners or fetching provider data. Provider members are dynamic.
pub fn validate_proxy_groups(config: &RuntimeConfig) -> Result<(), Error> {
    let mut dependents = HashMap::<&str, Vec<&str>>::new();
    let mut pending = HashMap::new();
    let mut ready = Vec::new();
    for (name, proxy) in &config.proxy_groups {
        let OutboundProxy::ProxyGroup(group) = proxy else {
            return Err(Error::InvalidConfig(format!("invalid proxy group {name}")));
        };
        let members = group.proxies().map(Vec::as_slice).unwrap_or_default();
        let providers = match group {
            Group::Relay(g) => &g.use_provider,
            Group::UrlTest(g) => &g.use_provider,
            Group::Fallback(g) => &g.use_provider,
            Group::LoadBalance(g) => &g.use_provider,
            Group::Smart(g) => &g.use_provider,
            Group::Select(g) => &g.use_provider,
        }
        .as_deref()
        .unwrap_or_default();
        if members.is_empty() && providers.is_empty() {
            return Err(Error::InvalidConfig(format!(
                "proxy group {name} has no proxies"
            )));
        }
        for provider in providers {
            if !config.proxy_providers.contains_key(provider) {
                return Err(Error::InvalidConfig(format!(
                    "proxy group {name}: provider {provider} not found"
                )));
            }
        }
        let mut dependencies = 0;
        for member in members {
            if config.proxy_groups.contains_key(member) {
                dependents.entry(member).or_default().push(name);
                dependencies += 1;
            } else if !config.proxies.contains_key(member) {
                return Err(Error::InvalidConfig(format!(
                    "proxy group {name}: proxy {member} not found"
                )));
            }
        }
        if dependencies == 0 {
            ready.push(name.as_str());
        } else {
            pending.insert(name.as_str(), dependencies);
        }
    }

    // Resolve nested groups iteratively so deep profiles cannot exhaust the stack.
    while let Some(name) = ready.pop() {
        for parent in dependents.remove(name).unwrap_or_default() {
            if let Some(count) = pending.get_mut(parent) {
                *count -= 1;
                if *count == 0 {
                    ready.push(parent);
                    pending.remove(parent);
                }
            }
        }
    }
    if !pending.is_empty() {
        return Err(Error::InvalidConfig(
            "circular proxy group references".into(),
        ));
    }
    Ok(())
}
