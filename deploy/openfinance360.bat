@echo off
rem ---------------------------------------------------------------------------
rem OpenFinance360 - install and start on a Windows PC (double-click it).
rem
rem   openfinance360.bat          check/install Docker Desktop, start the stack, open the app
rem   openfinance360.bat rebuild  same, but rebuild the images from this source tree first
rem   openfinance360.bat stop     stop the containers (data is kept)
rem   openfinance360.bat logs     follow the backend log (Ctrl+C to quit)
rem
rem Data lives in the Docker volume "openfinance360_db-data". This script never
rem deletes volumes: it only uses "docker compose up", "build", "pull" and "stop".
rem See deploy/INSTALL.md, section "Windows PC".
rem ---------------------------------------------------------------------------
setlocal EnableExtensions EnableDelayedExpansion
title OpenFinance360
cd /d "%~dp0"

set "ACTION=%~1"
if /i "%ACTION%"=="" set "ACTION=start"
set "DOCKER_DESKTOP=%ProgramFiles%\Docker\Docker\Docker Desktop.exe"
set "DOCKER_BIN=%ProgramFiles%\Docker\Docker\resources\bin"

echo.
echo  OpenFinance360
echo  ==============
echo.

rem --- 1. Docker Desktop ------------------------------------------------------
call :find_docker
if errorlevel 1 (
    echo [..] Docker Desktop is not installed. Installing it with winget...
    where winget >nul 2>&1
    if errorlevel 1 (
        echo [!!] winget is missing. Install "App Installer" from the Microsoft Store,
        echo      or install Docker Desktop by hand, then run this script again.
        start "" "https://www.docker.com/products/docker-desktop/"
        goto :fail
    )
    winget install --id Docker.DockerDesktop -e --accept-package-agreements --accept-source-agreements
    call :find_docker
    if errorlevel 1 (
        echo [!!] Docker Desktop installation did not complete.
        goto :fail
    )
    echo [ok] Docker Desktop installed. Windows may ask you to restart:
    echo      if Docker does not start below, restart Windows and run this script again.
)
echo [ok] Docker found.

rem WSL 2 is the engine Docker Desktop uses.
wsl --version >nul 2>&1
if errorlevel 1 (
    echo [..] WSL 2 seems missing. Installing it ^(administrator rights asked^)...
    powershell -NoProfile -Command "Start-Process wsl -ArgumentList '--install','--no-distribution' -Verb RunAs -Wait"
    echo      If Docker does not start below, restart Windows and run this script again.
)

if /i "%ACTION%"=="stop" goto :stop
if /i "%ACTION%"=="logs" goto :logs

rem --- 2. Docker engine -------------------------------------------------------
docker info >nul 2>&1
if not errorlevel 1 goto :engine_ok
echo [..] Starting Docker Desktop ^(the first time, accept its terms in its window^)...
if exist "%DOCKER_DESKTOP%" start "" "%DOCKER_DESKTOP%"
set /a TRIES=0
:wait_engine
timeout /t 5 /nobreak >nul
docker info >nul 2>&1
if not errorlevel 1 goto :engine_ok
set /a TRIES+=1
if %TRIES% lss 60 goto :wait_engine
echo [!!] The Docker engine did not start within 5 minutes.
echo      Open Docker Desktop, wait for "Engine running", then run this script again.
echo      Right after installing Docker or WSL, restart Windows first.
goto :fail
:engine_ok
echo [ok] Docker engine running.

docker compose version >nul 2>&1
if errorlevel 1 (
    echo [!!] "docker compose" is missing: update Docker Desktop.
    goto :fail
)

rem --- 3. Configuration (.env) -----------------------------------------------
if not exist ".env" (
    echo [..] No deploy\.env yet: creating one for this PC.
    call :create_env
    if errorlevel 1 goto :fail
) else (
    echo [ok] Using the existing deploy\.env.
)

