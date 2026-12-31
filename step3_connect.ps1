$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
& $adb logcat -c
& $adb shell input tap 540 1403
Start-Sleep -Seconds 3
& $adb shell uiautomator dump /sdcard/ui4.xml | Out-Null
& $adb shell cat /sdcard/ui4.xml | Out-File -Encoding utf8 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump4.xml'
$t = [System.IO.File]::ReadAllText('c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump4.xml')
$texts = [regex]::Matches($t, 'text="([^"]*)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -ne '' } | Select-Object -Unique
$texts | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step3_out.txt' -Encoding utf8
# also capture node packages to identify the consent dialog owner
$pkgs = [regex]::Matches($t, 'package="([^"]*)"') | ForEach-Object { $_.Groups[1].Value } | Select-Object -Unique
"packages:" | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step3_out.txt' -Append -Encoding utf8
$pkgs | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step3_out.txt' -Append -Encoding utf8