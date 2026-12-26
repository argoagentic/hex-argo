@echo off
setlocal EnableExtensions
chcp 65001 >nul

set "DEST=%USERPROFILE%\hex-argo"
set "QUIET="
if /I "%~1"=="/y" set "QUIET=1"
if /I "%~1"=="/quiet" set "QUIET=1"

echo === Hex ArgoA uninstall ===
echo This removes:
echo   - bridge and text model: %DEST%
echo   - logs and audio config: %LOCALAPPDATA%\hex-hotkey
echo   - shortcuts: Start menu, Desktop, Startup
echo   - Docker container hex-argo and volume hex-argo-data
if defined QUIET goto proceed
set /p "ANSWER=Continue? [Y/N]: "
if /I "%ANSWER%"=="Y" goto proceed
echo Cancelled.
pause
exit /b 0

:proceed
echo Stopping Hex ArgoA processes...
powershell -NoProfile -Command "Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | Where-Object { $_.CommandLine -like '*%DEST%\windows\hex_hotkey.py*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }"
ping -n 2 127.0.0.1 >nul 2>&1

echo Removing shortcuts...
powershell -NoProfile -Command "foreach($d in @([Environment]::GetFolderPath('Programs'), [Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Startup'))) { if ($d) { $p = Join-Path $d 'Hex ArgoA.lnk'; $old = Join-Path $d 'Hex Argo.lnk'; if (Test-Path $old) { Remove-Item $old -Force -ErrorAction SilentlyContinue }; if (Test-Path $p) { Remove-Item $p -Force -ErrorAction SilentlyContinue } } }"

where docker >nul 2>&1
if not errorlevel 1 (
    echo Removing Docker container and volume...
    docker rm -f hex-argo >nul 2>&1
    docker volume rm hex-argo-data >nul 2>&1
    docker volume rm hex-argo_hex-argo-data >nul 2>&1
)

cd /d "%USERPROFILE%" >nul 2>&1
echo Removing application files...
if exist "%DEST%" rmdir /s /q "%DEST%"
if exist "%LOCALAPPDATA%\hex-hotkey" rmdir /s /q "%LOCALAPPDATA%\hex-hotkey"
if exist "%LOCALAPPDATA%\hex-argo" rmdir /s /q "%LOCALAPPDATA%\hex-argo"

echo.
if exist "%DEST%" (
    echo WARNING: some files in %DEST% could not be removed. Close Hex ArgoA and run uninstall.cmd again.
) else (
    echo Hex ArgoA uninstalled. Docker image ghcr.io/argoagentic/hex-argo:latest was kept for faster reinstall.
)
if not defined QUIET pause
endlocal
