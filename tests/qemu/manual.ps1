# Validate the packaged core without binding host ports or opening a desktop.
param([Parameter(Mandatory)][string]$Current)
$ErrorActionPreference = 'Stop'
$msi = Start-Process msiexec.exe -ArgumentList "/i ""$Current"" /qn /norestart" -Wait -PassThru -WindowStyle Hidden
if ($msi.ExitCode -notin 0,3010) { throw "Installation failed ($($msi.ExitCode))" }
$resources = Join-Path $env:ProgramFiles 'Wings\app\resources'
$core = Join-Path $resources 'wings-desktop-core.exe'
if (!(Test-Path (Join-Path $resources 'wings_controller.dll'))) { throw 'Missing controller library' }
$profile = Join-Path $PSScriptRoot 'local profile.yaml'
'mixed-port: 7890','bind-address: 127.0.0.1','rules: ["MATCH,DIRECT"]' | Set-Content -LiteralPath $profile -Encoding Ascii
& $core --check-profile $profile manual
if ($LASTEXITCODE) { throw 'Packaged core rejected loopback profile' }
'error: expired' | Set-Content -LiteralPath $profile -Encoding Ascii
$ErrorActionPreference = 'Continue'
& $core --check-profile $profile manual remote 2>$null
$ErrorActionPreference = 'Stop'
if (!$LASTEXITCODE) { throw 'Packaged core accepted invalid subscription' }
'wings-manual: ok'
