$ErrorActionPreference = "Stop"

$FrontendDir = Join-Path (Split-Path -Parent $PSScriptRoot) "frontend"
if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
    Write-Error "Node.js 20.19+ or 22.12+ (required by Vite 8) was not found in PATH."
    exit 1
}

Push-Location $FrontendDir
try {
    if (-not $env:PORT) { $env:PORT = "5500" }
    if (Get-Command pnpm -ErrorAction SilentlyContinue) {
        if (-not (Test-Path "node_modules")) { pnpm install }
        Write-Host "==> Starting Life Simulator frontend on http://localhost:$($env:PORT) ..." -ForegroundColor Cyan
        pnpm dev
    } else {
        if (-not (Test-Path "node_modules")) { npm install }
        Write-Host "==> Starting Life Simulator frontend on http://localhost:$($env:PORT) ..." -ForegroundColor Cyan
        npm run dev
    }
} finally {
    Pop-Location
}

