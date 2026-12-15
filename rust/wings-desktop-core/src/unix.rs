use anyhow::{Context, Result, ensure};
use std::{
    fs,
    io::ErrorKind,
    os::unix::fs::{MetadataExt, PermissionsExt},
    path::{Path, PathBuf},
};
use tokio::net::{UnixListener, UnixStream};
use tokio_util::sync::CancellationToken;

use wings_controller::tun::SOCKET;

const STATE: &str = if cfg!(target_os = "macos") {
    "/Library/Application Support/WingsTun"
} else {
    "/var/lib/wings-tun"
};

pub struct Listener {
    socket: UnixListener,
    owner: u32,
    _lock: fs::File,
}
impl Listener {
    pub fn bind(owner: &str) -> Result<Self> {
        let owner: u32 = owner.parse()?;
        let dir = Path::new(SOCKET).parent().unwrap();
        match fs::create_dir(dir) {
            Ok(()) => fs::set_permissions(dir, fs::Permissions::from_mode(0o755))?,
            Err(e) if e.kind() == ErrorKind::AlreadyExists => (),
            Err(e) => return Err(e.into()),
        }
        let meta = dir.symlink_metadata()?;
        ensure!(
            meta.is_dir() && meta.uid() == 0 && meta.mode() & 0o022 == 0,
            "Unsafe control directory"
        );
        let lock = fs::File::create(dir.join("service.lock"))?;
        lock.try_lock()?;
        match fs::remove_file(SOCKET) {
            Ok(()) => (),
            Err(e) if e.kind() == ErrorKind::NotFound => (),
            Err(e) => return Err(e.into()),
        }
        let socket = UnixListener::bind(SOCKET)?;
        fs::set_permissions(SOCKET, fs::Permissions::from_mode(0o600))?;
        std::os::unix::fs::chown(SOCKET, Some(owner), None)?;
        Ok(Self {
            socket,
            owner,
            _lock: lock,
        })
    }

    pub async fn accept(&mut self) -> Result<Option<UnixStream>> {
        let (s, _) = self.socket.accept().await?;
        Ok((s.peer_cred()?.uid() == self.owner).then_some(s))
    }
}

pub async fn run() -> Result<()> {
    let state = PathBuf::from(STATE);
    let meta = state.symlink_metadata()?;
    ensure!(
        meta.is_dir() && meta.uid() == 0 && meta.mode() & 0o077 == 0,
        "Unsafe service working directory"
    );
    let owner = fs::read_to_string(state.join("owner"))?;
    let stop = CancellationToken::new();
    let shutdown = stop.clone();
    let mut sigterm = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())?;
    tokio::spawn(async move {
        sigterm.recv().await;
        shutdown.cancel();
    });
    crate::service::serve(owner.trim(), state, stop).await
}
