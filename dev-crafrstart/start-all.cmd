@echo off
rem One-click start: SSO -> Agent -> Blog. Requires PowerShell 5+.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-all.ps1" %*
echo.
pause
