@echo off
cd /d "%~dp0"
echo Compiling PLATFORMLY Pure-Java Backend...
javac -cp ".;sqlite.jar" *.java
if %errorlevel% neq 0 (
    echo Compilation failed!
    pause
    exit /b %errorlevel%
)
echo Starting PLATFORMLY Server at http://localhost:8080 ...
java --enable-native-access=ALL-UNNAMED -cp ".;sqlite.jar" RailwayServer
pause
