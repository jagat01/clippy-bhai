@echo off
rem Launches Clippy Bhai in the background (no console window) with a small memory footprint.
rem Configuration is read from application.properties in this directory.
rem Logs: %USERPROFILE%\.clippy-bhai\clippy-bhai.log
cd /d "%~dp0"

if not exist "%~dp0target\clippy-bhai-1.0.0.jar" (
    echo Building Clippy Bhai...
    call mvn -q -B package -DskipTests || exit /b 1
)

start "Clippy Bhai" javaw -Xms32m -Xmx192m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Djava.awt.headless=false --enable-native-access=ALL-UNNAMED -jar "%~dp0target\clippy-bhai-1.0.0.jar"
