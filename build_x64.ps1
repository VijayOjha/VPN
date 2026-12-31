$ErrorActionPreference = 'Continue'
Set-Location 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN'
& powershell -ExecutionPolicy Bypass -File 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\native\build-android.ps1' -Abi x86_64 -Triplet x64-android 2>&1 | Out-File 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\build_x64_log.txt' -Encoding utf8
"DONE exit=$LASTEXITCODE" | Out-File 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\build_x64_done.txt' -Encoding utf8