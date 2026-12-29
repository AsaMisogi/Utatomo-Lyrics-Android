@echo off
setlocal EnableExtensions DisableDelayedExpansion
for /f "tokens=2 delims=:" %%C in ('chcp') do set "oldcp=%%C"
chcp 65001 >nul
pushd "%~dp0" || goto dirError
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -ExecutionPolicy Bypass -File ".\scripts\run-test.ps1" %*
set "rc=%errorlevel%"
popd
goto finish

:dirError
echo Cannot open the project directory.
set "rc=1"

:finish
if "%~1"=="" pause
if defined oldcp chcp %oldcp% >nul
exit /b %rc%
