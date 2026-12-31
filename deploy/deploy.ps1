# Ops-dashboard deploy – sync and run docker compose on server
# Usage: .\deploy\deploy.ps1 [-Environment prod|test] [-Build] [-SkipPull] [-Pull] [-Setup] [-Down]

param(
    [switch]$Build,
    [switch]$SkipPull,
    [switch]$Pull,
    [switch]$Setup,
    [switch]$Down,
    [switch]$Status,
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

if ($Status) {
    Write-Host "Checking ops-dashboard status on server..." -ForegroundColor Yellow
    $pathEsc = $path -replace "'", "'\\''"
    Invoke-Remote @"
set -e
cd '$pathEsc'
echo '=== compose ps ==='
$composeCmd ps -a || true
echo '=== docker ps ==='
docker ps -a --filter name=ops-dashboard --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}' || true
echo '=== listen 8090 ==='
ss -tlnp | grep -E ':8090\b' || echo '(nothing on 8090)'
echo '=== curl local ==='
curl -sS -m 5 -o /dev/null -w 'HTTP %{http_code}\n' http://127.0.0.1:8090/q/health || echo 'curl failed'
echo '=== logs (tail 80) ==='
docker logs --tail 80 ops-dashboard-app-1 2>&1 || $composeCmd logs app --tail 80 || true
"@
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
$farmaAdminKey = $config["FARMA_ADMIN_KEY"]
$pcelinjakAdminKey = $config["PCELINJAK_ADMIN_KEY"]
$cvmakerAdminKey = $config["CVMAKER_ADMIN_KEY"]
$notificationAdminKey = $config["NOTIFICATION_ADMIN_KEY"]

$exportParts = @(
    "export APP_PORT='$(Esc $appPort)'",
    "export OPS_ADMIN_USERNAME='$(Esc $adminUser)'",
    "export OPS_ADMIN_PASSWORD='$(Esc $adminPass)'",
    "export DOCKER_BUILDKIT=1",
    "export COMPOSE_DOCKER_CLI_BUILD=1"
)
# Quarkus ConfigMapping reads OPS_*_ADMIN_KEY; skip blanks (SmallRye rejects "")
if ($farmaAdminKey) { $exportParts += "export OPS_FARMA_ADMIN_KEY='$(Esc $farmaAdminKey)'" }
if ($pcelinjakAdminKey) { $exportParts += "export OPS_PCELINJAK_ADMIN_KEY='$(Esc $pcelinjakAdminKey)'" }
if ($cvmakerAdminKey) { $exportParts += "export OPS_CVMAKER_ADMIN_KEY='$(Esc $cvmakerAdminKey)'" }
if ($notificationAdminKey) { $exportParts += "export OPS_NOTIFICATION_ADMIN_KEY='$(Esc $notificationAdminKey)'" }
$exportComposeEnv = ($exportParts -join "; ") + "; "

# Persist env for later restarts / compose without shell exports (omit blank admin keys)
$envLines = @(
    "APP_PORT=$appPort",
    "OPS_ADMIN_USERNAME=$adminUser",
    "OPS_ADMIN_PASSWORD=$adminPass"
)
if ($farmaAdminKey) { $envLines += "OPS_FARMA_ADMIN_KEY=$farmaAdminKey" }
if ($pcelinjakAdminKey) { $envLines += "OPS_PCELINJAK_ADMIN_KEY=$pcelinjakAdminKey" }
if ($cvmakerAdminKey) { $envLines += "OPS_CVMAKER_ADMIN_KEY=$cvmakerAdminKey" }
if ($notificationAdminKey) { $envLines += "OPS_NOTIFICATION_ADMIN_KEY=$notificationAdminKey" }
$envFileBody = ($envLines -join "`n") + "`n"
$envFileBody = $envFileBody -replace "`r`n", "`n" -replace "`r", ""
Write-Host "Writing .env on server..." -ForegroundColor DarkCyan
$envB64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($envFileBody))
Invoke-Remote "cd '$pathEscapedForRemote' && echo $envB64 | base64 -d > .env && chmod 600 .env"

$buildMemory = $config["BUILD_MEMORY"]; if (-not $buildMemory) { $buildMemory = "1536m" }
$buildCpus = $config["BUILD_CPUS"]; if (-not $buildCpus) { $buildCpus = "1.0" }

if ($Build) {
    Write-Host "Building (capped: memory=$buildMemory cpus=$buildCpus) then starting..." -ForegroundColor Yellow
    Invoke-Remote "cd '$pathEscapedForRemote' && $composeCmd rm -sf app 2>/dev/null; true"
    # buildx ignores/rejects --cpus/--memory; cap the whole build via systemd-run cgroup when available.
    $buildCmd = @"
cd '$pathEscapedForRemote'
${exportComposeEnv}export DOCKER_BUILDKIT=1
export COMPOSE_DOCKER_CLI_BUILD=1
export COMPOSE_PARALLEL_LIMIT=1
build_image() {
  if command -v systemd-run >/dev/null 2>&1; then
    # CPUQuota: 1.0 CPU => 100%; MemoryMax accepts 1536M style
    mem="`$1"
    cpus="`$2"
    quota=`$(awk -v c="`$cpus" 'BEGIN{printf "%d", c*100}')
    mem_norm=`$(echo "`$mem" | sed -E 's/([0-9]+)m$/\1M/; s/([0-9]+)g$/\1G/')
    echo "Using systemd-run scope CPUQuota=`${quota}% MemoryMax=`$mem_norm"
    systemd-run --quiet --collect --scope \
      -p "CPUQuota=`${quota}%" \
      -p "MemoryMax=`$mem_norm" \
      docker build -t ops-dashboard:latest .
  else
    echo "systemd-run not found; building without host cgroup cap (Maven still capped in Dockerfile)"
    docker build -t ops-dashboard:latest .
  fi
}
for i in 1 2 3 4 5; do
  if build_image '$buildMemory' '$buildCpus' \
    && $composeCmd up -d --no-build; then
    exit 0
  fi
  echo "Attempt `$i failed, retry in 45s..."
  sleep 45
done
exit 1
"@
    Invoke-RemoteScript $buildCmd
} else {
    Write-Host "Starting containers (no rebuild)..." -ForegroundColor Yellow
    $retryCmd = "cd '$pathEscapedForRemote' && ${exportComposeEnv}for i in 1 2 3 4 5; do $composeCmd up -d && exit 0; echo `"Attempt `$i failed, retry in 45s...`"; sleep 45; done; exit 1"
    Invoke-Remote $retryCmd
}

Write-Host "Verifying health on server..." -ForegroundColor Yellow
Invoke-Remote @"
cd '$pathEscapedForRemote'
$composeCmd ps -a || true
sleep 3
if curl -fsS -m 8 http://127.0.0.1:$appPort/q/health >/dev/null; then
  echo 'Health OK on :$appPort'
else
  echo 'Health FAILED — recent logs:'
  docker logs --tail 100 ops-dashboard-app-1 2>&1 || true
  exit 1
fi
"@

Write-Host "Deploy done. Ops UI: $deployBackendUrl" -ForegroundColor Green
Write-Host "Login with OPS_ADMIN_USERNAME / OPS_ADMIN_PASSWORD from config.local" -ForegroundColor Green
