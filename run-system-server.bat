@echo off
chcp 65001 > nul
REM System server (headless) - Batch AZ deployment units
REM Set env vars first: LEDGER_SYSTEM_KEYSTORE_PASSWORD, LEDGER_SYSTEM_ADMIN_USER,
REM LEDGER_SYSTEM_ADMIN_PASSWORD, LEDGER_RELEASE_PUBLIC_KEY (see docs/deployment-units.md)
set JAR=target\accountant-ledger-1.0.0-system-server.jar
if not exist "%JAR%" set JAR=accountant-ledger-1.0.0-system-server.jar
if not exist "%JAR%" (
    echo [ERROR] %JAR% not found. Build it first: mvn -Prelease package -DskipTests
    pause
    exit /b 1
)
if "%~1"=="" ( set ARGS=8444 data/system.db data/system-server.p12 ) else ( set ARGS=%* )
java -jar "%JAR%" %ARGS%
set RC=%ERRORLEVEL%
if not "%RC%"=="0" (
    echo [ERROR] Exited with code %RC%.
    pause
)
exit /b %RC%
