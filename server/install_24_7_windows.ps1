# Envo AgentGpt - Install 24/7 Always-On Windows Background Service (Scheduled Task)
# Strictly 7-bit ASCII encoded for safe parsing in Windows PowerShell 5.1+.
# Runs automatically at startup even without an active RDP session, never hits the 72h limit,
# auto-restarts on failure, and pins Tailscale Serve if installed.

[CmdletBinding()]
param(
    [string]$TaskName = "EnvoAgentGptServer"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$scriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
$startScript = Join-Path $scriptDir "start_windows.ps1"
$envFile = Join-Path $scriptDir ".env"
$logFile = Join-Path $scriptDir ".envo\server.log"

if (-not (Test-Path -LiteralPath $startScript -PathType Leaf)) {
    Write-Host "start_windows.ps1 not found in $scriptDir." -ForegroundColor Red
    exit 1
}

function Read-DotEnvValue {
    param(
        [string]$EnvFilePath,
        [string]$Key
    )
    if (-not (Test-Path -LiteralPath $EnvFilePath -PathType Leaf)) { return $null }
    foreach ($rawLine in (Get-Content -LiteralPath $EnvFilePath -Encoding UTF8)) {
        $line = $rawLine.Trim()
        if (-not $line -or $line.StartsWith("#")) { continue }
        if ($line -match ("^" + [regex]::Escape($Key) + "\s*=\s*(.*)$")) {
            $val = $Matches[1].Trim()
            if (($val.StartsWith('"') -and $val.EndsWith('"')) -or ($val.StartsWith("'") -and $val.EndsWith("'"))) {
                if ($val.Length -ge 2) { $val = $val.Substring(1, $val.Length - 2) }
            }
            return $val
        }
    }
    return $null
}

function Test-IsAdministrator {
    try {
        $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
        $principal = New-Object Security.Principal.WindowsPrincipal($identity)
        return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
    } catch {
        return $false
    }
}

Write-Host "[1/4] Verifying Python .venv, dependencies, and .env..." -ForegroundColor Cyan
& $startScript -SetupOnly
if ($LASTEXITCODE -ne 0) {
    Write-Host "Setup verification failed. Fix any .env or Python errors above and re-run." -ForegroundColor Red
    exit $LASTEXITCODE
}

$envHost = Read-DotEnvValue -EnvFilePath $envFile -Key "ENVO_HOST"
if (-not $envHost) { $envHost = "127.0.0.1" }
$envPort = Read-DotEnvValue -EnvFilePath $envFile -Key "ENVO_PORT"
if (-not $envPort) { $envPort = "8765" }
$authToken = Read-DotEnvValue -EnvFilePath $envFile -Key "ENVO_AUTH_TOKEN"

$logDir = Split-Path -Parent $logFile
if (-not (Test-Path -LiteralPath $logDir)) {
    New-Item -ItemType Directory -Path $logDir -Force | Out-Null
}

Write-Host "[2/4] Stopping any previous Envo server instance on port $envPort..." -ForegroundColor Cyan
try {
    $existingTask = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    if ($existingTask) {
        Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
        Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue
    }
} catch {
    # Ignore if task did not exist
}

# Stop any foreground uvicorn process already bound to ENVO_PORT so the 24/7 service can bind cleanly
try {
    $listeners = Get-NetTCPConnection -LocalPort ([int]$envPort) -State Listen -ErrorAction SilentlyContinue
    foreach ($conn in $listeners) {
        if ($conn.OwningProcess -and $conn.OwningProcess -gt 4) {
            Stop-Process -Id $conn.OwningProcess -Force -ErrorAction SilentlyContinue
        }
    }
    Start-Sleep -Milliseconds 500
} catch {
    # NetTCPConnection may be unavailable on older SKUs; safe to continue
}

Write-Host "[3/4] Registering 24/7 Scheduled Task '$TaskName'..." -ForegroundColor Cyan
$psExe = (Get-Command powershell.exe -ErrorAction SilentlyContinue).Source
if (-not $psExe) { $psExe = "powershell.exe" }

$argString = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$startScript`" -SkipPip -LogFile `"$logFile`""
$action = New-ScheduledTaskAction -Execute $psExe -Argument $argString -WorkingDirectory $scriptDir

$settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -StartWhenAvailable `
    -MultipleInstances IgnoreNew `
    -RestartCount 999 `
    -RestartInterval (New-TimeSpan -Minutes 1) `
    -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -Hidden

$isAdmin = Test-IsAdministrator
$currentUser = [Security.Principal.WindowsIdentity]::GetCurrent().Name

if ($isAdmin) {
    $trigger = New-ScheduledTaskTrigger -AtStartup
    $principal = New-ScheduledTaskPrincipal -UserId $currentUser -LogonType S4U -RunLevel Highest
    Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Description "Envo AgentGpt 24/7 autonomous coding server" -Force | Out-Null
    Write-Host "Registered with AtStartup + S4U (runs 24/7 even when RDP is closed or after reboot)." -ForegroundColor Green
} else {
    $trigger = New-ScheduledTaskTrigger -AtLogOn -User $currentUser
    $principal = New-ScheduledTaskPrincipal -UserId $currentUser -LogonType Interactive
    Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Description "Envo AgentGpt 24/7 autonomous coding server" -Force | Out-Null
    Write-Host "Registered for user logon (tip: re-run in Administrator PowerShell for boot-without-login persistence)." -ForegroundColor Yellow
}

Start-ScheduledTask -TaskName $TaskName

Write-Host "[4/4] Waiting for Envo server health check on http://${envHost}:${envPort}/health..." -ForegroundColor Cyan
$healthy = $false
$healthResp = $null
$headers = @{}
if ($authToken) {
    $headers["Authorization"] = "Bearer $authToken"
}

for ($i = 0; $i -lt 20; $i++) {
    Start-Sleep -Milliseconds 500
    try {
        $healthResp = Invoke-RestMethod -Uri "http://${envHost}:${envPort}/health" -Headers $headers -TimeoutSec 2 -ErrorAction Stop
        if ($healthResp -and $healthResp.status -eq "ok") {
            $healthy = $true
            break
        }
    } catch {
        # Still booting
    }
}

if ($healthy) {
    Write-Host "Envo AgentGpt 24/7 server is LIVE!" -ForegroundColor Green
    Write-Host "  PID:    $($healthResp.pid)" -ForegroundColor Green
    Write-Host "  Model:  $($healthResp.fast_model)" -ForegroundColor Green
    Write-Host "  Logs:   $logFile" -ForegroundColor Green
} else {
    Write-Host "Task started, but health check did not respond within 10s. Inspect logs with .\logs_windows.ps1" -ForegroundColor Yellow
}

# Pin Tailscale Serve in background if Tailscale CLI is available
$tsCmd = Get-Command tailscale -ErrorAction SilentlyContinue
if ($tsCmd) {
    Write-Host "Ensuring Tailscale Serve HTTPS tunnel points to http://127.0.0.1:${envPort}..." -ForegroundColor Cyan
    $prevPref = $ErrorActionPreference
    try {
        $ErrorActionPreference = "Continue"
        & $tsCmd.Source serve --bg "http://127.0.0.1:${envPort}"
    } catch {
        Write-Host "Warning: tailscale serve command failed; configure Tailscale manually if needed." -ForegroundColor Yellow
    } finally {
        $ErrorActionPreference = $prevPref
    }
}

Write-Host ""
Write-Host "Useful commands:" -ForegroundColor Cyan
Write-Host "  .\logs_windows.ps1             # Check live status and recent logs" -ForegroundColor White
Write-Host "  .\logs_windows.ps1 -Follow     # Stream live server logs" -ForegroundColor White
Write-Host "  .\uninstall_24_7_windows.ps1   # Stop and remove the 24/7 background service" -ForegroundColor White
