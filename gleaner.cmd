@echo off
rem The gleaner command line: runs the built backend jar with your arguments.
rem   gleaner status        ask the running backend (see docs\cli.md, or gleaner help)
rem   gleaner serve         start the backend itself
rem The backend address comes from --url, else GLEANER_URL, else http://127.0.0.1:8080 (or GLEANER_PORT).
setlocal

set "ROOT=%~dp0"
set "JAR="
for %%F in ("%ROOT%backend\build\libs\gleaner-dispatch-*.jar") do call :consider "%%~fF"

if not defined JAR (
    echo gleaner: the app is not built yet. Build it with: cd "%ROOT%backend" ^&^& gradlew.bat build 1>&2
    exit /b 1
)

where java >nul 2>nul
if errorlevel 1 (
    echo gleaner: Java was not found. Install a Java 21 JDK and try again. 1>&2
    exit /b 1
)

rem The backend's default folders (..\config, ..\data) are relative to backend\, so start it from there.
if "%~1"=="" cd /d "%ROOT%backend"
if /i "%~1"=="serve" cd /d "%ROOT%backend"

java -jar "%JAR%" %*
exit /b %ERRORLEVEL%

:consider
rem Skip the "-plain" jar, which has no libraries inside and cannot run on its own.
echo %~1 | findstr /i /c:"-plain.jar" >nul
if errorlevel 1 set "JAR=%~1"
exit /b 0
