<#
.SYNOPSIS
  Full-stack check: builds and starts the REAL backend on a *_test database, then runs the REAL frontend API client
  (frontend/tests/live/fullstack.live.ts) against it over HTTP, then stops the backend.

.DESCRIPTION
  What it proves that unit tests cannot: the actual running application (security filters, CSRF, sessions, JSON
  serialization, Hibernate against PostgreSQL) works with the actual frontend client code (cookie/CSRF handling, strict
  response mappers, error codes), and that the demo calculation engine agrees with the server on real stored data.

  Safety (the application is started here, so the test-time database guards do not apply; this script enforces them):
    * The database comes from LIFESIMULATOR_TEST_DB_URL (default jdbc:postgresql://localhost:5432/life_simulator_test),
      must match jdbc:postgresql://host[:port]/<name>_test and must not be life_simulator, in any letter case.
    * LIFESIMULATOR_DB_URL is overwritten for the child process, so whatever the session had set is ignored.
    * `SELECT current_database()` is checked before the backend starts, and the backend's own start-up log must report
      exactly the expected JDBC URL, otherwise the run is aborted and the backend killed.
    * The backend listens on a private port (default 18080), not 8080.

.EXAMPLE
  .\scripts\run-fullstack-test.ps1                 # uses life_simulator_test (created/reset first with -ResetDatabase)
  .\scripts\run-fullstack-test.ps1 -ResetDatabase
#>
[CmdletBinding()]
param(
    [int]$Port = 18080,
    [switch]$ResetDatabase,
    [switch]$SkipBuild,
    # Runs ONLY frontend/tests/live/realprovider.live.ts: a conversation with the REAL System AI (OpenRouter, the fixed model),
    # continued through My Custom AI and back. It needs OPENROUTER_API_KEY and LIFESIMULATOR_SECRET_KEY, and it spends about
    # eight requests of the free tier's 50 a day. Without this switch no real provider can be reached by this script.
    [switch]$RealProvider,
    # With -RealProvider: which live file to run (default tests/live/realprovider.live.ts). tests/live/savings.live.ts runs the
    # savings example of docs/AGENT_LIFECYCLE.md end to end (about three to six requests).
    [string]$LiveFile = 'tests/live/realprovider.live.ts'
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repo 'backend'
$frontend = Join-Path $repo 'frontend'
$workDir = Join-Path ([System.IO.Path]::GetTempPath()) 'ls-fullstack'
New-Item -ItemType Directory -Force -Path $workDir | Out-Null
$backendOut = Join-Path $workDir 'backend.out.log'
$backendErr = Join-Path $workDir 'backend.err.log'
$resultFile = Join-Path $workDir 'result.txt'
Remove-Item $backendOut, $backendErr, $resultFile -ErrorAction SilentlyContinue

# --- 1. validate the target database (strict whitelist, same rule as the test guard) ---------------------------------
$url = if ($env:LIFESIMULATOR_TEST_DB_URL) { $env:LIFESIMULATOR_TEST_DB_URL } else { 'jdbc:postgresql://localhost:5432/life_simulator_test' }
if ($url -notmatch '^jdbc:postgresql://[A-Za-z0-9.\-_,:\[\]]+/([A-Za-z0-9_]+_test)(\?[^#]*)?$') {
    throw "REFUSED: '$url' is not of the form jdbc:postgresql://host[:port]/<name>_test"
}
$dbName = $Matches[1]
if ($dbName.ToLowerInvariant() -eq 'life_simulator') { throw "REFUSED: life_simulator is the protected database." }
if ($url -match '(?i)pgdbname') { throw "REFUSED: PGDBNAME override in the URL." }
$dbUser = if ($env:LIFESIMULATOR_TEST_DB_USERNAME) { $env:LIFESIMULATOR_TEST_DB_USERNAME } elseif ($env:LIFESIMULATOR_DB_USERNAME) { $env:LIFESIMULATOR_DB_USERNAME } else { 'postgres' }
$dbPassword = if ($env:LIFESIMULATOR_TEST_DB_PASSWORD) { $env:LIFESIMULATOR_TEST_DB_PASSWORD } else { $env:LIFESIMULATOR_DB_PASSWORD }
Write-Host "==> Target database: $dbName ($url)" -ForegroundColor Cyan

# --- 2. optionally rebuild it, then confirm what the server says we are connected to ---------------------------------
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

# --- 3. build the jar -------------------------------------------------------------------------------------------------
if (-not $SkipBuild) {
    Write-Host '==> Building the backend jar (tests skipped here; run them separately)...' -ForegroundColor Cyan
    Push-Location $backend
    try { cmd /c ".\mvnw.cmd -B -ntp -q -DskipTests package > `"$workDir\build.log`" 2>&1"; if ($LASTEXITCODE -ne 0) { throw "Maven build failed, see $workDir\build.log" } }
    finally { Pop-Location }
}
$jar = Get-ChildItem (Join-Path $backend 'target') -Filter 'life-simulator-*.jar' | Where-Object { $_.Name -notmatch 'plain|sources' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $jar) { throw 'Backend jar not found. Run without -SkipBuild.' }

# --- 4. start the backend on the TEST database (explicitly overriding the application default) -------------------------
$env:LIFESIMULATOR_DB_URL = $url
$env:LIFESIMULATOR_DB_USERNAME = $dbUser
if ($dbPassword) { $env:LIFESIMULATOR_DB_PASSWORD = $dbPassword }
$env:SERVER_PORT = "$Port"
$env:LIFESIMULATOR_SESSION_COOKIE_SECURE = 'false'
if ($RealProvider) {
    # Make the operator's provider settings (user-level variables) visible to the child processes; values are never printed.
    foreach ($n in 'OPENROUTER_API_KEY', 'OPENROUTER_MODEL', 'OPENROUTER_BASE_URL', 'LIFESIMULATOR_SECRET_KEY') {
        if (-not [Environment]::GetEnvironmentVariable($n, 'Process')) {
            $v = [Environment]::GetEnvironmentVariable($n, 'User')
            if ($v) { [Environment]::SetEnvironmentVariable($n, $v, 'Process') }
        }
    }
    if (-not $env:OPENROUTER_API_KEY) { throw 'REFUSED: -RealProvider needs OPENROUTER_API_KEY in the environment.' }
    if (-not $env:LIFESIMULATOR_SECRET_KEY) { throw 'REFUSED: -RealProvider needs LIFESIMULATOR_SECRET_KEY (a custom provider key is stored encrypted).' }
    # The System AI must be exactly the OpenRouter one: nothing that could select another provider is passed on.
    foreach ($n in 'LIFESIMULATOR_AI_PROVIDER', 'LIFESIMULATOR_AI_BASE_URL', 'LIFESIMULATOR_AI_MODEL', 'LIFESIMULATOR_AI_API_KEY', 'GEMINI_API_KEY') {
        [Environment]::SetEnvironmentVariable($n, $null, 'Process')
    }
    $env:LIFESIMULATOR_LIVE_REAL_PROVIDER = '1'
    Write-Host '==> REAL PROVIDER mode: the System AI is the real OpenRouter model (uses part of the free daily quota).' -ForegroundColor Yellow
}
else {
    # The ordinary full-stack check must not be able to reach a real provider or spend any quota.
    foreach ($n in 'OPENROUTER_API_KEY', 'GEMINI_API_KEY', 'LIFESIMULATOR_LIVE_REAL_PROVIDER') {
        [Environment]::SetEnvironmentVariable($n, $null, 'Process')
    }
}
$proc = $null
$exit = 1
try {
    Write-Host "==> Starting backend on port $Port ($($jar.Name))..." -ForegroundColor Cyan
    # Start the real java.exe, not whatever "java" resolves to first on PATH: on Windows that is often Oracle's
    # launcher shim (...\Common Files\Oracle\Java\javapath\java.exe), which starts the JVM as a CHILD process. Stopping
    # the shim would then leave the JVM running, holding the port and the jar file (the next build cannot rename it).
    $javaExe = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { (Get-Command java -ErrorAction Stop).Source }
    $proc = Start-Process -FilePath $javaExe -ArgumentList @('-jar', "`"$($jar.FullName)`"") -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput $backendOut -RedirectStandardError $backendErr

    $healthy = $false
    for ($i = 0; $i -lt 90; $i++) {
        Start-Sleep -Seconds 2
        if ($proc.HasExited) { throw "Backend exited early (code $($proc.ExitCode)); see $backendOut / $backendErr" }
        try { if ((Invoke-RestMethod "http://localhost:$Port/actuator/health" -TimeoutSec 3).status -eq 'UP') { $healthy = $true; break } } catch { }
    }
    if (-not $healthy) { throw "Backend did not become healthy; see $backendOut" }

    # The application itself must report the expected database. Anything else: kill and abort.
    $startup = Get-Content $backendOut -ErrorAction SilentlyContinue | Select-String 'Database JDBC URL \[(.+?)\]' | Select-Object -First 1
    $reported = if ($startup) { $startup.Matches[0].Groups[1].Value } else { '' }
    if ($reported -ne ($url -replace '\?.*$', '')) { throw "ABORTED: the backend reports database '$reported', expected '$url'." }
    Write-Host "==> Backend is up and attached to: $reported" -ForegroundColor Green

    # --- 5. run the real frontend client against it ---------------------------------------------------------------------
    $env:LIVE_API_BASE_URL = "http://localhost:$Port/api/v1"
    Push-Location $frontend
    try {
        $only = if ($RealProvider) { $LiveFile } else { '' }
        if ($RealProvider -and $LiveFile -like '*savings.live.ts') { $env:LIFESIMULATOR_LIVE_SAVINGS = '1' }
        cmd /c "node_modules\.bin\vitest.cmd run --config vitest.live.config.ts $only > `"$workDir\live.log`" 2>&1"
        $exit = $LASTEXITCODE
    }
    finally { Pop-Location }
    Get-Content "$workDir\live.log" | Select-Object -Last 40
}
finally {
    if ($proc -and -not $proc.HasExited) {
        Write-Host '==> Stopping backend...' -ForegroundColor Cyan
        Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
        $null = $proc.WaitForExit(15000)
    }
    # Safety net: if a launcher left a child JVM behind, stop whatever still listens on OUR port, but only when its
    # command line shows it is running this exact jar. Anything else on that port is reported, never killed.
    if ($jar) {
        foreach ($listener in @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)) {
            $owner = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)" -ErrorAction SilentlyContinue
            if ($owner -and $owner.CommandLine -like "*$($jar.FullName)*") {
                Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue
                Start-Sleep -Seconds 2
            }
            else { Write-Warning "Port $Port is still in use by process $($listener.OwningProcess), which is not this backend. Not touched." }
        }
        if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { Write-Warning "Port $Port is still in use after cleanup." }
    }
    "exit=$exit" | Out-File -Encoding ascii $resultFile
}
if ($exit -ne 0) { Write-Host "FAILED (exit $exit). Logs: $workDir" -ForegroundColor Red; exit $exit }
Write-Host 'OK: the real frontend client and the real backend agree.' -ForegroundColor Green
