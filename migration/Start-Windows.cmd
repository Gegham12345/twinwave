@echo off
setlocal
cd /d "%~dp0"
where py >nul 2>&1
if errorlevel 1 (
    python -B migrate.py
) else (
    py -3 -B migrate.py
)
pause
