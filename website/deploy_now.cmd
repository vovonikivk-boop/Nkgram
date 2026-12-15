@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0deploy_now.ps1" %*
echo.
pause
