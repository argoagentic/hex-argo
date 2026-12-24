@echo off
setlocal
python "%~dp0hex_hotkey.py" --check %*
endlocal
pause
