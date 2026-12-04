@echo off
where pwsh.exe >nul 2>nul
if errorlevel 1 (echo Install Windows x64 PowerShell 7 and reopen this command. & pause & exit /b 2)
pwsh.exe -NoProfile -File "%~dp0Release-Manager.ps1" -Action PlayNative %*
if errorlevel 1 (pause & exit /b 2)
