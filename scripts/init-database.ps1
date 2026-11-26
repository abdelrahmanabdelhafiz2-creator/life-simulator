<#
.SYNOPSIS
  Creates or upgrades the Life Simulator PostgreSQL database.

.DESCRIPTION
  * New database  : creates it and applies database/schema.sql, which already contains every table and index.
                    Migrations are NOT applied afterwards (schema.sql is the full, current schema).
  * Existing database (or -UpgradeOnly): applies every file in database/migrations in name order. All are safe to run
                    on a database that already has their changes.
  * Every psql call is checked; the script stops on the first failure instead of reporting success.
  * The password is taken from LIFESIMULATOR_DB_PASSWORD (never printed).

  -Database has NO default. This script changes the schema of the database you name, so the name must be given
  explicitly and is printed before anything happens. Use a *_test name (for example life_simulator_test) for
  experiments, or the dedicated scripts/reset-test-database.ps1 to rebuild a test database from scratch.

.EXAMPLE
  .\scripts\init-database.ps1 -Database life_simulator_test              # a test database
  .\scripts\init-database.ps1 -Database <your_database> -UpgradeOnly     # only apply migrations to an existing one
#>
[CmdletBinding()]
param(
    [string]$Database,
    [string]$Username = $(if ($env:LIFESIMULATOR_DB_USERNAME) { $env:LIFESIMULATOR_DB_USERNAME } else { "postgres" }),
    [string]$HostName = "localhost",
    [int]$Port = 5432,
    [switch]$UpgradeOnly
)

$ErrorActionPreference = "Stop"

if (-not $Database) {
    throw "REFUSED: -Database is required. There is deliberately no default, because this script changes a database's schema. Example: .\scripts\init-database.ps1 -Database life_simulator_test"
}
if ($Database -notmatch '^[A-Za-z0-9_]+$') {
    throw "Invalid database name '$Database'. Use letters, digits and underscores only."
}

$psql = (Get-Command psql -ErrorAction SilentlyContinue).Source
if (-not $psql) {
    $psql = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin\psql.exe' -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $psql) {
    throw "psql was not found. Install PostgreSQL 15+ and add its bin directory to PATH."
}

if ($env:LIFESIMULATOR_DB_PASSWORD) { $env:PGPASSWORD = $env:LIFESIMULATOR_DB_PASSWORD }

$RepoRoot = Split-Path -Parent $PSScriptRoot
$SchemaFile = Join-Path $RepoRoot "database\schema.sql"
# Every numbered migration, in order. Each one is idempotent, so re-running them on an up-to-date database is harmless.
$Migrations = @(Get-ChildItem (Join-Path $RepoRoot "database\migrations") -Filter "*.sql" | Sort-Object Name | ForEach-Object { $_.FullName })
$ExpectedTables = "32"
foreach ($file in @($SchemaFile) + $Migrations) {
    if (-not (Test-Path -LiteralPath $file)) { throw "Missing file: $file" }
}

function Invoke-Psql {
    param([string]$Db, [string[]]$Arguments)
    # psql prints harmless NOTICEs on stderr; success is decided by the exit code alone.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $output = & $psql -h $HostName -p $Port -U $Username -d $Db -v ON_ERROR_STOP=1 -X -q -t -A @Arguments 2>&1
    $code = $LASTEXITCODE
    $ErrorActionPreference = $previous
    if ($code -ne 0) {
        throw "psql failed on database '$Db' (exit $code): $(($output | ForEach-Object { "$_" }) -join ' ')"
    }
    return (($output | Where-Object { $_ -isnot [System.Management.Automation.ErrorRecord] } | ForEach-Object { "$_" }) -join "`n").Trim()
}

Write-Host "==> Target PostgreSQL database: $Database on ${HostName}:${Port} (user: $Username)" -ForegroundColor Cyan

$exists = Invoke-Psql -Db "postgres" -Arguments @("-c", "SELECT 1 FROM pg_database WHERE datname = '$Database'")
$isNew = ($exists -ne "1")

if ($isNew -and $UpgradeOnly) {
    throw "Database '$Database' does not exist, so there is nothing to upgrade. Run without -UpgradeOnly."
}

if ($isNew) {
    Write-Host "==> Creating database '$Database'..." -ForegroundColor Yellow
    Invoke-Psql -Db "postgres" -Arguments @("-c", "CREATE DATABASE `"$Database`"") | Out-Null
    Write-Host "==> Applying database/schema.sql (full current schema)..." -ForegroundColor Green
    Invoke-Psql -Db $Database -Arguments @("-f", $SchemaFile) | Out-Null
}
else {
    Write-Host "==> Database '$Database' already exists. schema.sql is not re-run; applying every migration in database/migrations (idempotent)." -ForegroundColor Yellow
    foreach ($file in $Migrations) {
        Write-Host "==> Applying $(Split-Path -Leaf $file)..." -ForegroundColor Green
        Invoke-Psql -Db $Database -Arguments @("-f", $file) | Out-Null
    }
}

$tables = Invoke-Psql -Db $Database -Arguments @("-c", "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE'")
Write-Host "==> Done. '$Database' has $tables tables (expected $ExpectedTables)." -ForegroundColor Green
if ($tables -ne $ExpectedTables) { Write-Warning "Expected $ExpectedTables tables; Hibernate validation will fail at application start-up." }
