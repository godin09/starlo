@echo off
rem Desktop preview of the cockpit UI. First run installs PySide6 into .venv (needs internet once).
cd /d "%~dp0"
if not exist .venv\Scripts\python.exe (
  echo Setting up Python environment, please wait...
  py -3 -m venv .venv || python -m venv .venv
  .venv\Scripts\python.exe -m pip install --upgrade pip
  .venv\Scripts\python.exe -m pip install PySide6-Essentials
)
.venv\Scripts\python.exe preview.py
if errorlevel 1 pause
