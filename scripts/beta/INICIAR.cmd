@echo off
cd /d "%~dp0"

set "PORTA=8096"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0interno\inicializacao.ps1" -Port %PORTA%
if errorlevel 1 pause
