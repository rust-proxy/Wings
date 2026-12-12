# In a disposable Windows VM, install the MSI and TUN service for the
# current standard user. Run this script with all other Wings windows closed.
param(
    [string]$Wings = "$env:ProgramFiles\Wings\Wings.exe",
    [string]$Peer = '',
    [switch]$Headless,
    [switch]$ExternalPeer
)
$ErrorActionPreference = 'Stop'
$core = Join-Path (Split-Path -Parent $Wings) 'app\resources\wings-desktop-core.exe'

function Request($message) {
    $response = $message | ConvertTo-Json -Compress | & $core --request
    if ($LASTEXITCODE) { throw "Control client failed ($LASTEXITCODE)" }
    $response = $response | ConvertFrom-Json
    if ($response.error) { throw $response.error }
    $response.ok
}
function NetworkState {
    @(
        Get-NetRoute -PolicyStore ActiveStore | Sort-Object InterfaceIndex,DestinationPrefix,NextHop | ForEach-Object {
            "$($_.InterfaceIndex) $($_.DestinationPrefix) $($_.NextHop) $($_.RouteMetric)"
        }
        Get-DnsClientServerAddress | Sort-Object InterfaceIndex,AddressFamily | ForEach-Object {
            "$($_.InterfaceIndex) $($_.AddressFamily) $($_.ServerAddresses)"
        }
    ) -join [Environment]::NewLine
}
function EchoByte($stream, [byte]$byte) {
    $stream.WriteByte($byte)
    $received = $stream.ReadByte()
    if ($received -ne $byte) { throw "TUN echo for $hostIp via $Peer expected $byte, received $received" }
}

