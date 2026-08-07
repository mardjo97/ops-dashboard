# Ops-dashboard deploy – sync and run docker compose on server
# Usage: .\deploy\deploy.ps1 [-Environment prod|test] [-Build] [-SkipPull] [-Pull] [-Setup] [-Down]

param(
    [switch]$Build,
    [switch]$SkipPull,
    [switch]$Pull,
    [switch]$Setup,
    [switch]$Down,
    [ValidateSet("prod", "test")]
    [string]$Environment = "prod"
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = Split-Path -Parent $scriptDir

$configCandidates = @()
if ($Environment -eq "test") {
    $configCandidates += (Join-Path $scriptDir "config.test.local")
    $configCandidates += (Join-Path $scriptDir "config.test")
} else {
    $configCandidates += (Join-Path $scriptDir "config.local")
    $configCandidates += (Join-Path $scriptDir "config")
}

$configPath = $null
foreach ($candidate in $configCandidates) {
    if (Test-Path $candidate) {
        $configPath = $candidate
        break
    }
}
if (-not $configPath) {
    Write-Error "Missing deploy config. Copy deploy\config.example to deploy\config.local and set DEPLOY_HOST, DEPLOY_USER, DEPLOY_PATH, OPS_ADMIN_PASSWORD."
    exit 1
}

$lines = Get-Content $configPath | Where-Object { $_ -match "^\s*[A-Za-z_][A-Za-z0-9_]*=" }
$config = @{}
foreach ($line in $lines) {
    if ($line -match "^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$") {
        $config[$matches[1]] = $matches[2].Trim().Trim('"').Trim("'")
    }
}

$host_name = $config["DEPLOY_HOST"]
$user = $config["DEPLOY_USER"]
$path = $config["DEPLOY_PATH"]
$sshKey = $config["SSH_KEY"]
$composeProjectName = $config["COMPOSE_PROJECT_NAME"]
$composeFilesRaw = $config["COMPOSE_FILES"]
$deployBackendUrl = $config["DEPLOY_BACKEND_URL"]

if (-not $host_name -or -not $user -or -not $path) {
    Write-Error "Config must set DEPLOY_HOST, DEPLOY_USER, DEPLOY_PATH."
    exit 1
}
if (-not $composeProjectName) { $composeProjectName = "ops-dashboard" }
if (-not $deployBackendUrl) { $deployBackendUrl = "http://${host_name}:8090" }

$sshTarget = "${user}@${host_name}"
$sshOpts = @()
if ($sshKey) { $sshOpts = @("-i", $sshKey) }

function Invoke-Remote {
    param([string]$Command)
    $argList = $sshOpts + @("$sshTarget", $Command)
    & ssh $argList
    if ($LASTEXITCODE -ne 0) { throw "ssh failed: $Command" }
}

function Invoke-RemoteScript {
    param([string]$Script)
    $Script = $Script -replace "`r`n", "`n" -replace "`r", ""
    $sshArgs = @()
    if ($sshKey) { $sshArgs += @("-i", $sshKey) }
    $sshArgs += @("$sshTarget", 'tr -d ''\015'' | bash -s')
    $Script | & ssh $sshArgs
    if ($LASTEXITCODE -ne 0) { throw "Remote script failed." }
}

function Escape-BashSingleQuotedValue {
    param([string]$Value)
    if ($null -eq $Value) { return "" }
    return ($Value -replace "'", "'""'""'")
}

function Esc([string]$v) { return ($v -replace "'", "'\\''") }

Write-Host "Deploy target: $sshTarget ($path)" -ForegroundColor Cyan
Write-Host "Environment: $Environment | Config: $configPath | Compose project: $composeProjectName" -ForegroundColor DarkCyan

$composeParts = @("docker", "compose", "-p", "'$($composeProjectName -replace "'", "'\\''")'")
if ($composeFilesRaw) {
    $composeFiles = $composeFilesRaw -split "\s+" | Where-Object { $_ -and $_.Trim() -ne "" }
    foreach ($file in $composeFiles) {
        $fileEscaped = $file -replace "'", "'\\''"
        $composeParts += @("-f", "'$fileEscaped'")
    }
}
$composeCmd = ($composeParts -join " ")

if ($Setup) {
    $repoUrl = ( & git -C $projectRoot remote get-url origin 2>$null )
    if (-not $repoUrl) {
        Write-Error "Could not get git remote origin URL. Push repo to GitHub first, then re-run -Setup."
        exit 1
    }
    $repoUrl = $repoUrl.Trim()
    $parentDir = Split-Path -Parent $path
    $pathEscaped = $path -replace "'", "'\\''"
    $urlEscaped = $repoUrl -replace "'", "'\\''"
    $parentEscaped = $parentDir -replace "'", "'\\''"
    $idU = [char]36 + '(id -u)'

    $bootstrap = @"
set -e
export DEPLOY_PATH='$pathEscaped'
export REPO_URL='$urlEscaped'
export PARENT_DIR='$parentEscaped'
SUDO=''; [ $idU -ne 0 ] && SUDO='sudo'

if [ -x /usr/bin/dpkg ]; then
  `$SUDO env DEBIAN_FRONTEND=noninteractive dpkg --configure -a
fi

if ! command -v git >/dev/null 2>&1; then
  if [ -x /usr/bin/apt-get ]; then `$SUDO apt-get update -qq && `$SUDO apt-get install -y git
  elif [ -x /usr/bin/dnf ]; then `$SUDO dnf install -y git
  else echo 'Install git manually' >&2; exit 1; fi
fi

if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | `$SUDO sh
fi
`$SUDO systemctl start docker 2>/dev/null || true
`$SUDO systemctl enable docker 2>/dev/null || true

if ! docker compose version >/dev/null 2>&1; then
  if [ -x /usr/bin/apt-get ]; then `$SUDO apt-get install -y docker-compose-plugin; fi
fi

mkdir -p "`$PARENT_DIR"
if [ ! -d "`$DEPLOY_PATH" ]; then
  git clone "`$REPO_URL" "`$DEPLOY_PATH"
else
  echo "Path `$DEPLOY_PATH already exists. Skipping clone."
fi
echo '=== Setup complete ==='
"@
    Write-Host "One-time setup on server..." -ForegroundColor Yellow
    Invoke-RemoteScript $bootstrap
    Write-Host "Setup done. Run: .\deploy\deploy.ps1 -Environment $Environment -Build" -ForegroundColor Green
    exit 0
}

if ($Down) {
    Write-Host "Stopping containers..." -ForegroundColor Yellow
    Invoke-Remote "cd '$path' && $composeCmd down"
    Write-Host "Done." -ForegroundColor Green
    exit 0
}

$doGitPull = -not $SkipPull
if ($doGitPull -and -not $Pull -and $config["SKIP_GIT_PULL"] -eq "1") {
    Write-Host "Skipping git pull (SKIP_GIT_PULL=1)." -ForegroundColor DarkYellow
    $doGitPull = $false
}
if ($doGitPull) {
    Write-Host "Pulling latest on server..." -ForegroundColor Yellow
    $pathBashEsc = Escape-BashSingleQuotedValue $path
    $gitSsh = $config["GIT_ORIGIN_SSH"]
    if ($gitSsh) {
        $gitSshEsc = Escape-BashSingleQuotedValue $gitSsh.Trim()
        $pullScript = @'
set -e
cd '__DEPLOY_PATH__'
SSHURL='__GIT_SSH__'
u=$(git remote get-url origin 2>/dev/null || true)
case "$u" in
  https://github.com/*|http://github.com/*)
    git remote set-url origin "$SSHURL"
    ;;
esac
GIT_TERMINAL_PROMPT=0 git pull --autostash
'@
        $pullScript = $pullScript.Replace("__DEPLOY_PATH__", $pathBashEsc).Replace("__GIT_SSH__", $gitSshEsc)
        Invoke-RemoteScript $pullScript
    } else {
        Invoke-Remote "cd '$pathBashEsc' && GIT_TERMINAL_PROMPT=0 git pull --autostash"
    }
}

$pathEscapedForRemote = $path -replace "'", "'\\''"

$appPort = $config["APP_PORT"]; if (-not $appPort) { $appPort = "8090" }
$adminUser = $config["OPS_ADMIN_USERNAME"]; if (-not $adminUser) { $adminUser = "admin" }
$adminPass = $config["OPS_ADMIN_PASSWORD"]; if (-not $adminPass) { $adminPass = "change-me" }

$envKeys = @(
    "FARMA_HEALTH_URL","FARMA_STATS_URL","FARMA_ADMIN_KEY",
    "PCELINJAK_HEALTH_URL","PCELINJAK_STATS_URL","PCELINJAK_ADMIN_KEY",
    "NOTIFICATION_HEALTH_URL","NOTIFICATION_STATS_URL","NOTIFICATION_ADMIN_KEY",
    "CVMAKER_HEALTH_URL","CVMAKER_STATS_URL","CVMAKER_ADMIN_KEY"
)

$exportComposeEnv = "export APP_PORT='$(Esc $appPort)'; export OPS_ADMIN_USERNAME='$(Esc $adminUser)'; export OPS_ADMIN_PASSWORD='$(Esc $adminPass)'; "
foreach ($k in $envKeys) {
    if ($config.ContainsKey($k) -and $config[$k]) {
        $exportComposeEnv += "export $k='$(Esc $config[$k])'; "
    }
}

if ($Build) {
    Write-Host "Building and starting containers..." -ForegroundColor Yellow
    Invoke-Remote "cd '$pathEscapedForRemote' && $composeCmd rm -sf app 2>/dev/null; true"
    $retryCmd = "cd '$pathEscapedForRemote' && ${exportComposeEnv}for i in 1 2 3 4 5; do $composeCmd up -d --build && exit 0; echo `"Attempt `$i failed, retry in 45s...`"; sleep 45; done; exit 1"
    Invoke-Remote $retryCmd
} else {
    Write-Host "Starting containers (no rebuild)..." -ForegroundColor Yellow
    $retryCmd = "cd '$pathEscapedForRemote' && ${exportComposeEnv}for i in 1 2 3 4 5; do $composeCmd up -d && exit 0; echo `"Attempt `$i failed, retry in 45s...`"; sleep 45; done; exit 1"
    Invoke-Remote $retryCmd
}

Write-Host "Deploy done. Ops UI: $deployBackendUrl" -ForegroundColor Green
Write-Host "Login with OPS_ADMIN_USERNAME / OPS_ADMIN_PASSWORD from config.local" -ForegroundColor Green
