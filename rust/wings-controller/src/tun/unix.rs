use anyhow::{Context, Result, ensure};
use std::{io::ErrorKind, path::Path};
use tokio::net::UnixStream;

pub const SOCKET: &str = "/var/run/wings-tun/control.sock";

pub(super) async fn installed() -> Result<bool> {
    tokio::task::spawn_blocking(|| {
        Ok(Path::new(if cfg!(target_os = "macos") {
            "/Library/LaunchDaemons/rs.wings.tun.plist"
        } else {
            "/etc/systemd/system/wings-tun.service"
        })
        .try_exists()?)
    })
    .await?
}

pub(super) async fn connect(_: bool) -> Result<Option<UnixStream>> {
    match UnixStream::connect(SOCKET).await {
        Ok(socket) => {
            ensure!(
                socket.peer_cred()?.uid() == 0,
                "Unexpected TUN service identity"
            );
            Ok(Some(socket))
        }
        Err(e)
            if matches!(e.kind(), ErrorKind::NotFound | ErrorKind::ConnectionRefused)
                && !installed().await? =>
        {
            Ok(None)
        }
        Err(e) => Err(e).context("Cannot connect to the installed TUN service"),
    }
}
