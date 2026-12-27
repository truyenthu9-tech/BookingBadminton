@echo off
cd /d "%~dp0"
"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" -s RFCT80T81KV reverse tcp:18080 tcp:18080 || (pause & exit /b 1)
curl.exe -fsS --max-time 4 http://127.0.0.1:18080/api/health && exit /b 0
python xiaomi_usb.py
pause
