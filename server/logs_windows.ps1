# Envo AgentGpt - Inspect 24/7 Windows Service Status & Logs
# Strictly 7-bit ASCII encoded for safe parsing in Windows PowerShell 5.1+.

[CmdletBinding()]
param(
    [string]$TaskName = "EnvoAgentGptServer",
    [int]$Lines = 60,
    [switch]$Follow
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Continue"

$scriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
$envFile = Join-Path $scriptDir ".env"
$logFile = Join-Path $scriptDir ".envo\server.log"

$envHost = "127.0.0.1"
$envPort = "8765"
$authToken = ""

if (Test-Path -LiteralPath $envFile -PathType Leaf) {
    foreach ($rawLine in (Get-Content -LiteralPath $envFile -Encoding UTF8)) {
        $line = $rawLine.Trim()
        if (-not $line -or $line.StartsWith("#")) { continue }
        if ($line -match '^ENVO_HOST\s*=\s*(.+)$') { $envHost = $Matches[1].Trim().Trim('"').Trim("'") }
        elseif ($line -match '^ENVO_PORT\s*=\s*(\d+)$') { $envPort = $Matches[1].Trim() }
        elseif ($line -match '^ENVO_AUTH_TOKEN\s*=\s*(.+)$') { $authToken = $Matches[1].Trim().Trim('"').Trim("'") }
    }
}

$task = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
if ($task) {
    Write-Host "Scheduled Task: $TaskName | State: $($task.State)" -ForegroundColor Cyan
} else {
    Write-Host "Scheduled Task: $TaskName | Not installed (run .\install_24_7_windows.ps1)" -ForegroundColor Yellow
}

$headers = @{}
if ($authToken) { $headers["Authorization"] = "Bearer $authToken" }
try {
    $health = Invoke-RestMethod -Uri "http://${envHost}:${envPort}/health" -Headers $headers -TimeoutSec 3 -ErrorAction Stop
    Write-Host "Health: OK | PID=$($health.pid) | Uptime=$($health.uptime_sec)s | Model=$($health.fast_model) | MaxIter=$($health.max_iterations)" -ForegroundColor Green
} catch {
    Write-Host "Health: UNREACHABLE at http://${envHost}:${envPort}/health" -ForegroundColor Red
}

Write-Host ""
if (Test-Path -LiteralPath $logFile -PathType Leaf) {
    Write-Host "--- $logFile (last $Lines lines) ---" -ForegroundColor Cyan
    if ($Follow) {
        Get-Content -LiteralPath $logFile -Tail $Lines -Wait
    } else {
        Get-Content -LiteralPath $logFile -Tail $Lines
    }
} else {
    Write-Host "Log file not found yet at $logFile." -ForegroundColor Yellow
}
