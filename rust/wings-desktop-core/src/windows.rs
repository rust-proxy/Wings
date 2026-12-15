use anyhow::{Context, Result, ensure};
use std::{
    ffi::{CString, OsString},
    fs, io, ptr,
    time::Duration,
};
use tokio::net::windows::named_pipe::{NamedPipeServer, ServerOptions};
use tokio_util::sync::CancellationToken;
use windows_service::{
    define_windows_service,
    service::{
        ServiceControl, ServiceControlAccept, ServiceExitCode, ServiceState, ServiceStatus,
        ServiceType,
    },
    service_control_handler::{self, ServiceControlHandlerResult},
};
use windows_sys::Win32::{
    Foundation::LocalFree,
    Security::{
        Authorization::ConvertStringSecurityDescriptorToSecurityDescriptorA, SECURITY_ATTRIBUTES,
    },
};
use wings_controller::tun::{NAME, PIPE};

pub struct Listener {
    pipe: NamedPipeServer,
    sddl: CString,
}
impl Listener {
    fn create(sddl: &CString, first: bool) -> Result<NamedPipeServer> {
        let mut desc = ptr::null_mut();
        // The descriptor must stay alive through CreateNamedPipe.
        unsafe {
            if ConvertStringSecurityDescriptorToSecurityDescriptorA(
                sddl.as_ptr().cast(),
                1,
                &mut desc,
                ptr::null_mut(),
            ) == 0
            {
                return Err(io::Error::last_os_error().into());
            }
            let mut sa = SECURITY_ATTRIBUTES {
                nLength: size_of::<SECURITY_ATTRIBUTES>() as _,
                lpSecurityDescriptor: desc,
                bInheritHandle: 0,
            };
            let pipe = ServerOptions::new()
                .first_pipe_instance(first)
                .reject_remote_clients(true)
                .create_with_security_attributes_raw(
                    PIPE,
                    (&mut sa as *mut SECURITY_ATTRIBUTES).cast(),
                );
            LocalFree(desc);
            Ok(pipe?)
        }
    }
    pub fn bind(owner: &str) -> Result<Self> {
        ensure!(
            owner.starts_with("S-1-")
                && owner[4..].bytes().all(|b| b.is_ascii_digit() || b == b'-'),
            "Invalid install owner SID"
        );
        // DATA rights only. GENERIC_WRITE also grants FILE_CREATE_PIPE_INSTANCE.
        let sddl = CString::new(format!("D:P(A;;GA;;;SY)(A;;0x12019b;;;{owner})"))?;
        Ok(Self {
            pipe: Self::create(&sddl, true)?,
            sddl,
        })
    }
    pub async fn accept(&mut self) -> Result<Option<NamedPipeServer>> {
        let connected = match self.pipe.connect().await {
            Ok(()) => true,
            Err(e) if matches!(e.raw_os_error(), Some(109 | 232 | 233)) => false,
            Err(e) => return Err(e.into()),
        };
        // Keep one owned instance alive even when a client exits during connect.
        let next = Self::create(&self.sddl, false)?;
        let previous = std::mem::replace(&mut self.pipe, next);
        Ok(connected.then_some(previous))
    }
}

define_windows_service!(ffi_main, service_main);
pub fn run() -> Result<()> {
    Ok(windows_service::service_dispatcher::start(NAME, ffi_main)?)
}
fn service_main(_: Vec<OsString>) {
    let stop = CancellationToken::new();
    let shutdown = stop.clone();
    let Ok(handle) = service_control_handler::register(NAME, move |control| match control {
        ServiceControl::Stop | ServiceControl::Shutdown => {
            shutdown.cancel();
            ServiceControlHandlerResult::NoError
        }
        ServiceControl::Interrogate => ServiceControlHandlerResult::NoError,
        _ => ServiceControlHandlerResult::NotImplemented,
    }) else {
        return;
    };
    let status = |state, code| ServiceStatus {
        service_type: ServiceType::OWN_PROCESS,
        current_state: state,
        controls_accepted: if state == ServiceState::Running {
            ServiceControlAccept::STOP | ServiceControlAccept::SHUTDOWN
        } else {
            ServiceControlAccept::empty()
        },
        exit_code: ServiceExitCode::Win32(code),
        checkpoint: 0,
        wait_hint: Duration::ZERO,
        process_id: None,
    };
    let result = (|| -> Result<()> {
        let exe = std::env::current_exe()?;
        let state = exe
            .parent()
            .context("Missing service directory")?
            .join("state");
        let owner = fs::read_to_string(state.join("owner"))?;
        handle.set_service_status(status(ServiceState::Running, 0))?;
        tokio::runtime::Runtime::new()?.block_on(crate::service::serve(owner.trim(), state, stop))
    })();
    let _ = handle.set_service_status(status(
        ServiceState::Stopped,
        if result.is_ok() { 0 } else { 1 },
    ));
}
