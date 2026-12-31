$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$repo = 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN'
$log = Join-Path $repo 'connect_flow.txt'

function DumpXml([string]$name) {
    & $adb shell uiautomator dump /sdcard/ui_dump.xml | Out-Null
    $path = Join-Path $repo $name
    & $adb pull /sdcard/ui_dump.xml $path | Out-Null
    return [System.IO.File]::ReadAllText($path)
}

function TapText([string]$xml, [string]$text) {
    $pattern = 'text="' + [regex]::Escape($text) + '"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
    $m = [regex]::Match($xml, $pattern)
    if (-not $m.Success) { return $false }
    $x1 = [int]$m.Groups[1].Value
    $y1 = [int]$m.Groups[2].Value
    $x2 = [int]$m.Groups[3].Value
    $y2 = [int]$m.Groups[4].Value
    $x = [int](($x1 + $x2) / 2)
    $y = [int](($y1 + $y2) / 2)
    & $adb shell input tap $x $y | Out-Null
    return $true
}

& $adb logcat -c | Out-Null
$xml = DumpXml 'ui_dump.xml'
$r1 = TapText $xml 'CONNECT'
"tapped CONNECT: $r1" | Out-File $log -Encoding utf8

# Poll until the system VPN consent dialog renders, then tap OK. The dialog can
# take a few seconds to appear after CONNECT, so a fixed sleep is unreliable.
function WaitAndTapText([string]$text, [int]$consentTimeoutSeconds = 25, [int]$pollIntervalSeconds = 3) {
    $deadline = [DateTime]::Now.AddSeconds($consentTimeoutSeconds)
    while ([DateTime]::Now -lt $deadline) {
        $xml = DumpXml ('ui_poll_' + $text.Replace(' ', '_') + '.xml')
        $pattern = 'text="' + [regex]::Escape($text) + '"[^>]*bounds="\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]"'
        $m = [regex]::Match($xml, $pattern)
        if ($m.Success) {
            $x1 = [int]$m.Groups[1].Value
            $y1 = [int]$m.Groups[2].Value
            $x2 = [int]$m.Groups[3].Value
            $y2 = [int]$m.Groups[4].Value
            $x = [int](($x1 + $x2) / 2)
            $y = [int](($y1 + $y2) / 2)
            & $adb shell input tap $x $y | Out-Null
            return $true
        }
        Start-Sleep -Seconds $pollIntervalSeconds
    }
    return $false
}
$r2 = WaitAndTapText 'OK' -consentTimeoutSeconds 25 -pollIntervalSeconds 3
"tapped consent OK: $r2" | Out-File $log -Append -Encoding utf8

Start-Sleep -Seconds 20
$xml3 = DumpXml 'ui_dump3.xml'
$texts = [regex]::Matches($xml3, 'text="([^"]*)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -ne '' } | Select-Object -Unique
'--- UI after connect ---' | Out-File $log -Append -Encoding utf8
$texts | Out-File $log -Append -Encoding utf8

'--- logcat FreeVPNService ---' | Out-File $log -Append -Encoding utf8
& $adb logcat -d -s FreeVPNService | Out-File $log -Append -Encoding utf8

'--- ip route v4 ---' | Out-File $log -Append -Encoding utf8
& $adb shell ip route | Out-File $log -Append -Encoding utf8

'--- ip -6 route ---' | Out-File $log -Append -Encoding utf8
& $adb shell ip -6 route | Out-File $log -Append -Encoding utf8