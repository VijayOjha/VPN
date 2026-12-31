Set-Location 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN'
& .\gradlew.bat :app:assembleDebug 2>&1 | Out-File gradle_apk_log.txt -Encoding utf8
"EXIT=$LASTEXITCODE" | Out-File gradle_apk_done.txt -Encoding utf8
