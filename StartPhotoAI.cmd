@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -Command "if (-not $env:OPENAI_API_KEY) { $secret=Read-Host 'Paste your OpenAI API key and press Enter' -AsSecureString; $env:OPENAI_API_KEY=[Net.NetworkCredential]::new('', $secret).Password }; if (-not $env:OPENAI_API_KEY) { exit 1 }; $env:PORT='18381'; Write-Host 'Open http://localhost:18381/menu once the server starts. Keep this window open.'; java -jar PlateNotes.jar"
pause
