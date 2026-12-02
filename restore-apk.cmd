@echo off
setlocal
cd /d "%~dp0"
copy /b "WoW-Forever-Portrait-arm64.apk.part00"+"WoW-Forever-Portrait-arm64.apk.part01" "WoW-Forever-Portrait-arm64.apk" >nul || exit /b 1
certutil -hashfile "WoW-Forever-Portrait-arm64.apk" SHA256
