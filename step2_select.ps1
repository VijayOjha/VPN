$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$t = [System.IO.File]::ReadAllText('c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump2.xml')
$i = $t.IndexOf('text="vpn711677985"')
$b = $t.IndexOf('bounds="', $i)
$m = [regex]::Match($t.Substring($b, 40), 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
$x1 = [int]$m.Groups[1].Value; $y1 = [int]$m.Groups[2].Value
$x2 = [int]$m.Groups[3].Value; $y2 = [int]$m.Groups[4].Value
$cx = ($x1 + $x2) / 2; $cy = ($y1 + $y2) / 2
"tapping server at $cx,$cy" | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step2_out.txt' -Encoding utf8
& $adb shell input tap $cx $cy
Start-Sleep -Seconds 2
& $adb shell uiautomator dump /sdcard/ui3.xml | Out-Null
& $adb shell cat /sdcard/ui3.xml | Out-File -Encoding utf8 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump3.xml'
$t3 = [System.IO.File]::ReadAllText('c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump3.xml')
$texts = [regex]::Matches($t3, 'text="([^"]*)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -ne '' } | Select-Object -Unique
$texts | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\step2_out.txt' -Append -Encoding utf8