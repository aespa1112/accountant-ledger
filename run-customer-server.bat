@echo off
chcp 65001 > nul
REM Customer server (headless) - Batch AZ deployment units
REM Set LEDGER_SERVER_KEYSTORE_PASSWORD first; set LEDGER_SERVER_BIND for LAN use.
set JAR=target\accountant-ledger-1.0.0-customer-server.jar
if not exist "%JAR%" set JAR=accountant-ledger-1.0.0-customer-server.jar
if not exist "%JAR%" (
    echo [ERROR] %JAR% not found. Build it first: mvn -Prelease package -DskipTests
    pause
    exit /b 1
)
if "%~1"=="" ( set ARGS=8443 data/ledger.db data/customer-server.p12 ) else ( set ARGS=%* )
java -jar "%JAR%" %ARGS%
set RC=%ERRORLEVEL%
if not "%RC%"=="0" (
    echo [ERROR] Exited with code %RC%.
    pause
)
exit /b %RC%
