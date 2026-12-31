$adb = "C:\Program Files\Unity\Hub\Editor\6000.3.2f1\Editor\Data\PlaybackEngines\AndroidPlayer\SDK\platform-tools\adb.exe"
# Tap row 1 (vpn716109838) center: (53+1027)/2=540, (666+1000)/2=833
& $adb shell input tap 540 833
Start-Sleep -Seconds 3
& $adb shell uiautomator dump /sdcard/ui_after.xml | Out-Null
& $adb pull /sdcard/ui_after.xml ui_after.xml | Out-Null
Write-Output ("size: " + (Get-Item ui_after.xml).Length)
