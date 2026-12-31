$adb = "C:\Program Files\Unity\Hub\Editor\6000.3.2f1\Editor\Data\PlaybackEngines\AndroidPlayer\SDK\platform-tools\adb.exe"
& $adb shell input tap 540 2183
Start-Sleep -Seconds 4
& $adb shell uiautomator dump /sdcard/ui_sel.xml | Out-Null
& $adb pull /sdcard/ui_sel.xml ui_sel.xml | Out-Null
Write-Output ("size: " + (Get-Item ui_sel.xml).Length)
