@echo off
rem Stop all workspace services on fixed ports.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0stop-all.ps1" %*
echo.
pause
