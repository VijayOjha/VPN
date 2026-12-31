$adb = "C:\Program Files\Unity\Hub\Editor\6000.3.2f1\Editor\Data\PlaybackEngines\AndroidPlayer\SDK\platform-tools\adb.exe"
# Tap "Don't Show Again" (bounds [631,1670][978,1812] -> center 804,1741)
& $adb shell input tap 804 1741
Start-Sleep -Seconds 2
& $adb shell am start -n com.freevpn/.MainActivity | Out-Null
Start-Sleep -Seconds 9
& $adb shell uiautomator dump /sdcard/ui_main.xml | Out-Null
& $adb pull /sdcard/ui_main.xml ui_main.xml | Out-Null
Write-Output ("size: " + (Get-Item ui_main.xml).Length)
