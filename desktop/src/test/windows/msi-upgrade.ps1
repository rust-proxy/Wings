# Run on a clean Windows test machine with two Wings MSI builds of the same version.
param(
    [Parameter(Mandatory)][string]$Previous,
    [Parameter(Mandatory)][string]$Current
)

$ErrorActionPreference = 'Stop'
$installer = New-Object -ComObject WindowsInstaller.Installer

function Read-MsiProperty($path, $name) {
    $database = $installer.OpenDatabase((Resolve-Path -LiteralPath $path).Path, 0)
    $view = $database.OpenView("SELECT Value FROM Property WHERE Property = '$name'")
    [void]$view.Execute()
    $record = $view.Fetch()
    $record.GetType().InvokeMember('StringData', 'GetProperty', $null, $record, @(1))
}

function Install-Msi($path) {
    $fullPath = (Resolve-Path -LiteralPath $path).Path
    $result = Start-Process msiexec.exe -ArgumentList "/i `"$fullPath`" /qn /norestart" -Wait -PassThru -WindowStyle Hidden
    if ($result.ExitCode -notin 0, 3010) { throw "Installation failed for $fullPath ($($result.ExitCode))" }
}

$oldId = Read-MsiProperty $Previous 'ProductCode'
$newId = Read-MsiProperty $Current 'ProductCode'
if ($oldId -eq $newId) { throw 'Distinct builds must have different product codes' }
if ((Read-MsiProperty $Previous 'ProductVersion') -ne (Read-MsiProperty $Current 'ProductVersion')) {
    throw 'This regression requires two packages with the same version'
}
Install-Msi $Previous
$uninstall = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall'
if (!(Test-Path -LiteralPath "$uninstall\$oldId")) { throw 'Previous build was not installed' }
Install-Msi $Current
if ((Test-Path -LiteralPath "$uninstall\$oldId") -or !(Test-Path -LiteralPath "$uninstall\$newId")) {
    throw 'The new build did not replace the previous installation'
}

$launcher = Join-Path $env:ProgramFiles 'Wings\Wings.exe'
if (!(Test-Path -LiteralPath $launcher -PathType Leaf)) { throw "Missing $launcher" }
$shell = New-Object -ComObject WScript.Shell
$links = @(
    (Join-Path ([Environment]::GetFolderPath('CommonPrograms')) 'Wings\Wings.lnk')
    (Join-Path ([Environment]::GetFolderPath('CommonDesktopDirectory')) 'Wings.lnk')
)
foreach ($link in $links) {
    if (!(Test-Path -LiteralPath $link) -or $shell.CreateShortcut($link).TargetPath -ne $launcher) {
        throw "Shortcut does not launch Wings: $link"
    }
}
Write-Output "Replaced $oldId with $newId. Both shortcuts target $launcher."
Write-Output "wings-upgrade: ok"
