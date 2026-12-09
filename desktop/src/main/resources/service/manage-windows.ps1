param([ValidateSet('install','uninstall')]$Action, [string]$Owner)
$ErrorActionPreference = 'Stop'
$sid = [Security.Principal.SecurityIdentifier]::new($Owner)
$programs = [Environment]::GetFolderPath('ProgramFiles')
$source = Join-Path $programs 'Wings\app\resources'
$dest = Join-Path $programs 'WingsTunHost'
$exe = Join-Path $dest 'wings-desktop-core.exe'
$sc = Join-Path ([Environment]::SystemDirectory) 'sc.exe'

function Check-PlainPath($path) {
    while ($path -and (Test-Path -LiteralPath $path)) {
        if ((Get-Item -LiteralPath $path -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "Redirected installation path: $path"
        }
        $path = Split-Path -Parent $path
    }
}
Check-PlainPath $dest
if ($Action -eq 'install') {
    Check-PlainPath $source
    if (!(Test-Path -LiteralPath (Join-Path $source 'wings-desktop-core.exe') -PathType Leaf)) {
        throw 'Install the Wings MSI under Program Files before installing the service.'
    }
}
$svc = Get-Service -Name WingsTun -ErrorAction SilentlyContinue
if ($svc) {
    $config = Get-CimInstance Win32_Service -Filter "Name='WingsTun'"
    if ($config.PathName -ne ('"' + $exe + '" --service') -or $config.StartName -ne 'LocalSystem') {
        throw 'The WingsTun service name belongs to another installation.'
    }
    Stop-Service -InputObject $svc
    $svc.WaitForStatus('Stopped', [TimeSpan]::FromSeconds(45))
    $svc.Dispose()
}
if ($Action -eq 'uninstall') {
    if ($svc) {
        & $sc delete WingsTun
        if ($LASTEXITCODE) { throw 'Cannot delete WingsTun' }
    }
    if (Test-Path -LiteralPath $dest) {
        if ((Resolve-Path -LiteralPath $dest).Path -ne (Join-Path $programs 'WingsTunHost')) { throw 'Unexpected service directory' }
        Remove-Item -LiteralPath $dest -Recurse -Force
    }
    return
}
[IO.Directory]::CreateDirectory($dest) | Out-Null
$acl = [Security.AccessControl.DirectorySecurity]::new()
$acl.SetAccessRuleProtection($true,$false)
$acl.SetOwner([Security.Principal.SecurityIdentifier]::new('S-1-5-32-544'))
foreach ($principal in 'S-1-5-18','S-1-5-32-544') {
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        [Security.Principal.SecurityIdentifier]::new($principal),'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
}
Set-Acl -LiteralPath $dest -AclObject $acl
foreach ($item in 'vcruntime140.dll','vcruntime140_1.dll','wings-desktop-core.exe') {
    $file = Join-Path $source $item
    if (Test-Path -LiteralPath $file) {
        Check-PlainPath $file
        $target = Join-Path $dest $item
        $staged = "$target.new"
        Copy-Item -LiteralPath $file -Destination $staged -Force
        if ([IO.File]::Exists($target)) {
            [IO.File]::Replace($staged, $target, [NullString]::Value)
        } else {
            [IO.File]::Move($staged, $target)
        }
    }
}
$state = Join-Path $dest 'state'
[IO.Directory]::CreateDirectory($state) | Out-Null
[IO.File]::WriteAllText((Join-Path $state 'owner'), $sid.Value)
if (!$svc) { New-Service -Name WingsTun -BinaryPathName ('"' + $exe + '" --service') -StartupType Manual | Out-Null }
& $sc sdset WingsTun ("D:P(A;;GA;;;SY)(A;;GA;;;BA)(A;;LCRP;;;" + $sid.Value + ")")
if ($LASTEXITCODE) { throw 'Cannot restrict service access' }
