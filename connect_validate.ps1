$adb = "C:\Program Files\Unity\Hub\Editor\6000.3.2f1\Editor\Data\PlaybackEngines\AndroidPlayer\SDK\platform-tools\adb.exe"
function RouteSnap {
  "### ip rule"; & $adb shell "ip rule"
  "### ip route"; & $adb shell "ip route"
}
RouteSnap | Out-File routes_before.txt
& $adb logcat -c | Out-Null
& $adb shell input tap 540 1403
for ($i=1; $i -le 10; $i++) {
  Start-Sleep -Seconds 2
  ("=== POLL $i ===") | Out-File routes_poll.txt -Append
  RouteSnap | Out-File routes_poll.txt -Append
}
& $adb logcat -d | Out-File logcat_connect.txt
Write-Output ("logcat lines: " + ((Get-Content logcat_connect.txt).Count))
