@echo off
chcp 65001 >nul
setlocal
title 飞机大战 - 对战服务端 (Java ServerSocket)
cd /d "%~dp0"

if not defined PORT set "PORT=8888"
if not "%~1"=="" set "PORT=%~1"

echo ================================================================
echo   飞机大战 Android 版  -  网络对战服务端 (Java TCP)
echo ================================================================
echo.

if exist "L:\android-toolchain\android-studio\jbr\bin\java.exe" (
    set "JAVA_HOME=L:\android-toolchain\android-studio\jbr"
)

set "JAVA_BIN=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_BIN=%JAVA_HOME%\bin\java.exe"

"%JAVA_BIN%" -version >nul 2>nul
if errorlevel 1 (
    echo [错误] 未找到 Java 17+ 运行环境，请配置 JAVA_HOME 或安装 JDK 17/21。
    pause
    exit /b 1
)

set "JAR=build\libs\aircraftwar-battle-server-1.0.0-all.jar"
if not exist "%JAR%" (
    echo [1/2] 首次运行，正在构建可执行 JAR...
    if exist "..\gradlew.bat" (
        call ..\gradlew.bat -p "%~dp0." fatJar --console=plain
    ) else (
        gradle fatJar --console=plain
    )
    if errorlevel 1 (
        echo [错误] 构建失败，请检查网络或 JDK 版本。
        pause
        exit /b 1
    )
) else (
    echo [1/2] 服务端 JAR 已就绪
)

netstat -ano | findstr ":%PORT%" | findstr /i "LISTENING" >nul 2>nul
if not errorlevel 1 (
    echo.
    echo [提示] 端口 %PORT% 已被占用。若已在其他窗口运行，请直接使用；
    echo        或换端口启动：start-battle-server.bat 8889
    pause
    exit /b 1
)

echo [2/2] 启动对战服务端，端口 %PORT%
echo.
echo ---------- 手机里「服务器地址」填下面这条（去掉 http:// 前缀） ----------
powershell -NoProfile -Command "$idx=(Get-NetRoute -DestinationPrefix '0.0.0.0/0' -ErrorAction SilentlyContinue | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1).InterfaceIndex; Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notmatch '^(127\.|169\.254\.)' } | ForEach-Object { $tag=''; if ($_.InterfaceIndex -eq $idx) { $tag='   (真机填这个)' }; '      ' + $_.IPAddress + ':' + $env:PORT + '   [' + $_.InterfaceAlias + ']' + $tag }" 2>nul
echo       10.0.2.2:%PORT%   [Android 模拟器默认地址]
echo.
echo   手机必须和电脑连同一个 WiFi；连不上多半是防火墙拦了 %PORT% 端口。
echo   这个窗口别关，看到「已启动」就成功了。
echo ---------------------------------------------------------
echo.

"%JAVA_BIN%" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar "%JAR%" %PORT%
echo.
echo [服务已停止]
pause
