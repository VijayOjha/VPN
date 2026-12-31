$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
& $adb shell input tap 256 2244
Start-Sleep -Seconds 5
& $adb shell uiautomator dump /sdcard/ui2.xml | Out-Null
& $adb shell cat /sdcard/ui2.xml | Out-File -Encoding utf8 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump2.xml'
$t = [System.IO.File]::ReadAllText('c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump2.xml')
$texts = [regex]::Matches($t, 'text="([^"]*)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -ne '' } | Select-Object -Unique
$texts | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui2_texts.txt' -Encoding utf8