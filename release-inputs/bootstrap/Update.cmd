@echo off
setlocal
set "PS51=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
if defined PROCESSOR_ARCHITEW6432 set "PS51=%SystemRoot%\SysNative\WindowsPowerShell\v1.0\powershell.exe"
(goto) 2>nul & "%PS51%" -NoProfile -ExecutionPolicy Bypass -File "%~dp0Release-Manager.ps1" -Action Update %* && pause || (pause & "%ComSpec%" /d /c exit 2)
