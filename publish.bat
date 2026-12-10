@echo off
chcp 65001 > nul
cd /d "%~dp0"

where git > nul 2>&1 || (echo Git is not installed. & pause & exit /b 1)

if not exist ".git" (
    git init -b main
    git remote add origin https://github.com/as0583210-blip/derech.git
)

rem The GitHub build recipe is kept in ci\ and copied to its place before each upload
if not exist ".github\workflows" mkdir ".github\workflows"
copy /y "ci\release.yml" ".github\workflows\release.yml" > nul

git add -A
git status --short
echo.
set /p MSG=What changed in this version? (Enter = no description):
if "%MSG%"=="" set MSG=Update
git commit -m "%MSG%"
git push -u origin main
if errorlevel 1 (
    echo.
    echo ===== PUSH FAILED - see the message above =====
    pause
    exit /b 1
)
echo.
echo ===== Done. GitHub is building the new version: https://github.com/as0583210-blip/derech/actions =====
pause
