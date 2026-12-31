# Task 7D end-to-end verification driver.
# Connects to a real autologin VPNGate server (public-vpn-182, Japan),
# verifies the tunnel and traffic, then disconnects and verifies teardown.
$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$repo = 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN'
$log = Join-Path $repo 'task7d_flow.txt'
$targetIp = '219.100.37.177'   # public-vpn-182 (Japan), autologin profile

Set-Content -Path $log -Value '' -Encoding utf8
function Log([string]$s) { Add-Content -Path $log -Value $s -Encoding utf8; Write-Host $s }
function Sh([string]$cmd) { return @(& $adb -s emulator-5554 shell $cmd) }

function DumpXml([string]$name) {
    & $adb -s emulator-5554 shell uiautomator dump /sdcard/ui_dump.xml | Out-Null
    $path = Join-Path $repo $name
    & $adb -s emulator-5554 pull /sdcard/ui_dump.xml $path | Out-Null
    return [System.IO.File]::ReadAllText($path)
}

function FindNode([string]$xml, [string]$regex) {
    $m = [regex]::Match($xml, $regex)
    if (-not $m.Success) { return $null }
    $x1 = [int]$m.Groups[1].Value; $y1 = [int]$m.Groups[2].Value
    $x2 = [int]$m.Groups[3].Value; $y2 = [int]$m.Groups[4].Value
    return @{ x = [int](($x1 + $x2) / 2); y = [int](($y1 + $y2) / 2) }
}

function TapPoint($p) { & $adb -s emulator-5554 shell input tap $p.x $p.y | Out-Null }

