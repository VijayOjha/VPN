$adb = 'C:\Users\vjojh\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$repo = 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN'
$apk = Join-Path $repo 'app\build\outputs\apk\debug\app-debug.apk'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
$libs = $zip.Entries | Where-Object { $_.FullName -like 'lib/*' } | ForEach-Object { "$($_.FullName)  $($_.Length)" }
$zip.Dispose()
$libs | Out-File (Join-Path $repo 'apk_libs.txt') -Encoding utf8
$item = Get-Item $apk
"APK size: $($item.Length)  built: $($item.LastWriteTime)" | Out-File (Join-Path $repo 'apk_meta.txt') -Encoding utf8
& $adb devices | Out-File (Join-Path $repo 'adb_devices.txt') -Encoding utf8
& $adb install -r $apk | Out-File (Join-Path $repo 'adb_install.txt') -Encoding utf8
& $adb shell am start -n com.freevpn/.MainActivity | Out-Null
Start-Sleep -Seconds 6
& $adb shell uiautomator dump /sdcard/ui_dump.xml | Out-Null
& $adb pull /sdcard/ui_dump.xml (Join-Path $repo 'ui_dump.xml') | Out-Null
$xml = [System.IO.File]::ReadAllText((Join-Path $repo 'ui_dump.xml'))
$texts = [regex]::Matches($xml, 'text="[^"]*"') | ForEach-Object { $_.Value }
$texts | Out-File (Join-Path $repo 'ui_texts.txt') -Encoding utf8
