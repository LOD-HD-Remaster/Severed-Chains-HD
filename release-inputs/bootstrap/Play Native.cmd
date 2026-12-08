@echo off
setlocal
set "PS51=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
if defined PROCESSOR_ARCHITEW6432 set "PS51=%SystemRoot%\SysNative\WindowsPowerShell\v1.0\powershell.exe"
"%PS51%" -NoProfile -ExecutionPolicy Bypass -File "%~dp0Release-Manager.ps1" -Action PlayNative %*
set "PLAYER_EXIT=%ERRORLEVEL%"
if not "%PLAYER_EXIT%"=="0" pause
exit /b %PLAYER_EXIT%
