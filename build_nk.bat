@echo off
setlocal
set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
cd /d "%~dp0"
call "%~dp0gradlew.bat" assembleDebug --console=plain > "%~dp0build_log.txt" 2>&1
echo EXITCODE=%ERRORLEVEL%>>"%~dp0build_log.txt"
endlocal
