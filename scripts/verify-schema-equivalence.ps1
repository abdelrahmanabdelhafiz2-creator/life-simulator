<#
.SYNOPSIS
  Proves that database/schema.sql builds the same schema as an older schema plus the migrations.

.DESCRIPTION
  Builds two throw-away databases and compares their catalogs (columns, defaults, constraints, indexes):
    A. database/schema.sql (current working tree) on an empty database
    B. an OLDER schema.sql (default: the one in git HEAD) followed by every file in database/migrations, applied twice
  The migrations must also be harmless on database A. The script exits 0 only when A and B are identical and every
  migration is idempotent.

  Safety: both databases are created, used and dropped by this script and must match ^[a-z0-9_]+_test$ . The protected
  application database "life_simulator" is never contacted. The password is taken from LIFESIMULATOR_DB_PASSWORD.

.PARAMETER OldSchemaRef
  A git ref whose database/schema.sql is the "old" schema for B (default HEAD). Use an older commit when HEAD's schema
  already contains the migrations.

.EXAMPLE
  .\scripts\verify-schema-equivalence.ps1
#>
[CmdletBinding()]
param(
    [string]$OldSchemaRef = 'HEAD',
    [string]$HostName = 'localhost',
    [int]$Port = 5432,
    [string]$Username = $(if ($env:LIFESIMULATOR_DB_USERNAME) { $env:LIFESIMULATOR_DB_USERNAME } else { 'postgres' })
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$psql = (Get-Command psql -ErrorAction SilentlyContinue).Source
if (-not $psql) {
    $psql = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin\psql.exe' -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $psql) { throw 'psql was not found.' }
if ($env:LIFESIMULATOR_DB_PASSWORD) { $env:PGPASSWORD = $env:LIFESIMULATOR_DB_PASSWORD }

$dbCurrent = 'ls_equiv_current_test'
$dbMigrated = 'ls_equiv_migrated_test'
foreach ($n in @($dbCurrent, $dbMigrated)) {
    if ($n -notmatch '^[a-z0-9_]+_test$' -or $n -eq 'life_simulator') { throw "Refusing unsafe database name '$n'." }
}

function Invoke-Psql([string]$Db, [string[]]$Arguments) {
    $previous = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    $output = & $psql -h $HostName -p $Port -U $Username -d $Db -v ON_ERROR_STOP=1 -X -q -t -A @Arguments 2>&1
    $code = $LASTEXITCODE; $ErrorActionPreference = $previous
    $text = ($output | Where-Object { $_ -isnot [System.Management.Automation.ErrorRecord] } | ForEach-Object { "$_" }) -join "`n"
    $err = ($output | Where-Object { $_ -is [System.Management.Automation.ErrorRecord] } | ForEach-Object { "$_" }) -join ' '
    [pscustomobject]@{ Code = $code; Out = $text.Trim(); Err = $err }
}
function Require($result, [string]$what) {
    if ($result.Code -ne 0) { throw "$what failed (exit $($result.Code)): $($result.Err) $($result.Out)" }
    $result.Out
}

$failures = New-Object System.Collections.Generic.List[string]
try {
    foreach ($n in @($dbCurrent, $dbMigrated)) {
        Require (Invoke-Psql 'postgres' @('-c', "DROP DATABASE IF EXISTS `"$n`" WITH (FORCE)")) "drop $n" | Out-Null
        Require (Invoke-Psql 'postgres' @('-c', "CREATE DATABASE `"$n`"")) "create $n" | Out-Null
        $actual = Require (Invoke-Psql $n @('-c', 'SELECT current_database()')) "verify $n"
        if ($actual -ne $n) { throw "Connected to '$actual', expected '$n'." }
    }

    Require (Invoke-Psql $dbCurrent @('-f', (Join-Path $repo 'database\schema.sql'))) 'apply current schema.sql' | Out-Null

    $oldSchema = Join-Path ([System.IO.Path]::GetTempPath()) 'ls-old-schema.sql'
    cmd /c "git -C `"$repo`" show ${OldSchemaRef}:database/schema.sql > `"$oldSchema`" 2>nul"
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $oldSchema) -or (Get-Item $oldSchema).Length -eq 0) { throw "Cannot read database/schema.sql at git ref '$OldSchemaRef'." }
    Require (Invoke-Psql $dbMigrated @('-f', $oldSchema)) "apply schema.sql@$OldSchemaRef" | Out-Null

    $migrations = Get-ChildItem (Join-Path $repo 'database\migrations') -Filter '*.sql' | Sort-Object Name
    foreach ($pass in 'first', 'second') {
        foreach ($m in $migrations) {
            $r = Invoke-Psql $dbMigrated @('-f', $m.FullName)
            if ($r.Code -ne 0) { $failures.Add("$($m.Name) ($pass run) failed: $($r.Err)") }
        }
    }
    foreach ($m in $migrations) {
        $r = Invoke-Psql $dbCurrent @('-f', $m.FullName)
        if ($r.Code -ne 0) { $failures.Add("$($m.Name) is not harmless on a schema.sql-built database: $($r.Err)") }
    }

    $catalog = Join-Path ([System.IO.Path]::GetTempPath()) 'ls-catalog.sql'
    @"
select 'col|' || table_name || '|' || column_name || '|' || data_type || '|' || coalesce(character_maximum_length::text,'') || '|' ||
       coalesce(numeric_precision::text,'') || ',' || coalesce(numeric_scale::text,'') || '|' || is_nullable || '|' || coalesce(regexp_replace(column_default,'\s+',' ','g'),'')
from information_schema.columns where table_schema='public'
union all
select 'con|' || conrelid::regclass::text || '|' || conname || '|' || contype::text || '|' || regexp_replace(pg_get_constraintdef(oid),'\s+',' ','g')
from pg_constraint where connamespace='public'::regnamespace
union all
select 'idx|' || tablename || '|' || indexname || '|' || regexp_replace(indexdef,'\s+',' ','g')
from pg_indexes where schemaname='public'
order by 1;
"@ | Set-Content -Encoding ascii $catalog
    $a = (Require (Invoke-Psql $dbCurrent @('-f', $catalog)) 'dump current') -split "`n"
    $b = (Require (Invoke-Psql $dbMigrated @('-f', $catalog)) 'dump migrated') -split "`n"
    Write-Host "catalog rows: schema.sql = $($a.Count); schema.sql@$OldSchemaRef + migrations = $($b.Count)"
    $diff = Compare-Object $a $b
    if ($diff) {
        $failures.Add("$($diff.Count) schema differences")
        $diff | Select-Object -First 30 | ForEach-Object { Write-Host ("  " + $_.SideIndicator + " " + $_.InputObject) }
    }
}
finally {
    foreach ($n in @($dbCurrent, $dbMigrated)) {
        if ($n -match '^[a-z0-9_]+_test$' -and $n -ne 'life_simulator') {
            [void](Invoke-Psql 'postgres' @('-c', "DROP DATABASE IF EXISTS `"$n`" WITH (FORCE)"))
        }
    }
}

if ($failures.Count -gt 0) {
    $failures | ForEach-Object { Write-Host "FAIL: $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'OK: schema.sql is identical to the old schema plus all migrations, and every migration is idempotent.' -ForegroundColor Green
