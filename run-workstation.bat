@echo off
chcp 65001 > nul
REM Workstation (JavaFX remote bookkeeping client) - Batch AZ deployment units
REM Connects to the customer server (default ::1:8443).
set JAR=target\accountant-ledger-1.0.0-workstation.jar
if not exist "%JAR%" set JAR=accountant-ledger-1.0.0-workstation.jar
if not exist "%JAR%" (
    echo [ERROR] %JAR% not found. Build it first: mvn -Prelease package -DskipTests
    pause
    exit /b 1
)
set ARGS=%*
java -jar "%JAR%" %ARGS%
set RC=%ERRORLEVEL%
if not "%RC%"=="0" (
    echo [ERROR] Exited with code %RC%.
    pause
)
exit /b %RC%
