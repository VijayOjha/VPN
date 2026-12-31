$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$repo = 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN'
$xml = [System.IO.File]::ReadAllText((Join-Path $repo 'ui_dump.xml'))
$m = [regex]::Match($xml, 'text="OK"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
$out = Join-Path $repo 'dialog_tap.txt'
if ($m.Success) {
  $x1 = [int]$m.Groups[1].Value; $y1 = [int]$m.Groups[2].Value
  $x2 = [int]$m.Groups[3].Value; $y2 = [int]$m.Groups[4].Value
  $x = [int](($x1 + $x2) / 2); $y = [int](($y1 + $y2) / 2)
  "tapping OK at $x,$y" | Out-File $out -Encoding utf8
  & $adb shell input tap $x $y | Out-Null
} else {
  'OK button not found' | Out-File $out -Encoding utf8
}
Start-Sleep -Seconds 3
& $adb shell uiautomator dump /sdcard/ui_dump.xml | Out-Null
& $adb pull /sdcard/ui_dump.xml (Join-Path $repo 'ui_dump.xml') | Out-Null
$xml2 = [System.IO.File]::ReadAllText((Join-Path $repo 'ui_dump.xml'))
([regex]::Matches($xml2, 'text="[^"]*"') | Where-Object { $_.Value -ne 'text=""' } | ForEach-Object { $_.Value }) | Out-File (Join-Path $repo 'ui_texts.txt') -Encoding utf8
