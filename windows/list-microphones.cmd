@echo off
setlocal EnableExtensions
for %%I in ("%~dp0..") do set "ROOT=%%~fI"
set "PYEXE="
if exist "%ROOT%\python-path.txt" set /p PYEXE=<"%ROOT%\python-path.txt"
if defined PYEXE if not exist "%PYEXE%" set "PYEXE="
if not defined PYEXE if exist "%ROOT%\python\python.exe" set "PYEXE=%ROOT%\python\python.exe"
if not defined PYEXE set "PYEXE=python"
"%PYEXE%" "%~dp0hex_hotkey.py" --list-devices %*
endlocal
pause
