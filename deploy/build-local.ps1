# Build ops-dashboard image locally (no upload). Then use push-local.ps1.
#
# Usage:
#   .\deploy\build-local.ps1

param(
    [ValidateSet("prod", "test")]
    [string]$Environment = "prod"
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = Split-Path -Parent $scriptDir
$appImage = "ops-dashboard:latest"

Write-Host "Ops-dashboard local build" -ForegroundColor Cyan
Write-Host "Environment: $Environment | Image: $appImage" -ForegroundColor DarkCyan

$sw = [Diagnostics.Stopwatch]::StartNew()
docker build -t $appImage -f (Join-Path $projectRoot "Dockerfile") $projectRoot
if ($LASTEXITCODE -ne 0) { throw "docker build failed" }
$sw.Stop()

Write-Host ("Build done in {0:mm\:ss} ({1:N0}s)" -f $sw.Elapsed, $sw.Elapsed.TotalSeconds) -ForegroundColor Green
docker images --format "table {{.Repository}}\t{{.Tag}}\t{{.Size}}\t{{.CreatedSince}}" |
    Select-String -Pattern "REPOSITORY|ops-dashboard"
Write-Host "Next: .\deploy\push-local.ps1 -Environment $Environment" -ForegroundColor DarkCyan
