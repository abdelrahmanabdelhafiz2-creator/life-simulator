<#
.SYNOPSIS
  Headless-browser smoke test of the production frontend build in the demo workspace (no backend, no database).

.DESCRIPTION
  Builds the frontend into a temporary directory (the repository is not touched), finds Chrome or Edge, and runs
  frontend/tests/browser/smoke.mjs. It checks that the app starts, the demo workspace opens, all eight pages render
  with content, and that no uncaught exception, console error or request to another origin occurs.
  Personal mode is covered by run-fullstack-test.ps1 (client against the real backend), not by this script.

.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\run-browser-smoke.ps1
#>
[CmdletBinding()]
param([string]$Browser)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$frontend = Join-Path $repo 'frontend'

if (-not $Browser) {
    $candidates = @(
        'C:\Program Files\Google\Chrome\Application\chrome.exe',
        'C:\Program Files (x86)\Google\Chrome\Application\chrome.exe',
        'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
        'C:\Program Files\Microsoft\Edge\Application\msedge.exe')
    $Browser = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
}
if (-not $Browser -or -not (Test-Path $Browser)) { throw 'Chrome or Edge was not found. Pass -Browser <path to chrome.exe or msedge.exe>.' }

$dist = Join-Path ([System.IO.Path]::GetTempPath()) ('ls-smoke-dist-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
Push-Location $frontend
try {
    Write-Host "==> Building the production bundle into $dist" -ForegroundColor Cyan
    cmd /c "node_modules\.bin\vite.cmd build --outDir `"$dist`" --emptyOutDir > `"$dist.build.log`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Build failed, see $dist.build.log" }
    Write-Host "==> Running the browser smoke test with $Browser" -ForegroundColor Cyan
    & node tests\browser\smoke.mjs $dist $Browser
    $code = $LASTEXITCODE
}
finally {
    Pop-Location
    if ((Split-Path $dist -Leaf) -like 'ls-smoke-dist-*' -and (Test-Path $dist)) { Remove-Item $dist -Recurse -Force -ErrorAction SilentlyContinue }
    Remove-Item "$dist.build.log" -ErrorAction SilentlyContinue
}
exit $code
