Get-ChildItem native\build -Recurse -Filter libovpn3core.so | ForEach-Object { "$($_.FullName)  $($_.Length)  $($_.LastWriteTime)" } | Out-File native_so_inventory.txt -Encoding utf8
Get-ChildItem .native_build\android-deps\vcpkg_installed -Directory | ForEach-Object { $_.Name } | Out-File deps_dirs.txt -Encoding utf8
Get-Content .native_build\android-deps\vcpkg.json | Out-File deps_manifest.txt -Encoding utf8
