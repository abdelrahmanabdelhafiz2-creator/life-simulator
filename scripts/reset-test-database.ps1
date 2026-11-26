<#
.SYNOPSIS
  Drops and recreates a TEST database from database/schema.sql, or truncates test data with -CleanOnly.

.DESCRIPTION
  Safety rules (all enforced before any SQL runs):
    * The database name must match ^[A-Za-z0-9_]+_test$ . Anything else is refused.
    * The protected application database "life_simulator" is refused explicitly, in any letter case.
    * Credentials come from the environment (LIFESIMULATOR_TEST_DB_PASSWORD, else LIFESIMULATOR_DB_PASSWORD).
      The password is never printed and is only placed in this process's environment.
    * After the database connection is opened, the script asks the server for current_database() and aborts if the
      session is not attached to the requested test database.
    * Every psql call is checked; the script stops on the first failure.

.PARAMETER CleanOnly
  When specified, truncates all table data with CASCADE and RESTART IDENTITY without dropping the database or schema.

.EXAMPLE
  .\scripts\reset-test-database.ps1                       # recreates life_simulator_test
  .\scripts\reset-test-database.ps1 -CleanOnly            # fast cleanup of data without dropping schema
  .\scripts\reset-test-database.ps1 -Database ci_test     # any other *_test database
#>
[CmdletBinding()]
param(
    [string]$Database = 'life_simulator_test',
    [string]$HostName = 'localhost',
    [int]$Port = 5432,
    [string]$Username = $(if ($env:LIFESIMULATOR_DB_USERNAME) { $env:LIFESIMULATOR_DB_USERNAME } else { 'postgres' }),
    [switch]$CleanOnly
)

$ErrorActionPreference = 'Stop'

# --- 1. Validate the target before touching anything --------------------------------------------------------
if ($Database.Trim().Trim('"').ToLowerInvariant() -eq 'life_simulator') {
    throw "REFUSED: 'life_simulator' is the protected application database."
}
if ($Database -notmatch '^[A-Za-z0-9_]+_test$') {
    throw "REFUSED: '$Database' is not a test database. The name must match ^[A-Za-z0-9_]+_test$ (for example life_simulator_test)."
}

# --- 2. Locate psql and credentials -------------------------------------------------------------------------
$psql = (Get-Command psql -ErrorAction SilentlyContinue).Source
if (-not $psql) {
    $psql = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin\psql.exe' -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $psql) { throw 'psql was not found. Add the PostgreSQL bin directory to PATH.' }

$password = if ($env:LIFESIMULATOR_TEST_DB_PASSWORD) { $env:LIFESIMULATOR_TEST_DB_PASSWORD } else { $env:LIFESIMULATOR_DB_PASSWORD }
if ($password) { $env:PGPASSWORD = $password }

$repoRoot = Split-Path -Parent $PSScriptRoot
$schemaFile = Join-Path $repoRoot 'database\schema.sql'
if (-not (Test-Path -LiteralPath $schemaFile)) { throw "Schema file not found: $schemaFile" }

function Invoke-Psql {
    param([string]$Db, [string[]]$Arguments)
    # psql prints harmless NOTICEs on stderr (for example "database ... does not exist, skipping"); with
    # ErrorActionPreference=Stop they would abort the script, so success is decided by the exit code alone.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $output = & $psql -h $HostName -p $Port -U $Username -d $Db -v ON_ERROR_STOP=1 -X -q -t -A @Arguments 2>&1
    $code = $LASTEXITCODE
    $ErrorActionPreference = $previous
    if ($code -ne 0) { throw "psql failed on database '$Db' (exit $code): $(($output | ForEach-Object { "$_" }) -join ' ')" }
    return (($output | Where-Object { $_ -isnot [System.Management.Automation.ErrorRecord] } | ForEach-Object { "$_" }) -join "`n").Trim()
}

Write-Host "==> Target: $Database on ${HostName}:${Port} as $Username (test database only)" -ForegroundColor Cyan

if ($CleanOnly) {
    # Independent verification of where we are connected
    $actual = Invoke-Psql -Db $Database -Arguments @('-c', 'SELECT current_database()')
    if ($actual -ne $Database -or $actual.ToLowerInvariant() -eq 'life_simulator') {
        throw "ABORTED: connected to '$actual', expected '$Database'."
    }
    $truncateCmd = Invoke-Psql -Db $Database -Arguments @('-c', "SELECT 'TRUNCATE TABLE ' || string_agg(quote_ident(tablename), ', ') || ' RESTART IDENTITY CASCADE;' FROM pg_tables WHERE schemaname = 'public';")
    if ($truncateCmd -and $truncateCmd.StartsWith('TRUNCATE TABLE')) {
        Invoke-Psql -Db $Database -Arguments @('-c', $truncateCmd) | Out-Null
        $tables = Invoke-Psql -Db $Database -Arguments @('-c', "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'")
        Write-Host "==> Cleaned test data across $tables tables in $Database (schema preserved)." -ForegroundColor Green
    } else {
        Write-Host "==> No tables found to clean in $Database." -ForegroundColor Yellow
    }
    return
}

# --- 3. Recreate from the maintenance database --------------------------------------------------------------
Invoke-Psql -Db 'postgres' -Arguments @('-c', "DROP DATABASE IF EXISTS `"$Database`" WITH (FORCE)") | Out-Null
Invoke-Psql -Db 'postgres' -Arguments @('-c', "CREATE DATABASE `"$Database`"") | Out-Null

# --- 4. Independent verification of where we are connected --------------------------------------------------
$actual = Invoke-Psql -Db $Database -Arguments @('-c', 'SELECT current_database()')
if ($actual -ne $Database -or $actual.ToLowerInvariant() -eq 'life_simulator') {
    throw "ABORTED: connected to '$actual', expected '$Database'."
}

# --- 5. Apply the authoritative schema ----------------------------------------------------------------------
Invoke-Psql -Db $Database -Arguments @('-f', $schemaFile) | Out-Null
$tables = Invoke-Psql -Db $Database -Arguments @('-c', "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'")
Write-Host "==> $Database recreated from database/schema.sql ($tables tables)." -ForegroundColor Green
