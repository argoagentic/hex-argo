@echo off
setlocal EnableExtensions
set "ROOT=%~dp0.."
call "%~dp0ensure-container.cmd"

set "PYEXE="
set "PYW="
if exist "%ROOT%\python-path.txt" set /p PYEXE=<"%ROOT%\python-path.txt"
if defined PYEXE if not exist "%PYEXE%" set "PYEXE="
if not defined PYEXE if exist "%ROOT%\python\python.exe" set "PYEXE=%ROOT%\python\python.exe"
if defined PYEXE (
    for %%I in ("%PYEXE%") do if exist "%%~dpIpythonw.exe" set "PY=%%~dpIpythonw.exe"
)
if not defined PY set "PY="
if not defined PY if defined PYEXE set "PY=%PYEXE%"
if defined PY goto launch
set "PY=python"
for /f "delims=" %%I in ('where python 2^>nul') do (
    if exist "%%~dpIpythonw.exe" (set "PY=%%~dpIpythonw.exe") else (set "PY=%%~fI")
    goto launch
)
:launch
if not exist "%PY%" if not "%PY%"=="python" (
    echo Python not found. Run install.cmd again.
    pause
    exit /b 1
)
start "" "%PY%" "%~dp0hex_hotkey.py" %*
endlocal
