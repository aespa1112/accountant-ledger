@echo off
chcp 65001 > nul
REM Desktop standalone app (JavaFX + local DB). ASCII + CRLF only:
REM cmd.exe mis-parses UTF-8 Chinese / LF-only batch files (Batch BK).
echo [accountant-ledger] Starting desktop app...
where mvn >nul 2>nul
if %ERRORLEVEL% equ 0 goto run_path
if exist "%USERPROFILE%\tools\apache-maven-3.9.9\bin\mvn.cmd" goto run_fallback
echo [ERROR] Maven (mvn) not found. Install Maven or add mvn to PATH.
pause
exit /b 1
:run_path
call mvn javafx:run
goto check
:run_fallback
call "%USERPROFILE%\tools\apache-maven-3.9.9\bin\mvn.cmd" javafx:run
:check
set RC=%ERRORLEVEL%
if not "%RC%"=="0" (
    echo [ERROR] Startup failed with exit code %RC%.
    pause
)
exit /b %RC%
