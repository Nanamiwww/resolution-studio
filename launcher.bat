@echo off
setlocal EnableExtensions DisableDelayedExpansion
rem ==========================================================================
rem  Resolution Studio launcher 1.1.1
rem  Finds a Java runtime (8 or newer), remembers it in java-path.cfg and
rem  starts Resolution-Studio.jar. Saved in GBK + CRLF so that the Chinese
rem  messages display correctly in a Chinese Windows console.
rem ==========================================================================
title Resolution Studio
set "APPDIR=%~dp0"
set "JAR=%APPDIR%Resolution-Studio.jar"
set "CFG=%APPDIR%java-path.cfg"
set "BEST="
set "BEST_SCORE=-1"
set "BEST_VER="

if not exist "%JAR%" goto :nojar

rem --- 1. the Java remembered from an earlier start (java-path.cfg) --------
set "CFGJ="
if exist "%CFG%" for /f "usebackq delims=" %%P in ("%CFG%") do if not defined CFGJ set "CFGJ=%%~P"
if defined CFGJ if exist "%CFGJ%" (
  set "BEST=%CFGJ%"
  goto :launch
)

rem --- 2. a portable "jre" folder next to this file ------------------------
if exist "%APPDIR%jre\bin\javaw.exe" (
  set "BEST=%APPDIR%jre\bin\javaw.exe"
  goto :save
)

echo(
echo   正在查找 Java 运行环境，请稍候……

rem --- 3. JAVA_HOME and javaw.exe on PATH ----------------------------------
if defined JAVA_HOME call :consider "%JAVA_HOME%\bin\javaw.exe"
for %%J in (javaw.exe) do if not "%%~$PATH:J"=="" call :consider "%%~$PATH:J"

rem --- 4. Java installations registered in the Windows registry ------------
for %%K in ("HKLM\SOFTWARE\JavaSoft" "HKLM\SOFTWARE\WOW6432Node\JavaSoft" "HKCU\SOFTWARE\JavaSoft") do (
  for /f "tokens=2,*" %%A in ('reg query "%%~K" /s /v JavaHome 2^>nul ^| findstr /c:"REG_SZ"') do call :consider "%%~B\bin\javaw.exe"
)
for %%K in ("HKLM\SOFTWARE\Eclipse Adoptium" "HKLM\SOFTWARE\Eclipse Foundation" "HKLM\SOFTWARE\Microsoft\JDK" "HKLM\SOFTWARE\Semeru") do (
  for /f "tokens=2,*" %%A in ('reg query "%%~K" /s /v Path 2^>nul ^| findstr /c:"REG_SZ"') do call :consider "%%~B\bin\javaw.exe"
)
for %%K in ("HKLM\SOFTWARE\Azul Systems" "HKLM\SOFTWARE\BellSoft") do (
  for /f "tokens=2,*" %%A in ('reg query "%%~K" /s /v InstallationPath 2^>nul ^| findstr /c:"REG_SZ"') do call :consider "%%~B\bin\javaw.exe"
)

rem --- 5. usual install folders (JDK/JRE vendors, IDEs that bundle a JBR) --
for %%B in ("%ProgramFiles%" "%ProgramW6432%" "%ProgramFiles(x86)%" "%LOCALAPPDATA%\Programs") do (
  for %%V in ("Java" "Eclipse Adoptium" "Eclipse Foundation" "Microsoft" "Zulu" "BellSoft" "Amazon Corretto" "AdoptOpenJDK" "OpenJDK" "Semeru" "RedHat" "JetBrains" "Android") do (
    if exist "%%~B\%%~V\" for /d %%D in ("%%~B\%%~V\*") do call :jdkdir "%%~D"
  )
)
for /d %%D in ("%USERPROFILE%\.jdks\*" "%USERPROFILE%\scoop\apps\*") do call :jdkdir "%%~D"
if defined BEST goto :save

rem --- 6. the Java that comes with ImageJ or Fiji (also one folder deeper) -
for %%B in ("%APPDIR%." "%APPDIR%.." "%USERPROFILE%" "%USERPROFILE%\Desktop" "%USERPROFILE%\Downloads" "%USERPROFILE%\Documents" "%OneDrive%" "%OneDrive%\Desktop" "%OneDrive%\Documents" "%PUBLIC%\Desktop" "%ProgramFiles%" "%ProgramFiles(x86)%" "%LOCALAPPDATA%\Programs" "C:" "D:" "E:" "F:") do (
  if not "%%~B"=="" if exist "%%~B\" (
    call :bundles "%%~B"
    for /d %%S in ("%%~B\*") do call :bundles "%%~S"
  )
)
if defined BEST goto :save

rem --- 7. last resort: search the whole Desktop / Downloads / Documents -----
echo   仍在查找（第一次运行可能需要几十秒）……
for %%B in ("%APPDIR%.." "%USERPROFILE%\Desktop" "%USERPROFILE%\Downloads" "%USERPROFILE%\Documents" "%OneDrive%\Desktop" "%OneDrive%\Documents") do (
  if not "%%~B"=="" if exist "%%~B\" for /f "delims=" %%F in ('where /r "%%~B" javaw.exe 2^>nul') do call :consider "%%F"
)
if defined BEST goto :save
goto :notfound

