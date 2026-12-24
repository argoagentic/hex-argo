@echo off
setlocal
set "PY=python"
for /f "delims=" %%I in ('where python 2^>nul') do (
  if exist "%%~dpIpythonw.exe" (set "PY=%%~dpIpythonw.exe") else (set "PY=%%~fI")
  goto :launch
)
:launch
if not exist "%PY%" (
  echo Python not found. Install Python or add it to PATH.
  pause
  exit /b 1
)
start "" "%PY%" "%~dp0hex_hotkey.py" %*
endlocal
