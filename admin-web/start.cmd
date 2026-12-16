@echo off
cd /d "%~dp0"
if exist "node_modules\.runtime\node.exe" set "PATH=%CD%\node_modules\.runtime;%PATH%"
if not exist "node_modules\vite\bin\vite.js" call npm ci
node node_modules\vite\bin\vite.js --host 127.0.0.1 --open
if errorlevel 1 pause
