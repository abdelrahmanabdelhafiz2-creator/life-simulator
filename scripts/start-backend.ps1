<#
.SYNOPSIS
  Starts the Life Simulator backend against the database YOU name. There is no default database.

.DESCRIPTION
  The application refuses to start without LIFESIMULATOR_DB_URL and LIFESIMULATOR_DB_USERNAME (see
  backend/src/main/resources/application.yaml). This script checks them first, so a missing value is reported here
  in plain words and nothing is started. It prints the target database before it starts.

.EXAMPLE
  $env:LIFESIMULATOR_DB_URL      = 'jdbc:postgresql://localhost:5432/<your_database>'
  $env:LIFESIMULATOR_DB_USERNAME = '<your_database_user>'
  $env:LIFESIMULATOR_DB_PASSWORD = '<your_password>'
  .\scripts\start-backend.ps1
#>
$ErrorActionPreference = "Stop"

if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    Write-Error "Java 25+ is required and was not found in PATH."
    exit 1
}

$missing = @()
if (-not $env:LIFESIMULATOR_DB_URL) { $missing += 'LIFESIMULATOR_DB_URL (for example jdbc:postgresql://localhost:5432/<your_database>)' }
if (-not $env:LIFESIMULATOR_DB_USERNAME) { $missing += 'LIFESIMULATOR_DB_USERNAME' }
if ($missing.Count -gt 0) {
    Write-Host "REFUSED: the database is not configured. There is deliberately no default database." -ForegroundColor Red
    $missing | ForEach-Object { Write-Host "  missing: $_" -ForegroundColor Red }
    Write-Host "Set the variables in this PowerShell session, then run the script again. See .env.example." -ForegroundColor Yellow
    exit 1
}
if ($env:LIFESIMULATOR_DB_URL -notmatch '^jdbc:postgresql://') {
    Write-Host "REFUSED: LIFESIMULATOR_DB_URL must start with jdbc:postgresql://" -ForegroundColor Red
    exit 1
}
if (-not $env:LIFESIMULATOR_DB_PASSWORD) {
    Write-Warning "LIFESIMULATOR_DB_PASSWORD is not set in this PowerShell session. Set it first: `$env:LIFESIMULATOR_DB_PASSWORD='your_password'"
}

$RepoRoot = Split-Path -Parent $PSScriptRoot
if (-not $env:OPENROUTER_MODEL -or $env:OPENROUTER_MODEL -eq 'recursive/flint-v1.0:free') {
    $env:OPENROUTER_MODEL = 'nvidia/nemotron-3.5-lightning:free'
}
# API keys entered in the app are stored encrypted with LIFESIMULATOR_SECRET_KEY (AES-256-GCM). Without it the server
# refuses to store a key. For a local run, one key is generated ONCE and kept in .local-secret.key (git-ignored), so it
# stays the same across restarts. It is never printed. A key set in the environment always wins.
if (-not $env:LIFESIMULATOR_SECRET_KEY) {
    $LocalSecretFile = Join-Path $RepoRoot ".local-secret.key"
    if (Test-Path -LiteralPath $LocalSecretFile) {
        $env:LIFESIMULATOR_SECRET_KEY = (Get-Content -LiteralPath $LocalSecretFile -Raw).Trim()
        Write-Host "==> Encryption key for stored API keys: loaded from .local-secret.key" -ForegroundColor DarkCyan
    } else {
        $bytes = New-Object byte[] 32
        [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $generated = [Convert]::ToBase64String($bytes)
        [System.IO.File]::WriteAllText($LocalSecretFile, $generated)
        $env:LIFESIMULATOR_SECRET_KEY = $generated
        Write-Host "==> Encryption key for stored API keys: generated once in .local-secret.key (git-ignored)." -ForegroundColor DarkCyan
        Write-Host "    Keep this file. Deleting or changing it makes every stored API key unreadable (owners re-enter them)." -ForegroundColor DarkCyan
    }
}

$BackendDir = Join-Path $RepoRoot "backend"
Push-Location $BackendDir
try {
    # Never print the password. The URL is printed so nobody is surprised about which database is used.
    # (A JDBC query string may carry credentials, so it is cut off for display.)
    Write-Host "==> Database: $($env:LIFESIMULATOR_DB_URL -replace '\?.*$', '') (user: $($env:LIFESIMULATOR_DB_USERNAME))" -ForegroundColor Yellow
    Write-Host "==> Starting Life Simulator Spring Boot backend on http://localhost:8080 ..." -ForegroundColor Cyan
    .\mvnw.cmd spring-boot:run
} finally {
    Pop-Location
}
