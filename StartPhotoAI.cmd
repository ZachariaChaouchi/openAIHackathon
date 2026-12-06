@echo off
setlocal
cd /d "%~dp0"
set "PORT=18381"
echo Keep this window open. Enter your key in the Hungry Terps popup.
java -jar PlateNotes.jar --connect
pause
