@echo off
cd /d "%~dp0"
if not exist out mkdir out
dir /s /b src\*.java > sources.txt
javac -encoding UTF-8 -cp "lib\mysql-connector-j-26.10.0.jar" -d out @sources.txt
if errorlevel 1 (
  echo Compile failed!
  pause
  exit /b 1
)
start "" "http://localhost:8080/index.html"
java -cp "out;lib\mysql-connector-j-26.10.0.jar" com.campusfix.Main