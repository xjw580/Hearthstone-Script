@echo off
setlocal
cd /d "%~dp0"
if not exist "%~dp0hs-script.exe" (
    echo [ERROR] Missing hs-script.exe. Extract the complete JVM distribution.
    exit /b 1
)
"%~dp0hs-script.exe" %*
exit /b %errorlevel%
