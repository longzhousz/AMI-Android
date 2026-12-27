@echo off
setlocal
rem Use only the Windows SDK and MSVC already present on the Windows runner.
set "locator=%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe"
if not exist "%locator%" exit /b 2
for /f "usebackq tokens=*" %%i in (`"%locator%" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do set "tools=%%i"
if not defined tools exit /b 3
call "%tools%\VC\Auxiliary\Build\vcvars64.bat" >nul
if errorlevel 1 exit /b 4
if not exist "%~1" mkdir "%~1"
cl /nologo /std:c++20 /W4 /EHsc /permissive- /O2 /guard:cf /MT /LD "%~dp0MediaControls.cpp" /link /INCREMENTAL:NO /DYNAMICBASE /HIGHENTROPYVA /NXCOMPAT /OUT:"%~1\AMIMedia.dll" /IMPLIB:AMIMedia.lib windowsapp.lib runtimeobject.lib user32.lib
exit /b %errorlevel%
