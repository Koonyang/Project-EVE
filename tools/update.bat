@echo off
chcp 65001 >nul
setlocal enabledelayedexpansion
cd /d "%~dp0"

rem 이 파일을 adb.exe 와 같은 폴더(platform-tools)에 두고, 새 APK도 같은 폴더에 넣은 뒤 더블클릭.

if not exist adb.exe (
  echo [오류] 이 파일을 adb.exe 가 있는 폴더에 넣어 주세요.
  pause
  exit /b 1
)

set APK=
for /f "delims=" %%f in ('dir /b /o-d *.apk 2^>nul') do if not defined APK set APK=%%f
if not defined APK (
  echo [오류] 이 폴더에 APK 파일이 없어요. Releases에서 받은 app-release.apk 를 넣어 주세요.
  pause
  exit /b 1
)
echo 설치할 파일: !APK!

echo 폰에서 [개발자 옵션] - [무선 디버깅] 을 켜 주세요. 폰을 찾는 중...
adb start-server >nul 2>&1

set DEV=
for /l %%i in (1,1,30) do (
  if not defined DEV (
    for /f "skip=1 tokens=1,2" %%a in ('adb devices') do (
      if "%%b"=="device" if not defined DEV set DEV=%%a
    )
    if not defined DEV timeout /t 2 /nobreak >nul
  )
)
if not defined DEV (
  echo [오류] 폰을 찾지 못했어요. 무선 디버깅이 켜져 있는지, PC와 같은 와이파이인지 확인해 주세요.
  echo 계속 안 되면 페어링을 다시 해 주세요: adb pair IP:포트
  pause
  exit /b 1
)
echo 찾은 폰: !DEV!

adb -s !DEV! install -r "!APK!"
if errorlevel 1 (
  echo [오류] 설치 실패. 위 메시지를 확인해 주세요.
) else (
  echo 업데이트 완료!
)
pause
