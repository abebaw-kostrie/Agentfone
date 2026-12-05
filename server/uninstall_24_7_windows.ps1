# Envo AgentGpt - Uninstall 24/7 Windows Background Service
# Strictly 7-bit ASCII encoded for safe parsing in Windows PowerShell 5.1+.

[CmdletBinding()]
param(
    [string]$TaskName = "EnvoAgentGptServer"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Continue"

$scriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
$envFile = Join-Path $scriptDir ".env"

$envPort = "8765"
if (Test-Path -LiteralPath $envFile -PathType Leaf) {
    foreach ($rawLine in (Get-Content -LiteralPath $envFile -Encoding UTF8)) {
        $line = $rawLine.Trim()
        if ($line -match '^ENVO_PORT\s*=\s*(\d+)') {
            $envPort = $Matches[1]
            break
        }
    }
}

$task = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
if ($task) {
    Write-Host "Stopping scheduled task '$TaskName'..." -ForegroundColor Yellow
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue
    Write-Host "Removed scheduled task '$TaskName'." -ForegroundColor Green
} else {
    Write-Host "Scheduled task '$TaskName' was not found." -ForegroundColor Yellow
}

# Stop uvicorn process still listening on ENVO_PORT if present
try {
    $listeners = Get-NetTCPConnection -LocalPort ([int]$envPort) -State Listen -ErrorAction SilentlyContinue
    foreach ($conn in $listeners) {
        if ($conn.OwningProcess -and $conn.OwningProcess -gt 4) {
            Stop-Process -Id $conn.OwningProcess -Force -ErrorAction SilentlyContinue
            Write-Host "Stopped server process PID $($conn.OwningProcess) on port $envPort." -ForegroundColor Green
        }
    }
} catch {
    # Ignore if NetTCPConnection is unavailable
}

Write-Host "Envo AgentGpt 24/7 background service has been removed." -ForegroundColor Green