rem ==========================================================================
:save
2>nul >"%CFG%" echo(%BEST%
:launch
ver >nul
start "" "%BEST%" -Dfile.encoding=UTF-8 -jar "%JAR%" %*
if errorlevel 1 goto :startfail
exit /b 0

rem ==========================================================================
:notfound
cls
echo(
echo   ※ 没有找到可用的 Java（需要 Java 8 或更高版本）。
echo(
echo   办法一：电脑上有 ImageJ、Fiji 或其他带 Java 的程序时，
echo           把它的文件夹，或者其中的 javaw.exe
echo           （例如 ImageJ\jre\bin\javaw.exe）拖进这个窗口，再按回车。
echo(
echo   办法二：安装 Java。直接按回车会打开 Adoptium 官网，点「下载 Temurin」，
echo           运行下载的 .msi 安装包，装好后重新双击启动即可。
echo(
set "PICK="
set /p "PICK=  请拖入文件夹或 javaw.exe（直接回车 = 打开下载页）： "
if not defined PICK goto :download
set "PICK=%PICK:"=%"
call :pick "%PICK%"
if defined BEST goto :save
echo(
echo   这个位置没有找到能用的 javaw.exe，请换一个位置再试。
echo(
pause
goto :notfound

:download
if not defined RS_NO_BROWSER start "" "https://adoptium.net/zh-CN/"
echo(
echo   已在浏览器中打开下载页面。装好 Java 后，重新双击「启动 Resolution Studio」即可。
echo(
pause
exit /b 1

:nojar
echo(
echo   ※ 找不到 Resolution-Studio.jar。
echo(
echo   请先把下载的压缩包「全部解压」到一个文件夹，
echo   再双击解压出来的「启动 Resolution Studio」。
echo   在压缩包里直接双击是无法运行的。
echo(
pause
exit /b 1

:startfail
echo(
echo   ※ 无法启动 Java：%BEST%
echo   请删除本文件夹中的 java-path.cfg 后重新启动。
echo(
pause
exit /b 1

rem ==========================================================================
rem  :consider "x\javaw.exe" - keeps the best candidate in BEST
rem  higher Java version first, 64-bit preferred, Java 7 and older ignored
:consider
if not exist "%~1" goto :eof
if /i not "%~nx1"=="javaw.exe" goto :eof
set "C_EXE=%~f1"
set "C_VER="
set "C_ARCH="
set "C_REL=%~dp1..\release"
if not exist "%C_REL%" set "C_REL=%~dp1..\..\release"
if exist "%C_REL%" for /f "usebackq tokens=1,* delims==" %%a in ("%C_REL%") do (
  if /i "%%a"=="JAVA_VERSION" set "C_VER=%%~b"
  if /i "%%a"=="OS_ARCH" set "C_ARCH=%%~b"
)
set "C_MAJOR=0"
if defined C_VER for /f "tokens=1,2 delims=._-+" %%x in ("%C_VER%") do (
  if "%%x"=="1" (set "C_MAJOR=%%y") else set "C_MAJOR=%%x"
)
set /a "C_MAJOR=C_MAJOR+0" >nul 2>&1
if %C_MAJOR% GTR 0 if %C_MAJOR% LSS 8 goto :eof
set /a "C_SCORE=C_MAJOR*2" >nul 2>&1
if /i "%C_ARCH%"=="amd64" set /a "C_SCORE+=1" >nul
if /i "%C_ARCH%"=="x86_64" set /a "C_SCORE+=1" >nul
if /i "%C_ARCH%"=="aarch64" set /a "C_SCORE+=1" >nul
if %C_SCORE% GTR %BEST_SCORE% (
  set "BEST=%C_EXE%"
  set "BEST_SCORE=%C_SCORE%"
  set "BEST_VER=%C_VER%"
)
goto :eof

rem  :jdkdir "folder" - a JDK/JRE home, or an application folder with one inside
:jdkdir
call :consider "%~1\bin\javaw.exe"
call :consider "%~1\jre\bin\javaw.exe"
call :consider "%~1\jbr\bin\javaw.exe"
call :consider "%~1\current\bin\javaw.exe"
goto :eof

rem  :bundles "folder" - ImageJ / Fiji in this folder or directly inside it
:bundles
if not exist "%~1\" goto :eof
call :ijdir "%~1"
for %%N in ("ImageJ" "ImageJ.app" "ImageJ2" "ImageJ2.app" "Fiji.app" "Fiji" "fiji-win64\Fiji.app" "fiji-windows-x64\Fiji.app" "fiji-windows-x64\Fiji") do (
  if exist "%~1\%%~N\" call :ijdir "%~1\%%~N"
)
goto :eof

:ijdir
call :consider "%~1\jre\bin\javaw.exe"
if exist "%~1\java\" for /d %%P in ("%~1\java\*") do for /d %%J in ("%%~P\*") do call :jdkdir "%%~J"
goto :eof

rem  :pick "what the user dragged in" - javaw.exe / java.exe, ImageJ.exe or a folder
:pick
set "P=%~1"
if exist "%P%\" (
  call :bundles "%P%"
  call :jdkdir "%P%"
  call :consider "%P%\javaw.exe"
  goto :eof
)
if /i "%~nx1"=="java.exe" call :consider "%~dp1javaw.exe"
call :consider "%P%"
if not defined BEST call :bundles "%~dp1."
if not defined BEST call :jdkdir "%~dp1.."
goto :eof
