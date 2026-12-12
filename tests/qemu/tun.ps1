# Disposable QGA overlay only. Session 0 cannot interact with Compose windows.
param([Parameter(Mandatory)][string]$Current)
$ErrorActionPreference = 'Stop'
$msi = Start-Process msiexec.exe -ArgumentList "/i ""$Current"" /qn /norestart" -Wait -PassThru -WindowStyle Hidden
if ($msi.ExitCode -notin 0,3010) { throw "Installation failed ($($msi.ExitCode))" }
if (Get-Service WingsTun -ErrorAction SilentlyContinue) { throw 'Expected a clean Windows overlay' }

$owner = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$manage = Join-Path $PSScriptRoot 'manage.ps1'
& $manage install $owner
try {
    # The overlay has no external NIC. Only the SOCKS server is on loopback.
    & (Join-Path $PSScriptRoot 'windows.ps1') -Headless -Peer '127.0.0.1'
} finally {
    & $manage uninstall $owner
}
if (Get-Service WingsTun -ErrorAction SilentlyContinue) { throw 'TUN service is still installed' }
'wings-tun: ok'
