@echo off
setlocal EnableExtensions
rem Diaries Reader regression: Gradle tests and full build.
rem Run from Windows CMD, or invoke using cmd.exe /c from Cygwin.
rem This script runs independently of the current working directory.

pushd "%~dp0..\..\.." >nul 2>&1
if errorlevel 1 (
    echo FAIL: Cannot open Diaries parent project directory. >&2
    endlocal & exit /b 1
)

set "GRADLE_WRAPPER=%CD%\gradlew.bat"
if not exist "%GRADLE_WRAPPER%" (
    echo FAIL: Gradle wrapper not found: "%GRADLE_WRAPPER%" >&2
    popd
    endlocal & exit /b 1
)

echo.
echo Diaries Reader regression checks
echo Working directory: %CD%
echo.
echo === Reader tests and build ===
call "%GRADLE_WRAPPER%" :diaries-web:test :diaries-web:build --console=plain
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" (
    echo.
    echo FAIL: Diaries Reader regression checks ^(exit code %EXIT_CODE%^). >&2
    popd
    endlocal & exit /b %EXIT_CODE%
)

echo.
echo PASS: All Diaries Reader regression checks
popd
endlocal & exit /b 0
