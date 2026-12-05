@echo off
cd /d "%~dp0"
start "" http://localhost:8080
java -jar PlateNotes.jar --demo
pause
