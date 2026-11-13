@echo off
chcp 65001 >nul
cd /d "%~dp0"
SpineMonitor.exe %*
echo.
pause
