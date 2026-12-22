@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo Starting Campus Activity System on http://localhost:8080 ...
if exist "target\campus-activity-system-1.0.0.jar" (
    java -jar "target\campus-activity-system-1.0.0.jar"
) else (
    powershell -ExecutionPolicy Bypass -File ".\start.ps1"
)
pause
