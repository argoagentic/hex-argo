@echo off
setlocal EnableExtensions
for %%I in ("%~dp0..") do set "ROOT=%%~fI"
set "SHARED=%ROOT%\shared"
if exist "%ROOT%\docker" set "SHARED=%ROOT%\docker\shared"
set "ENDPOINT=%SHARED%\hex-endpoint.json"
set "IMAGE=ghcr.io/argoagentic/hex-argo:latest"

where docker >nul 2>&1
if errorlevel 1 (
    echo Docker Desktop is required. Install Docker Desktop first.
    exit /b 1
)

docker info >nul 2>&1
if not errorlevel 1 goto docker_ready
if exist "%ProgramFiles%\Docker\Docker\Docker Desktop.exe" start "" "%ProgramFiles%\Docker\Docker\Docker Desktop.exe"
set /a DWAIT=0
:wait_docker
docker info >nul 2>&1
if not errorlevel 1 goto docker_ready
set /a DWAIT+=1
if %DWAIT% GEQ 90 (
    echo Docker Desktop is not running. Start Docker Desktop and try again.
    exit /b 1
)
ping -n 2 127.0.0.1 >nul
goto wait_docker

:docker_ready
if not exist "%SHARED%" mkdir "%SHARED%"
set "RUNNING="
for /f "delims=" %%C in ('docker ps --filter "name=hex-argo" --format "{{.Names}}" 2^>nul') do if "%%C"=="hex-argo" set "RUNNING=1"
if defined RUNNING if exist "%ENDPOINT%" exit /b 0
if defined RUNNING (
    if exist "%ENDPOINT%" exit /b 0
    echo Starting container hex-argo...
    docker start hex-argo >nul
    if errorlevel 1 goto container_failed
    goto wait_for_endpoint
)
set "EXISTS="
for /f "delims=" %%C in ('docker ps -a --filter "name=hex-argo" --format "{{.Names}}" 2^>nul') do if "%%C"=="hex-argo" set "EXISTS=1"
if defined EXISTS (
    echo Starting container hex-argo...
    docker start hex-argo >nul
    if errorlevel 1 goto container_failed
    goto wait_for_endpoint
)
docker image inspect "%IMAGE%" >nul 2>&1
if errorlevel 1 (
    echo Pulling Docker image...
    docker pull "%IMAGE%"
    if errorlevel 1 goto container_failed
)
echo Starting container hex-argo...
docker run -d --name hex-argo --restart unless-stopped -p 127.0.0.1:47800:47800 -v "%SHARED%:/shared" -v hex-argo-data:/data -e HEX_PORT=47800 "%IMAGE%" >nul
if errorlevel 1 goto container_failed

:wait_for_endpoint
set /a EWAIT=0
:wait_endpoint
if exist "%ENDPOINT%" exit /b 0
set /a EWAIT+=1
if %EWAIT% GEQ 60 goto container_failed
ping -n 2 127.0.0.1 >nul
goto wait_endpoint

:container_failed
echo Hex container did not start.
docker ps -a --filter "name=hex-argo"
docker logs --tail 40 hex-argo
exit /b 1
