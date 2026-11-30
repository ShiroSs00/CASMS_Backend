@echo off
setlocal
chcp 65001 >nul
set "QA_CHECK_ARGUMENT="
if /I "%~1"=="--check" set "QA_CHECK_ARGUMENT=-Check"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-be-qa.ps1" %QA_CHECK_ARGUMENT%
set "QA_EXIT=%ERRORLEVEL%"
if /I "%~1"=="--check" exit /b %QA_EXIT%
if /I "%~1"=="--no-pause" exit /b %QA_EXIT%
echo.
pause
exit /b %QA_EXIT%
