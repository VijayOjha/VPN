$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$t = [System.IO.File]::ReadAllText('c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump4.xml')
$i = $t.IndexOf('text="OK"')
$b = $t.IndexOf('bounds="', $i)
$m = [regex]::Match($t.Substring($b, 40), 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
$cx = ([int]$m.Groups[1].Value + [int]$m.Groups[3].Value) / 2
$cy = ([int]$m.Groups[2].Value + [int]$m.Groups[4].Value) / 2
& $adb shell input tap $cx $cy
Start-Sleep -Seconds 12
& $adb shell uiautomator dump /sdcard/ui5.xml | Out-Null
& $adb shell cat /sdcard/ui5.xml | Out-File -Encoding utf8 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump5.xml'
$t5 = [System.IO.File]::ReadAllText('c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump5.xml')
$texts = [regex]::Matches($t5, 'text="([^"]*)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -ne '' } | Select-Object -Unique
$texts | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step4_out.txt' -Encoding utf8
& $adb logcat -d -s FreeVPNService | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step4_out.txt' -Append -Encoding utf8
& $adb shell pidof com.freevpn | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step4_out.txt' -Append -Encoding utf8