function TapExact([string]$xml, [string]$text) {
    $p = FindNode $xml ('text="' + [regex]::Escape($text) + '"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
    if ($null -eq $p) { return $false }
    TapPoint $p
    return $true
}

function TapContains([string]$xml, [string]$substr) {
    $p = FindNode $xml ('text="[^"]*' + [regex]::Escape($substr) + '[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
    if ($null -eq $p) { return $false }
    TapPoint $p
    return $true
}

function WaitExact([string]$text, [int]$timeoutSec, [int]$pollSec, [string]$dumpName) {
    $deadline = (Get-Date).AddSeconds($timeoutSec)
    while ((Get-Date) -lt $deadline) {
        $xml = DumpXml $dumpName
        if (TapExact $xml $text) { return $true }
        Start-Sleep -Seconds $pollSec
    }
    return $false
}

function UiTexts([string]$xml) {
    return ([regex]::Matches($xml, 'text="([^"]*)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -ne '' } | Select-Object -Unique) -join ' | '
}

function PublicIp {
    $out = Sh "printf 'GET /ip HTTP/1.0\r\nHost: ifconfig.me\r\nConnection: close\r\n\r\n' | nc -w 8 ifconfig.me 80"
    $line = ($out | Where-Object { $_ -match '^\d+\.\d+\.\d+\.\d+$' } | Select-Object -Last 1)
    return $line
}

Log '=== Task 7D end-to-end flow ==='
Log '--- baseline ---'
(Sh 'ip route get 8.8.8.8') | ForEach-Object { Log $_ }
(Sh 'ping -c 2 -W 2 8.8.8.8') | ForEach-Object { Log $_ }
$ipBefore = PublicIp
Log "public IP before: $ipBefore"
& $adb -s emulator-5554 logcat -c | Out-Null
& $adb -s emulator-5554 shell am force-stop com.freevpn | Out-Null
& $adb -s emulator-5554 shell am start -n com.freevpn/.MainActivity | Out-Null
Start-Sleep -Seconds 8

$xml = DumpXml 'ui_step1.xml'
Log ('home texts: ' + (UiTexts $xml))

# Dismiss a notification-permission dialog if one is showing.
if (TapExact $xml 'Allow') { Log 'dismissed notification permission dialog'; Start-Sleep -Seconds 2 }

# Open server selection.
if (-not (TapExact $xml 'SERVER')) { Log 'FAIL: SERVER card not found'; exit 1 }
Start-Sleep -Seconds 2

# Wait until the published list renders (metric text carries the protocol).
$loaded = $false
$deadline = (Get-Date).AddSeconds(45)
while ((Get-Date) -lt $deadline) {
    $xml = DumpXml 'ui_step2.xml'
    if ($xml -match 'text="[^"]*OpenVPN') { $loaded = $true; break }
    Start-Sleep -Seconds 3
}
Log "server list loaded: $loaded"
if (-not $loaded) {
    Log 'FAIL: server list did not load'
    (Sh 'logcat -d -s FreeVPNService') | ForEach-Object { Log $_ }
    exit 1
}

# Filter to Japan via the country spinner so the target row is reachable.
$p = FindNode $xml 'resource-id="[^"]*countrySpinner"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
if ($null -ne $p) {
    TapPoint $p
    $jp = WaitExact 'Japan' 15 2 'ui_step3.xml'
    Log "country filter Japan applied: $jp"
} else {
    Log 'WARN: country spinner not found; searching unfiltered list'
}
Start-Sleep -Seconds 3

# Scroll until the target server row is rendered.
$found = $false
$xml = $null
for ($i = 0; $i -lt 15; $i++) {
    $xml = DumpXml ('ui_scroll_' + $i + '.xml')
    if ($xml -match [regex]::Escape($targetIp)) { $found = $true; break }
    & $adb -s emulator-5554 shell input swipe 540 1500 540 500 400 | Out-Null
    Start-Sleep -Seconds 2
}
Log "target row visible: $found"
if (-not $found) { Log 'FAIL: target server row never appeared'; exit 1 }
if (-not (TapContains $xml $targetIp)) { Log 'FAIL: tap on target row failed'; exit 1 }
Start-Sleep -Seconds 2

$xml = DumpXml 'ui_step4.xml'
Log ('home after selection: ' + (UiTexts $xml))
if ($xml -notmatch [regex]::Escape('public-vpn-182')) { Log 'WARN: selection label not visible' }

# Connect.
if (-not (TapExact $xml 'CONNECT')) { Log 'FAIL: CONNECT button not found'; exit 1 }

# The system consent dialog only appears when VPN permission is not yet granted;
# when it is already granted the app connects directly, so a missing dialog is
# expected rather than a failure. Tap OK if it shows, then let status settle.
$consentShown = $false
$deadline = (Get-Date).AddSeconds(10)
while ((Get-Date) -lt $deadline) {
    $xml = DumpXml 'ui_step6.xml'
    if (TapExact $xml 'OK') { $consentShown = $true; Log 'consent OK tapped'; break }
    if ($xml -match 'text="Connecting"' -or $xml -match 'text="Connected"' -or $xml -match 'text="Connection error"') { break }
    Start-Sleep -Seconds 2
}
Log "consent dialog shown: $consentShown"

# Poll the published status until it settles.
$status = $null
$deadline = (Get-Date).AddSeconds(120)
while ((Get-Date) -lt $deadline) {
    $xml = DumpXml 'ui_status.xml'
    if ($xml -match 'text="Connected"') { $status = 'Connected'; break }
    if ($xml -match 'text="Connection error"') { $status = 'Error'; break }
    Start-Sleep -Seconds 3
}
Log "status after connect attempt: $status"

Log '--- logcat FreeVPNService ---'
(Sh 'logcat -d -s FreeVPNService') | ForEach-Object { Log $_ }

Log '--- route after connect ---'
(Sh 'ip route') | ForEach-Object { Log $_ }
(Sh 'ip route get 8.8.8.8') | ForEach-Object { Log $_ }

$ipAfter = PublicIp
Log "public IP after: $ipAfter (changed vs baseline: $($ipAfter -ne $ipBefore))"

Log '--- ping through tunnel ---'
(Sh 'ping -c 3 -W 3 8.8.8.8') | ForEach-Object { Log $_ }

Log '--- DNS resolution + HTTP through tunnel ---'
(Sh 'ping -c 1 -W 3 ifconfig.me') | ForEach-Object { Log $_ }

# Disconnect (the same button toggles while connected).
$xml = DumpXml 'ui_disc1.xml'
if (-not (TapExact $xml 'CONNECT')) { Log 'WARN: CONNECT/disconnect button not found'; exit 0 }
$deadline = (Get-Date).AddSeconds(120)
while ((Get-Date) -lt $deadline) {
    $xml = DumpXml 'ui_disc2.xml'
    if ($xml -match 'text="Disconnected"') { break }
    if ($xml -match 'text="Connection error"') { break }
    Start-Sleep -Seconds 3
}

Log '--- route after disconnect ---'
(Sh 'ip route') | ForEach-Object { Log $_ }
(Sh 'ip route get 8.8.8.8') | ForEach-Object { Log $_ }
$ipRestored = PublicIp
Log "public IP after disconnect: $ipRestored (restored: $($ipRestored -eq $ipBefore))"

Log '--- logcat tail (teardown) ---'
(Sh 'logcat -d -s FreeVPNService') | Select-Object -Last 40 | ForEach-Object { Log $_ }

Log '=== flow complete ==='