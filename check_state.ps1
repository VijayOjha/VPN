$adb = "C:\Program Files\Unity\Hub\Editor\6000.3.2f1\Editor\Data\PlaybackEngines\AndroidPlayer\SDK\platform-tools\adb.exe"
Write-Output "--- devices ---"
& $adb devices
& $adb shell am start -n com.freevpn/.MainActivity | Out-Null
Start-Sleep -Seconds 9
& $adb shell uiautomator dump /sdcard/ui_state.xml | Out-Null
& $adb pull /sdcard/ui_state.xml ui_state.xml | Out-Null
Write-Output "--- connectivity ---"
& $adb shell "ping -c 2 8.8.8.8"
& $adb shell "getprop net.dns1"
