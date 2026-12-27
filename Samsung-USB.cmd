@echo off
cd /d "%~dp0server" || exit /b 1
"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" -s RFCT80T81KV reverse tcp:8000 tcp:8000 || (pause & exit /b 1)
curl.exe -fsS --max-time 3 http://127.0.0.1:8000/api/health && exit /b 0
set "HOST=127.0.0.1"
set "PORT=8000"
python -X utf8 -u server.py
pause
