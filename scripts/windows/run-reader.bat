@echo off
setlocal

rem Build and run Diaries Reader using the Gradle Application distribution.
rem
rem Usage:
rem     run-reader.bat [configuration-file]
rem
rem The default configuration is %USERPROFILE%\.diaries\diaries-reader.json.
rem MQTT credentials must already be present in DIARIES_READER_MQTT_USERNAME and
rem DIARIES_READER_MQTT_PASSWORD; this script never reads or stores them.

set "SCRIPT_DIR=%~dp0"
set "EXIT_CODE=0"
set "CONFIG_FILE=%~1"

if not "%~2"=="" (
    echo ERROR: Usage: run-reader.bat [configuration-file] >&2
    endlocal & exit /b 2
)

if not defined CONFIG_FILE set "CONFIG_FILE=%USERPROFILE%\.diaries\diaries-reader.json"

for %%I in ("%CONFIG_FILE%") do set "CONFIG_FILE=%%~fI"

pushd "%SCRIPT_DIR%..\..\.." >nul 2>&1
if errorlevel 1 (
    echo ERROR: Could not locate the Diaries project root. >&2
    echo Script directory: "%SCRIPT_DIR%" >&2
    endlocal & exit /b 1
)

set "PROJECT_DIR=%CD%"
set "READER_DIR=%PROJECT_DIR%\diaries-reader"
set "GRADLE_WRAPPER=%PROJECT_DIR%\gradlew.bat"
set "LAUNCHER=%READER_DIR%\build\install\diaries-reader\bin\diaries-reader.bat"

if not exist "%READER_DIR%" (
    echo ERROR: Diaries Reader directory not found: "%READER_DIR%" >&2
    set "EXIT_CODE=1"
    goto :cleanup
)

if not exist "%GRADLE_WRAPPER%" (
    echo ERROR: Gradle wrapper not found: "%GRADLE_WRAPPER%" >&2
    set "EXIT_CODE=1"
    goto :cleanup
)

if not exist "%CONFIG_FILE%" (
    echo ERROR: Diaries Reader configuration file not found: "%CONFIG_FILE%" >&2
    echo Copy diaries-reader\config\diaries-reader.example.json to a developer-owned file and adjust it. >&2
    set "EXIT_CODE=1"
    goto :cleanup
)

if not defined DIARIES_READER_MQTT_USERNAME (
    echo ERROR: DIARIES_READER_MQTT_USERNAME is not set. >&2
    set "EXIT_CODE=1"
    goto :cleanup
)

if not defined DIARIES_READER_MQTT_PASSWORD (
    echo ERROR: DIARIES_READER_MQTT_PASSWORD is not set. >&2
    set "EXIT_CODE=1"
    goto :cleanup
)

echo Preparing the Diaries Reader runtime distribution...

call "%GRADLE_WRAPPER%" :diaries-reader:installDist
set "EXIT_CODE=%ERRORLEVEL%"

if not "%EXIT_CODE%"=="0" (
    echo ERROR: Could not prepare the Diaries Reader runtime distribution. >&2
    goto :cleanup
)

if not exist "%LAUNCHER%" (
    echo ERROR: Diaries Reader launcher was not created: "%LAUNCHER%" >&2
    set "EXIT_CODE=1"
    goto :cleanup
)

echo Starting Diaries Reader...
echo Configuration: "%CONFIG_FILE%"
echo.

call "%LAUNCHER%" --config "%CONFIG_FILE%"
set "EXIT_CODE=%ERRORLEVEL%"

if not "%EXIT_CODE%"=="0" (
    echo.
    echo ERROR: Diaries Reader exited with code %EXIT_CODE%. >&2
)

:cleanup
popd
endlocal & exit /b %EXIT_CODE%
