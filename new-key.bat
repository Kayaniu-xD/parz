@echo off
rem Makes a new key for Parz: the old key stops working for everybody, the new one has to be entered.
cd /d "%~dp0"
echo This makes a NEW key for Parz.
echo The old key stops working for everyone, also for you: they all have to enter the new one.
echo.
choice /c YN /m "Make a new key now"
if errorlevel 2 exit /b

call gradlew.bat newKey --console=plain
if errorlevel 1 goto nokey

echo.
echo Releasing a version of the mod that knows the new key ...
call gradlew.bat build --console=plain
if errorlevel 1 goto norelease

echo.
echo Done. Your new key (also saved in %USERPROFILE%\parz-key.txt):
type "%USERPROFILE%\parz-key.txt"
pause
exit /b

:norelease
echo.
echo The new key is already active, but the new version could not be built. Run "gradlew build" later.
echo Your new key (also saved in %USERPROFILE%\parz-key.txt):
type "%USERPROFILE%\parz-key.txt"
pause
exit /b 1

:nokey
echo.
echo No new key was made, see the text above. The old key still works.
pause
exit /b 1
