# Finish ops-dashboard local-image deploy: password → upload → load → compose up --no-build.
# Uses PuTTY pscp/plink. Also refreshes server .env (admin keys) like deploy.ps1.
#
# Usage (YOUR terminal):
#   cd C:\Users\djord\projects\ops-dashboard
#   .\deploy\push-local.ps1 -Rebuild

param(
    [ValidateSet("prod", "test")]
    [string]$Environment = "prod",
    [switch]$Rebuild,
    [switch]$ReuseTar
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = Split-Path -Parent $scriptDir

$plink = "C:\Program Files\PuTTY\plink.exe"
$pscp = "C:\Program Files\PuTTY\pscp.exe"
if (-not (Test-Path $plink) -or -not (Test-Path $pscp)) {
    Write-Error "PuTTY plink/pscp not found under 'C:\Program Files\PuTTY'."
    exit 1
}

$configCandidates = @()
if ($Environment -eq "test") {
    $configCandidates += (Join-Path $scriptDir "config.test.local")
    $configCandidates += (Join-Path $scriptDir "config.test")
} else {
    $configCandidates += (Join-Path $scriptDir "config.local")
    $configCandidates += (Join-Path $scriptDir "config")
}
$configPath = $configCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $configPath) { Write-Error "Missing deploy config for Environment=$Environment."; exit 1 }

$config = @{}
Get-Content $configPath | Where-Object { $_ -match "^\s*[A-Za-z_][A-Za-z0-9_]*=" } | ForEach-Object {
    if ($_ -match "^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$") {
        $config[$matches[1]] = $matches[2].Trim().Trim('"').Trim("'")
    }
}

$host_name = $config["DEPLOY_HOST"]
$user = $config["DEPLOY_USER"]
$path = $config["DEPLOY_PATH"]
$composeProjectName = $config["COMPOSE_PROJECT_NAME"]; if (-not $composeProjectName) { $composeProjectName = "ops-dashboard" }
if (-not $host_name -or -not $user -or -not $path) {
    Write-Error "Config must set DEPLOY_HOST, DEPLOY_USER, DEPLOY_PATH."
    exit 1
}

$appImage = "ops-dashboard:latest"
$sshTarget = "${user}@${host_name}"

function Esc([string]$v) {
    if ($null -eq $v) { return "" }
    return ($v -replace "'", "'\''")
}

function Get-PlainPassword([securestring]$Secure) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

Write-Host "Ops-dashboard push-local (password auth via PuTTY)" -ForegroundColor Cyan
Write-Host "Environment: $Environment | Config: $configPath | Project: $composeProjectName" -ForegroundColor DarkCyan
Write-Host "Target: $sshTarget ($path) | Image: $appImage" -ForegroundColor DarkCyan

$secure = Read-Host "SSH password for $sshTarget" -AsSecureString
if (-not $secure -or $secure.Length -eq 0) { Write-Error "Password required."; exit 1 }
$pass = Get-PlainPassword $secure
$swTotal = [Diagnostics.Stopwatch]::StartNew()

