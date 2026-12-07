@echo off
rem Keeps Gleaner Dispatch running in the background: start, stop, status, install, uninstall.
rem   gleaner-service install      start it each time you sign in, and now
rem   gleaner-service status       is it running, where is the log
rem See docs\service.md. This only runs gleaner-service.ps1, without changing PowerShell's execution policy.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0gleaner-service.ps1" %*
exit /b %ERRORLEVEL%
