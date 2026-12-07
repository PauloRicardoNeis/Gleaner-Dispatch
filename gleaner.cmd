@echo off
rem The gleaner command line: runs the built backend jar with your arguments.
rem   gleaner status        ask the running backend (see docs\cli.md, or gleaner help)
rem   gleaner serve         start the backend itself
rem The backend address comes from --url, else GLEANER_URL, else http://127.0.0.1:8080 (or GLEANER_PORT).
rem Java: the first Java 21 or newer found by service\windows\find-java.ps1 (GLEANER_JAVA_HOME, JAVA_HOME, the PATH, ...).
setlocal

set "ROOT=%~dp0"
set "JAR="
for %%F in ("%ROOT%backend\build\libs\gleaner-dispatch-*.jar") do call :consider "%%~fF"

if not defined JAR (
    echo gleaner: the app is not built yet. Build it with: cd "%ROOT%backend" ^&^& gradlew.bat build 1>&2
    exit /b 1
)

rem find-java.ps1 prints the path of java.exe, or says on stderr why there is none.
set "JAVA="
for /f "delims=" %%J in ('powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%ROOT%service\windows\find-java.ps1"') do set "JAVA=%%J"
if not defined JAVA exit /b 1

rem The backend's default folders (..\config, ..\data) are relative to backend\, so start it from there.
if "%~1"=="" cd /d "%ROOT%backend"
if /i "%~1"=="serve" cd /d "%ROOT%backend"

"%JAVA%" -jar "%JAR%" %*
exit /b %ERRORLEVEL%

:consider
rem Skip the "-plain" jar, which has no libraries inside and cannot run on its own.
set "NAME=%~n1"
if /i not "%NAME:~-6%"=="-plain" set "JAR=%~1"
exit /b 0