try {
    $null = cmd /c "echo y| `"$plink`" -ssh -pw `"$pass`" $sshTarget exit" 2>&1

    if ($Rebuild) {
        Write-Host "`nBuilding $appImage ..." -ForegroundColor Yellow
        docker build -t $appImage -f (Join-Path $projectRoot "Dockerfile") $projectRoot
        if ($LASTEXITCODE -ne 0) { throw "docker build failed" }
    } else {
        $null = docker image inspect $appImage 2>$null
        if ($LASTEXITCODE -ne 0) { throw "Missing local image $appImage. Run: .\deploy\build-local.ps1" }
        Write-Host "Using existing local image." -ForegroundColor DarkCyan
    }

    $stamp = Get-Date -Format "yyyyMMdd-HHmmss"
    $workDir = Join-Path $env:TEMP "ops-local-images-$stamp"
    $tarName = "ops-dashboard-images-$stamp.tar"
    $tarPath = Join-Path $workDir $tarName

    if ($ReuseTar) {
        $existing = Get-ChildItem (Join-Path $env:TEMP "ops-local-images-*") -Recurse -Filter "ops-dashboard-images-*.tar" -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if (-not $existing) { throw "No existing tar (-ReuseTar)." }
        $tarPath = $existing.FullName
        $tarName = $existing.Name
        Write-Host ("Reusing tar: {0} ({1:N1} MB)" -f $tarPath, ($existing.Length / 1MB)) -ForegroundColor DarkCyan
    } else {
        New-Item -ItemType Directory -Path $workDir -Force | Out-Null
        Write-Host "`nSaving $appImage ..." -ForegroundColor Yellow
        $sw = [Diagnostics.Stopwatch]::StartNew()
        docker save -o $tarPath $appImage
        if ($LASTEXITCODE -ne 0) { throw "docker save failed" }
        $sw.Stop()
        Write-Host ("Saved {0:N1} MB in {1:mm\:ss}" -f ((Get-Item $tarPath).Length / 1MB), $sw.Elapsed) -ForegroundColor Green
    }

    $remoteTar = "/tmp/$tarName"
    Write-Host "`nUploading ..." -ForegroundColor Yellow
    $sw = [Diagnostics.Stopwatch]::StartNew()
    & $pscp -batch -pw $pass $tarPath "${sshTarget}:$remoteTar"
    if ($LASTEXITCODE -ne 0) { throw "pscp upload failed" }
    $sw.Stop()
    Write-Host ("Upload done in {0:mm\:ss}" -f $sw.Elapsed) -ForegroundColor Green

    Write-Host "`nLoading on server..." -ForegroundColor Yellow
    & $plink -batch -ssh -pw $pass $sshTarget "docker load -i '$remoteTar' && rm -f '$remoteTar'"
    if ($LASTEXITCODE -ne 0) { throw "docker load failed" }

    & $pscp -batch -pw $pass (Join-Path $projectRoot "docker-compose.yml") "${sshTarget}:${path}/docker-compose.yml"
    if ($LASTEXITCODE -ne 0) { throw "pscp docker-compose.yml failed" }

    $appPort = $config["APP_PORT"]; if (-not $appPort) { $appPort = "8090" }
    $adminUser = $config["OPS_ADMIN_USERNAME"]; if (-not $adminUser) { $adminUser = "admin" }
    $adminPass = $config["OPS_ADMIN_PASSWORD"]; if (-not $adminPass) { $adminPass = "change-me" }

    $envLines = @(
        "APP_PORT=$appPort",
        "OPS_ADMIN_USERNAME=$adminUser",
        "OPS_ADMIN_PASSWORD=$adminPass"
    )
    if ($config["FARMA_ADMIN_KEY"]) { $envLines += "OPS_FARMA_ADMIN_KEY=$($config['FARMA_ADMIN_KEY'])" }
    if ($config["PCELINJAK_ADMIN_KEY"]) { $envLines += "OPS_PCELINJAK_ADMIN_KEY=$($config['PCELINJAK_ADMIN_KEY'])" }
    if ($config["CVMAKER_ADMIN_KEY"]) { $envLines += "OPS_CVMAKER_ADMIN_KEY=$($config['CVMAKER_ADMIN_KEY'])" }
    if ($config["NOTIFICATION_ADMIN_KEY"]) { $envLines += "OPS_NOTIFICATION_ADMIN_KEY=$($config['NOTIFICATION_ADMIN_KEY'])" }
    if ($config["TEREN_ADMIN_KEY"]) { $envLines += "OPS_TEREN_ADMIN_KEY=$($config['TEREN_ADMIN_KEY'])" }

    $envFileBody = (($envLines -join "`n") + "`n") -replace "`r`n", "`n" -replace "`r", ""
    $envB64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(($envFileBody)))
    $pathEsc = Esc $path
    Write-Host "`nWriting .env on server..." -ForegroundColor Yellow
    & $plink -batch -ssh -pw $pass $sshTarget "cd '$pathEsc' && echo $envB64 | base64 -d > .env && chmod 600 .env"
    if ($LASTEXITCODE -ne 0) { throw "writing .env failed" }

    $exportParts = @(
        "export APP_PORT='$(Esc $appPort)'",
        "export OPS_ADMIN_USERNAME='$(Esc $adminUser)'",
        "export OPS_ADMIN_PASSWORD='$(Esc $adminPass)'"
    )
    if ($config["FARMA_ADMIN_KEY"]) { $exportParts += "export OPS_FARMA_ADMIN_KEY='$(Esc $config['FARMA_ADMIN_KEY'])'" }
    if ($config["PCELINJAK_ADMIN_KEY"]) { $exportParts += "export OPS_PCELINJAK_ADMIN_KEY='$(Esc $config['PCELINJAK_ADMIN_KEY'])'" }
    if ($config["CVMAKER_ADMIN_KEY"]) { $exportParts += "export OPS_CVMAKER_ADMIN_KEY='$(Esc $config['CVMAKER_ADMIN_KEY'])'" }
    if ($config["NOTIFICATION_ADMIN_KEY"]) { $exportParts += "export OPS_NOTIFICATION_ADMIN_KEY='$(Esc $config['NOTIFICATION_ADMIN_KEY'])'" }
    if ($config["TEREN_ADMIN_KEY"]) { $exportParts += "export OPS_TEREN_ADMIN_KEY='$(Esc $config['TEREN_ADMIN_KEY'])'" }
    $exportBlock = ($exportParts -join "; ")
    $projectEsc = Esc $composeProjectName

    Write-Host "`nStarting compose (no rebuild)..." -ForegroundColor Yellow
    # --force-recreate so the just-loaded image ID replaces the running container
    $remoteCmd = "set -e; cd '$pathEsc'; $exportBlock; docker compose -p '$projectEsc' up -d --no-build --force-recreate --remove-orphans; docker compose -p '$projectEsc' ps"
    & $plink -batch -ssh -pw $pass $sshTarget $remoteCmd
    if ($LASTEXITCODE -ne 0) { throw "compose up failed" }

    if (-not $ReuseTar -and (Test-Path $workDir)) {
        Remove-Item $workDir -Recurse -Force -ErrorAction SilentlyContinue
    }

    $swTotal.Stop()
    $url = if ($config["DEPLOY_BACKEND_URL"]) { $config["DEPLOY_BACKEND_URL"] } else { "http://${host_name}:$appPort" }
    Write-Host ("`nAll done in {0:mm\:ss}. Ops UI: {1}" -f $swTotal.Elapsed, $url) -ForegroundColor Green
}
finally {
    $pass = $null
    if ($secure) { $secure.Dispose() }
}
