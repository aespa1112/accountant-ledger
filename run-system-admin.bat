@echo off
chcp 65001 > nul
REM System admin console (JavaFX) - Batch AZ deployment units
REM Connects to the system server (default ::1:8444); admin identity is
REM separate from tenant users.
set JAR=target\accountant-ledger-1.0.0-system-admin.jar
if not exist "%JAR%" set JAR=accountant-ledger-1.0.0-system-admin.jar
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
