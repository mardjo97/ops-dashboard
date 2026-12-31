# Shared Hexatech deploy build cap (systemd-run cgroup). Dot-source from deploy.ps1.
function Get-BuildCapDefaults {
    param([hashtable]$Config)
    $mem = $Config["BUILD_MEMORY"]; if (-not $mem) { $mem = "1536m" }
    $cpus = $Config["BUILD_CPUS"]; if (-not $cpus) { $cpus = "1.0" }
    return @{ Memory = $mem; Cpus = $cpus }
}

function Get-BuildCapBash {
    param(
        [string]$Memory = "1536m",
        [string]$Cpus = "1.0"
    )
    $mem = $Memory -replace "'", "'\''"
    $cpu = $Cpus -replace "'", "'\''"
    return @"
BUILD_MEMORY='$mem'
BUILD_CPUS='$cpu'
run_capped_cmd() {
  local cmd="`$1"
  if command -v systemd-run >/dev/null 2>&1; then
    local quota mem_norm
    quota=`$(awk -v c="`$BUILD_CPUS" 'BEGIN{printf "%d", c*100}')
    mem_norm=`$(echo "`$BUILD_MEMORY" | sed -E 's/([0-9]+)m`$/\1M/; s/([0-9]+)g`$/\1G/')
    echo "capped build: CPUQuota=`${quota}% MemoryMax=`$mem_norm"
    systemd-run --quiet --collect --scope -p "CPUQuota=`${quota}%" -p "MemoryMax=`$mem_norm" bash -lc "`$cmd"
  else
    echo "systemd-run missing; uncapped build"
    bash -lc "`$cmd"
  fi
}
"@
}