rem --- 4. Images ---------------------------------------------------------------
if /i "%ACTION%"=="rebuild" goto :build
echo [..] Downloading the images...
docker compose pull --quiet >nul 2>&1
if not errorlevel 1 goto :images_ok
rem The registry refused (private images or offline): use local images, build if missing.
set "NEED_BUILD="
for /f "usebackq delims=" %%I in (`docker compose config --images 2^>nul`) do (
    docker image inspect "%%I" >nul 2>&1 || set "NEED_BUILD=1"
)
if not defined NEED_BUILD (
    echo [ok] Registry not reachable: using the images already on this PC.
    goto :images_ok
)
:build
echo [..] Building the images from the source code ^(10 minutes the first time^)...
docker compose build
if errorlevel 1 (
    echo [!!] Build failed. See the messages above.
    goto :fail
)
:images_ok

rem --- 5. Start -----------------------------------------------------------------
echo [..] Starting OpenFinance360 ^(the backend takes about a minute^)...
docker compose up -d --wait
if errorlevel 1 (
    echo [!!] The stack did not start. Backend log:
    docker compose logs --tail 40 backend
    goto :fail
)

rem --- 6. Open the browser ----------------------------------------------------
set "APP_URL="
for /f "usebackq tokens=1,* delims==" %%A in (".env") do (
    if /i "%%A"=="PUBLIC_URL" set "APP_URL=%%B"
)
if not defined APP_URL set "APP_URL=http://localhost:8080"
set /a TRIES=0
:wait_http
curl.exe -s -o nul "%APP_URL%" >nul 2>&1
if not errorlevel 1 goto :open
set /a TRIES+=1
if !TRIES! lss 30 (
    timeout /t 2 /nobreak >nul
    goto :wait_http
)
:open
echo [ok] OpenFinance360 is running: %APP_URL%
start "" "%APP_URL%"
echo.
echo  Stop it with "openfinance360.bat stop". It restarts by itself with Docker Desktop.
goto :end

:stop
echo [..] Stopping OpenFinance360 ^(data is kept^)...
docker compose stop
goto :end

:logs
docker compose logs -f --tail 100 backend
goto :end

rem --- helpers ------------------------------------------------------------------
:find_docker
where docker >nul 2>&1 && exit /b 0
if exist "%DOCKER_BIN%\docker.exe" (
    set "PATH=%DOCKER_BIN%;%PATH%"
    exit /b 0
)
exit /b 1

:create_env
if not exist ".env.example" (
    echo [!!] deploy\.env.example is missing.
    exit /b 1
)
set "ADMIN_EMAIL="
set /p "ADMIN_EMAIL=     Your e-mail (server administrator, used to sign in): "
if not defined ADMIN_EMAIL (
    echo [!!] An e-mail is required.
    exit /b 1
)
rem Local PC: plain http on localhost only, e-mail sign-in without an OAuth provider.
rem The port is bound to 127.0.0.1, so other machines on the network cannot reach it.
set "OF360_ADMIN=%ADMIN_EMAIL%"
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$r = [Security.Cryptography.RandomNumberGenerator]::Create();" ^
  "function S([int]$n){ $b = New-Object byte[] $n; $r.GetBytes($b); [Convert]::ToBase64String($b) };" ^
  "$v = @{ PUBLIC_URL='http://localhost:8080'; HTTP_PORT='127.0.0.1:8080'; DB_PASSWORD=((S 24) -replace '[+/=]',''); SERVER_ADMIN_EMAILS=$env:OF360_ADMIN; JWT_SECRET=(S 48); ENCRYPTION_KEY=(S 48); COOKIE_SECURE='false'; DEV_LOGIN_ENABLED='true' };" ^
  "$lines = Get-Content '.env.example' | ForEach-Object { if ($_ -match '^([A-Z_]+)=' -and $v.ContainsKey($Matches[1])) { $Matches[1] + '=' + $v[$Matches[1]] } else { $_ } };" ^
  "[IO.File]::WriteAllLines((Join-Path (Get-Location) '.env'), $lines)"
if errorlevel 1 (
    echo [!!] Could not write deploy\.env.
    exit /b 1
)
echo [ok] deploy\.env created ^(local use: http://localhost:8080, e-mail sign-in^).
echo      Keep this file: it holds the database password and the encryption key.
exit /b 0

:fail
echo.
pause
endlocal
exit /b 1

:end
echo.
pause
endlocal
exit /b 0