$current = Request @{op='status'}
if (!$current.installed -or $current.id) { throw 'Expected an installed, idle Wings TUN service' }
$baseline = NetworkState
# Use the address of the physical test adapter for the isolated SOCKS peer.
# Off-link test traffic reaches the echo server only through Wintun and SOCKS.
if (!$Peer) {
    $nic = Get-NetAdapter | Where-Object Status -eq 'Up' | Sort-Object ifIndex | Select-Object -First 1
    if (!$nic) { throw 'A connected test adapter is required for the SOCKS outbound' }
    $Peer = (Get-NetIPAddress -InterfaceIndex $nic.ifIndex -AddressFamily IPv4 | Where-Object AddressState -eq 'Preferred' | Select-Object -First 1).IPAddress
    if (!$Peer) { throw 'The test adapter needs an IPv4 address' }
}
$origin = if (!$ExternalPeer) { Start-Job -ArgumentList $Peer {
    param($address)
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Parse($address),37464)
    $listener.Start()
    Write-Output "ready"
    try {
        foreach ($family in 1,4) {
            $socket = $listener.AcceptTcpClient()
            try {
                Write-Output "accepted SOCKS connection from $($socket.Client.RemoteEndPoint)"
                $s = $socket.GetStream()
                if ($s.ReadByte() -ne 5) { throw 'Expected SOCKS5' }
                $count = $s.ReadByte()
                for ($i=0; $i -lt $count; $i++) { $null=$s.ReadByte() }
                $s.Write([byte[]](5,0),0,2)
                if ($s.ReadByte() -ne 5 -or $s.ReadByte() -ne 1) { throw 'Expected CONNECT' }
                $null=$s.ReadByte()
                $actual = $s.ReadByte()
                Write-Output "SOCKS address type $actual"
                if ($actual -ne $family) { throw "Expected SOCKS address type $family, received $actual" }
                $length = if ($family -eq 1) { 4 } else { 16 }
                for ($i=0; $i -lt $length+2; $i++) { $null=$s.ReadByte() }
                $s.Write([byte[]](5,0,0,1,127,0,0,1,0,80),0,10)
                while (($b=$s.ReadByte()) -ge 0) { $s.WriteByte($b) }
            } finally { $socket.Close() }
        }
    } finally { $listener.Stop() }
} }
$profile = @"
dns: {enable: true, nameserver: [127.0.0.1], enhanced-mode: fake-ip, fake-ip-range: 198.19.0.1/24}
proxies: [{name: Echo, type: socks5, server: $Peer, port: 37464}]
proxy-groups: [{name: Pick, type: select, proxies: [Echo, REJECT]}]
rules: ["IP-CIDR,203.0.113.27/32,Pick,no-resolve", "IP-CIDR6,2001:db8:71::27/128,Pick,no-resolve", "MATCH,REJECT"]
"@
try {
    if ($origin) {
        $deadline = [datetime]::UtcNow.AddSeconds(30)
        while ('ready' -notin @(Receive-Job $origin -Keep)) {
            if ($origin.State -eq 'Failed' -or [datetime]::UtcNow -gt $deadline) { throw 'SOCKS peer did not start' }
            Start-Sleep -Milliseconds 100
        }
    }
    $session = Request @{op='start';name='test.yaml';profile=$profile}
    $routes = @(Get-NetRoute -InterfaceAlias 'WingsTun' | ForEach-Object DestinationPrefix)
    foreach ($prefix in '0.0.0.0/1','128.0.0.0/1','::/1','8000::/1') {
        if ($prefix -notin $routes) { throw "Missing Wintun route $prefix" }
    }
    $dns = @(Get-DnsClientServerAddress -InterfaceAlias WingsTun | ForEach-Object ServerAddresses)
    foreach ($server in '198.18.0.2','fdfe:5747::2') {
        if ($server -notin $dns) { throw "Missing Wintun DNS server $server, found $dns" }
    }
    # The offline guest must get both replies from Clash, without an upstream resolver.
    foreach ($probe in @(
        @{Name='udp.wings.test.'; Server='198.18.0.2'},
        @{Name='tcp.wings.test.'; Server='fdfe:5747::2'; TcpOnly=$true}
    )) {
        $answer = Resolve-DnsName @probe -Type A -DnsOnly -NoHostsFile -QuickTimeout
        if (!($answer.IPAddress -like '198.19.0.*')) { throw "No Clash DNS reply from $($probe.Server)" }
    }
    foreach ($hostIp in '203.0.113.27','2001:db8:71::27') {
        $address = [Net.IPAddress]::Parse($hostIp)
        $tcp = [Net.Sockets.TcpClient]::new($address.AddressFamily)
        try {
            $tcp.ReceiveTimeout = 8000
            if (!$tcp.ConnectAsync($address,37465).Wait(10000)) { throw "Connect timeout for $address" }
            $stream = $tcp.GetStream()
            EchoByte $stream 65
            $snapshot = Request @{op='connections';id=$session.id}
            $matched = @($snapshot.connections | Where-Object {
                $_.metadata.destinationPort -eq 37465 -and
                [Net.IPAddress]::Parse($_.metadata.destinationIP).Equals($address)
            })
            if (!$matched.Count) { throw "Missing live TUN connection for $hostIp" }
            if ($Headless) {
                $status = Request @{op='status'}
                if ($status.id -ne $session.id -or $status.pid -ne $session.pid) { throw 'TUN session changed' }
                EchoByte $stream 68
                continue
            }
            $app = Start-Process -FilePath $Wings -PassThru
            try {
                $deadline = [datetime]::UtcNow.AddSeconds(120)
                $window = $null
                do {
                    $app.Refresh()
                    $window = Get-Process -Name Wings -ErrorAction SilentlyContinue | Where-Object {
                        $_.SessionId -eq $app.SessionId -and $_.StartTime -ge $app.StartTime -and $_.MainWindowTitle -eq 'Wings'
                    } | Select-Object -First 1
                    if ($app.HasExited) { throw 'UI exited before opening its window' }
                    EchoByte $stream 66
                    Start-Sleep -Milliseconds 200
                } until ($window -or [datetime]::UtcNow -gt $deadline)
                if (!$window -or !$window.CloseMainWindow()) {
                    $diagnostic = Get-Process -Name Wings | Select-Object Id,MainWindowHandle,MainWindowTitle,Responding | Out-String
                    throw "Cannot close Compose window for $hostIp (launcher $($app.Id)). $diagnostic"
                }
                $deadline = [datetime]::UtcNow.AddSeconds(30)
                while (!$app.WaitForExit(100) -and [datetime]::UtcNow -lt $deadline) { EchoByte $stream 67 }
                if (!$app.HasExited -or !$window.WaitForExit(5000)) { throw 'UI JVM did not exit' }
                EchoByte $stream 68
                if ((Request @{op='status'}).pid -ne $session.pid) { throw 'TUN worker changed across UI launch and close' }
            } finally { if (!$app.HasExited) { $app.Kill() } }
        } finally { $tcp.Close() }
    }
    Request @{op='select';id=$session.id;group='Pick';name='REJECT'}
    if ((Request @{op='proxies';id=$session.id}).proxies.Pick.now -ne 'REJECT') { throw 'Proxy selection failed' }
    if ($origin) { Receive-Job -Job $origin -Wait | Out-Null }
} catch {
    if (!$origin) { throw }
    $diagnostic = Receive-Job $origin -Keep -ErrorAction SilentlyContinue | Out-String
    throw "$($_.Exception.Message) (SOCKS peer $diagnostic)"
} finally {
    if ($origin) { Remove-Job -Job $origin -Force }
    if ($session.id) { Request @{op='stop';id=$session.id} }
}
$after = NetworkState
if ($after -ne $baseline) {
    $diff = Compare-Object ($baseline -split '\r?\n') ($after -split '\r?\n') | Out-String
    throw "Route or interface DNS state did not return to baseline. $diff"
}
$mode = if ($Headless) { 'headless IPC' } else { 'two UI exits' }
"Passed UDP and TCP DNS, IPv4 and IPv6 TUN echo across $mode, worker PID $($session.pid), connection details, node selection and network restoration."
