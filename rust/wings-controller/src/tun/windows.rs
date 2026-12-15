use anyhow::{Result, ensure};
use std::{
    fs::{File, OpenOptions},
    os::windows::{
        fs::OpenOptionsExt,
        io::{AsRawHandle, IntoRawHandle},
    },
    time::Duration,
};
use tokio::{net::windows::named_pipe::NamedPipeClient, task::spawn_blocking};
use windows_service::{
    service::{Service, ServiceAccess, ServiceState},
    service_manager::{ServiceManager, ServiceManagerAccess},
};
use windows_sys::Win32::{
    Storage::FileSystem::{
        FILE_FLAG_OVERLAPPED, FILE_READ_DATA, FILE_WRITE_DATA, SECURITY_IDENTIFICATION,
        SECURITY_SQOS_PRESENT,
    },
    System::Pipes::GetNamedPipeServerProcessId,
};

pub const NAME: &str = "WingsTun";
pub const PIPE: &str = r"\\.\pipe\rs.wings.tun.v1";

fn open(access: ServiceAccess) -> Result<Option<Service>> {
    let scm = ServiceManager::local_computer(None::<&str>, ServiceManagerAccess::CONNECT)?;
    match scm.open_service(NAME, access) {
        Ok(s) => Ok(Some(s)),
        Err(windows_service::Error::Winapi(e)) if e.raw_os_error() == Some(1060) => Ok(None),
        Err(e) => Err(e.into()),
    }
}

pub(super) async fn installed() -> Result<bool> {
    spawn_blocking(|| Ok(open(ServiceAccess::QUERY_STATUS)?.is_some())).await?
}

fn prepare_service(start: bool) -> Result<bool> {
    let mut access = ServiceAccess::QUERY_STATUS;
    if start {
        access |= ServiceAccess::START;
    }
    let Some(service) = open(access)? else {
        return Ok(false);
    };
    if service.query_status()?.current_state == ServiceState::Stopped {
        if !start {
            return Ok(false);
        }
        match service.start::<&str>(&[]) {
            Ok(()) => (),
            Err(windows_service::Error::Winapi(e)) if e.raw_os_error() == Some(1056) => (),
            Err(e) => return Err(e.into()),
        }
    }
    Ok(true)
}

fn try_pipe() -> Result<Option<File>> {
    let file = match OpenOptions::new()
        .access_mode(FILE_READ_DATA | FILE_WRITE_DATA)
        .custom_flags(FILE_FLAG_OVERLAPPED | SECURITY_SQOS_PRESENT | SECURITY_IDENTIFICATION)
        .open(PIPE)
    {
        Ok(file) => file,
        Err(e) if matches!(e.raw_os_error(), Some(2 | 231)) => return Ok(None),
        Err(e) => return Err(e.into()),
    };
    let mut pid = 0;
    // Authenticate the server before disclosing a profile to this handle.
    ensure!(
        unsafe { GetNamedPipeServerProcessId(file.as_raw_handle(), &mut pid) } != 0,
        "Cannot identify service"
    );
    let service = open(ServiceAccess::QUERY_STATUS)?
        .ok_or_else(|| anyhow::anyhow!("TUN service unavailable"))?;
    ensure!(
        pid != 0 && Some(pid) == service.query_status()?.process_id,
        "Unexpected TUN service identity"
    );
    Ok(Some(file))
}

pub(super) async fn connect(start: bool) -> Result<Option<NamedPipeClient>> {
    if !spawn_blocking(move || prepare_service(start)).await?? {
        return Ok(None);
    }
    for _ in 0..100 {
        if let Some(file) = spawn_blocking(try_pipe).await?? {
            // The file was opened for overlapped I/O. Transfer its handle to Tokio.
            return Ok(Some(unsafe {
                NamedPipeClient::from_raw_handle(file.into_raw_handle())?
            }));
        }
        tokio::time::sleep(Duration::from_millis(75)).await;
    }
    anyhow::bail!("Timed out connecting to WingsTun")
}
