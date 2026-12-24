@echo off
setlocal EnableExtensions
set "ROOT=%~dp0.."
call "%~dp0ensure-container.cmd"

set "PYEXE="
if exist "%ROOT%\python-path.txt" set /p PYEXE=<"%ROOT%\python-path.txt"
if defined PYEXE if not exist "%PYEXE%" set "PYEXE="
if not defined PYEXE if exist "%ROOT%\python\python.exe" set "PYEXE=%ROOT%\python\python.exe"
if defined PYEXE goto run
set "PYEXE=python"
:run
"%PYEXE%" "%~dp0hex_hotkey.py" --check %*
endlocal
pause
