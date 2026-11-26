<#
.SYNOPSIS
  Headless-browser test of the production frontend in PERSONAL mode: real backend, real database (a *_test one),
  real browser, and a SIMULATED AI provider (a scripted HTTP server inside frontend/tests/browser/personal.mjs).

.DESCRIPTION
  1. Validates that the target database is a *_test database (same whitelist as run-fullstack-test.ps1), optionally
     rebuilds it from database/schema.sql, and confirms with the server which database it is attached to.
  2. Builds the frontend into a temporary directory with a same-origin API base (/api/v1); the repository is untouched.
  3. Builds the backend jar and starts it with the platform AI provider pointed at the simulated provider. The
     operator's real provider settings (GEMINI_API_KEY, LIFESIMULATOR_AI_*) are removed from the child process, so
     NO real AI provider can be contacted by this script.
  4. Runs frontend/tests/browser/personal.mjs, which signs in through the UI and drives the Agent chat, Decision Lab,
     Decisions, Companies & Platforms and AI settings, then deletes its account.
  5. Stops the backend (only the process this script started).

  It never touches the database "life_simulator".

.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\run-browser-personal.ps1 -ResetDatabase
#>
[CmdletBinding()]
param(
    [int]$Port = 18081,
    [int]$FakeLlmPort = 18090,
    [switch]$ResetDatabase,
    [switch]$SkipBuild,
    [string]$Browser
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repo 'backend'
$frontend = Join-Path $repo 'frontend'
$workDir = Join-Path ([System.IO.Path]::GetTempPath()) 'ls-browser-personal'
New-Item -ItemType Directory -Force -Path $workDir | Out-Null
$backendOut = Join-Path $workDir 'backend.out.log'
$backendErr = Join-Path $workDir 'backend.err.log'
Remove-Item $backendOut, $backendErr -ErrorAction SilentlyContinue

# --- browser ------------------------------------------------------------------------------------------------------------
if (-not $Browser) {
    $candidates = @(
        'C:\Program Files\Google\Chrome\Application\chrome.exe',
        'C:\Program Files (x86)\Google\Chrome\Application\chrome.exe',
        'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
        'C:\Program Files\Microsoft\Edge\Application\msedge.exe')
    $Browser = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
}
if (-not $Browser -or -not (Test-Path $Browser)) { throw 'Chrome or Edge was not found. Pass -Browser <path>.' }

foreach ($p in @($Port, $FakeLlmPort)) {
    if (Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue) { throw "Port $p is already in use. Choose another with -Port / -FakeLlmPort." }
}

# --- 1. the database: *_test only ---------------------------------------------------------------------------------------
$url = if ($env:LIFESIMULATOR_TEST_DB_URL) { $env:LIFESIMULATOR_TEST_DB_URL } else { 'jdbc:postgresql://localhost:5432/life_simulator_test' }
if ($url -notmatch '^jdbc:postgresql://[A-Za-z0-9.\-_,:\[\]]+/([A-Za-z0-9_]+_test)(\?[^#]*)?$') { throw "REFUSED: '$url' is not of the form jdbc:postgresql://host[:port]/<name>_test" }
$dbName = $Matches[1]
if ($dbName.ToLowerInvariant() -eq 'life_simulator') { throw 'REFUSED: life_simulator is the protected database.' }
if ($url -match '(?i)pgdbname') { throw 'REFUSED: PGDBNAME override in the URL.' }
$dbUser = if ($env:LIFESIMULATOR_TEST_DB_USERNAME) { $env:LIFESIMULATOR_TEST_DB_USERNAME } elseif ($env:LIFESIMULATOR_DB_USERNAME) { $env:LIFESIMULATOR_DB_USERNAME } else { 'postgres' }
$dbPassword = if ($env:LIFESIMULATOR_TEST_DB_PASSWORD) { $env:LIFESIMULATOR_TEST_DB_PASSWORD } else { $env:LIFESIMULATOR_DB_PASSWORD }
Write-Host "==> Target database: $dbName ($url)" -ForegroundColor Cyan
if ($ResetDatabase) {
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'reset-test-database.ps1') -Database $dbName
    if ($LASTEXITCODE -ne 0) { throw 'reset-test-database.ps1 failed.' }
}
$psql = (Get-Command psql -ErrorAction SilentlyContinue).Source
if (-not $psql) { $psql = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin\psql.exe' -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName }
if (-not $psql) { throw 'psql was not found.' }
if ($dbPassword) { $env:PGPASSWORD = $dbPassword }
$hostName = if ($url -match '//([^/:,]+)') { $Matches[1] } else { 'localhost' }
$actual = (& $psql -h $hostName -U $dbUser -d $dbName -X -q -t -A -c 'select current_database()' 2>&1 | ForEach-Object { "$_" }) -join ''
if ($actual.Trim() -ne $dbName) { throw "ABORTED: the server reports '$actual', expected '$dbName'." }

# --- 2. frontend bundle (same-origin API) ----------------------------------------------------------------------------------
$dist = Join-Path ([System.IO.Path]::GetTempPath()) ('ls-personal-dist-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
Push-Location $frontend
try {
    Write-Host "==> Building the production bundle into $dist" -ForegroundColor Cyan
    $env:VITE_LIFE_SIMULATOR_API_BASE_URL = '/api/v1'
    cmd /c "node_modules\.bin\vite.cmd build --outDir `"$dist`" --emptyOutDir > `"$workDir\frontend-build.log`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Frontend build failed, see $workDir\frontend-build.log" }
    Remove-Item Env:\VITE_LIFE_SIMULATOR_API_BASE_URL -ErrorAction SilentlyContinue
}
finally { Pop-Location }

# --- 3. backend jar --------------------------------------------------------------------------------------------------------
if (-not $SkipBuild) {
    Write-Host '==> Building the backend jar (tests skipped here; run them separately)...' -ForegroundColor Cyan
    Push-Location $backend
    try { cmd /c ".\mvnw.cmd -B -ntp -q -DskipTests package > `"$workDir\build.log`" 2>&1"; if ($LASTEXITCODE -ne 0) { throw "Maven build failed, see $workDir\build.log" } }
    finally { Pop-Location }
}
$jar = Get-ChildItem (Join-Path $backend 'target') -Filter 'life-simulator-*.jar' | Where-Object { $_.Name -notmatch 'plain|sources' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $jar) { throw 'Backend jar not found. Run without -SkipBuild.' }

# --- 4. start the backend: test database, SIMULATED provider, no real provider settings ---------------------------------
$email = "browser-$([guid]::NewGuid().ToString('N').Substring(0, 12))@example.test"
$env:LIFESIMULATOR_DB_URL = $url
$env:LIFESIMULATOR_DB_USERNAME = $dbUser
if ($dbPassword) { $env:LIFESIMULATOR_DB_PASSWORD = $dbPassword }
$env:SERVER_PORT = "$Port"
$env:LIFESIMULATOR_SESSION_COOKIE_SECURE = 'false'
Remove-Item Env:\GEMINI_API_KEY -ErrorAction SilentlyContinue
$env:LIFESIMULATOR_AI_PROVIDER = 'lm-studio'
$env:LIFESIMULATOR_AI_BASE_URL = "http://127.0.0.1:$FakeLlmPort/v1"
$env:LIFESIMULATOR_AI_MODEL = 'fake-model'
$env:LIFESIMULATOR_AI_API_KEY = ''
$env:LIFESIMULATOR_AI_ALLOW_LOCAL_URLS = 'true'
$env:LIFESIMULATOR_AI_ADMIN_EMAILS = $email
$keyBytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($keyBytes)
$env:LIFESIMULATOR_SECRET_KEY = [Convert]::ToBase64String($keyBytes)
$proc = $null
$exit = 1
try {
    Write-Host "==> Starting backend on port $Port ($($jar.Name)) with the simulated AI provider on port $FakeLlmPort..." -ForegroundColor Cyan
    $javaExe = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { (Get-Command java -ErrorAction Stop).Source }
    $proc = Start-Process -FilePath $javaExe -ArgumentList @('-jar', "`"$($jar.FullName)`"") -PassThru -WindowStyle Hidden -RedirectStandardOutput $backendOut -RedirectStandardError $backendErr
    $healthy = $false
    for ($i = 0; $i -lt 90; $i++) {
        Start-Sleep -Seconds 2
        if ($proc.HasExited) { throw "Backend exited early (code $($proc.ExitCode)); see $backendOut / $backendErr" }
        try { if ((Invoke-RestMethod "http://localhost:$Port/actuator/health" -TimeoutSec 3).status -eq 'UP') { $healthy = $true; break } } catch { }
    }
    if (-not $healthy) { throw "Backend did not become healthy; see $backendOut" }
    $startup = Get-Content $backendOut -ErrorAction SilentlyContinue | Select-String 'Database JDBC URL \[(.+?)\]' | Select-Object -First 1
    $reported = if ($startup) { $startup.Matches[0].Groups[1].Value } else { '' }
    if ($reported -ne ($url -replace '\?.*$', '')) { throw "ABORTED: the backend reports database '$reported', expected '$url'." }
    Write-Host "==> Backend is up and attached to: $reported" -ForegroundColor Green

    # --- 5. the browser test --------------------------------------------------------------------------------------------
    $env:BROWSER_TEST_EMAIL = $email
    Push-Location $frontend
    try {
        & node tests\browser\personal.mjs $dist $Browser "http://localhost:$Port" $FakeLlmPort
        $exit = $LASTEXITCODE
    }
    finally { Pop-Location }
}
finally {
    if ($proc -and -not $proc.HasExited) {
        Write-Host '==> Stopping backend...' -ForegroundColor Cyan
        Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
        $null = $proc.WaitForExit(15000)
    }
    foreach ($listener in @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)) {
        $owner = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)" -ErrorAction SilentlyContinue
        if ($owner -and $jar -and $owner.CommandLine -like "*$($jar.FullName)*") { Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue; Start-Sleep -Seconds 2 }
        else { Write-Warning "Port $Port is still in use by process $($listener.OwningProcess), which is not this backend. Not touched." }
    }
    if ((Split-Path $dist -Leaf) -like 'ls-personal-dist-*' -and (Test-Path $dist)) { Remove-Item $dist -Recurse -Force -ErrorAction SilentlyContinue }
}
if ($exit -ne 0) { Write-Host "FAILED (exit $exit). Backend log: $backendOut" -ForegroundColor Red; exit $exit }
Write-Host 'OK: a real browser drove the real backend with a simulated AI provider.' -ForegroundColor Green
