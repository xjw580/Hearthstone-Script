@echo off
setlocal
cd /d "%~dp0"
chcp 65001

:: ===== 参数检查 =====
if "%~3"=="" (
    echo 用法: %~nx0 应用文件路径 aot缓存路径 主类 [java.exe 路径]
    echo 示例:
    echo   %~nx0 "hs-script.exe" "aot\hs-script_v5.0.0" "club.xiaojiawei.hs.app.MainKt"
    exit /b 1
)

:: ===== 参数变量 =====
set "APP_ARCHIVE=%~f1"
set "APP_VERSION="
set "APP_VERSION_OPTION="
if /i "%~x1"==".exe" (
    for /f "usebackq delims=" %%V in (`powershell.exe -NoProfile -NonInteractive -Command "[Diagnostics.FileVersionInfo]::GetVersionInfo($env:APP_ARCHIVE).ProductVersion"`) do set "APP_VERSION=%%V"
    if not defined APP_VERSION (
        echo [ERROR] Missing launcher ProductVersion: "%APP_ARCHIVE%"
        exit /b 1
    )
)
if defined APP_VERSION set APP_VERSION_OPTION="-Dhs.app.version=%APP_VERSION%"
set "AOTBASE=%~2"
set "MAINCLASS=%~3"

set "AOTCONFIG=%AOTBASE%.aotconfig"
set "AOTCACHE=%AOTBASE%.aot"
set "JAVA=%~4"
if not defined JAVA if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not defined JAVA for %%J in (java.exe) do set "JAVA=%%~$PATH:J"
if not exist "%JAVA%" (
    echo [ERROR] Java executable not found. Specify java.exe or set JAVA_HOME.
    exit /b 1
)

echo ========================================
echo 🔧 APP        = %APP_ARCHIVE%
echo 🔧 AOTCONFIG  = %AOTCONFIG%
echo 🔧 AOTCACHE   = %AOTCACHE%
echo 🔧 MAINCLASS  = %MAINCLASS%
echo ========================================
echo.

:: ===== 清理旧缓存 =====
if exist "%AOTCACHE%" (
    echo 🧹 删除旧缓存 "%AOTCACHE%"
    del /f /q "%AOTCACHE%"
)
if exist "%AOTCONFIG%" (
    echo 🧹 删除旧配置 "%AOTCONFIG%"
    del /f /q "%AOTCONFIG%"
)
echo.

:: ===== record 阶段 =====
echo [1/2] 🚀 开始记录 AOT 配置...
"%JAVA%" %APP_VERSION_OPTION% -XX:AOTMode=record ^
    -XX:AOTConfiguration="%AOTCONFIG%" ^
    -cp "%APP_ARCHIVE%" ^
    %MAINCLASS% ^
    --aot

if errorlevel 1 (
    echo ❌ 记录阶段出错，停止执行。
    exit /b 1
)

echo.

:: ===== create 阶段 =====
echo [2/2] 🧩 创建 AOT 缓存...
"%JAVA%" %APP_VERSION_OPTION% -XX:AOTMode=create ^
    -XX:AOTConfiguration="%AOTCONFIG%" ^
    -XX:AOTCache="%AOTCACHE%" ^
    -cp "%APP_ARCHIVE%" ^
    %MAINCLASS%

if errorlevel 1 (
    echo ❌ 创建阶段出错。
    exit /b 1
)

"%JAVA%" %APP_VERSION_OPTION% -XX:AOTMode=on -XX:AOTCache="%AOTCACHE%" -cp "%APP_ARCHIVE%" -version
if errorlevel 1 (
    echo [ERROR] 无法加载 AOT 缓存。
    exit /b 1
)

:: ===== 删除临时的 .aotconfig =====
if exist "%AOTCONFIG%" (
    echo 🗑️  删除临时配置 "%AOTCONFIG%"
    del /f /q "%AOTCONFIG%"
)

echo.
echo ✅ AOT 缓存生成完成: %AOTCACHE%
endlocal
