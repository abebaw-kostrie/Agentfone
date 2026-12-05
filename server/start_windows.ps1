# Envo AgentGpt - Windows Startup Script (PowerShell 5.1 & PowerShell 7+)
# Strictly 7-bit ASCII encoded for safe parsing in Windows PowerShell 5.1.

[CmdletBinding()]
param(
    [switch]$SetupOnly,
    [switch]$RecreateVenv,
    [switch]$NoAutoRestart,
    [switch]$SkipPip,
    [string]$LogFile = ""
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$scriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }

function Test-IsWindowsStoreStub {
    param([string]$ExecutablePath)
    if (-not $ExecutablePath) { return $false }
    return ($ExecutablePath -like "*\Microsoft\WindowsApps\*")
}

function Test-PythonCandidate {
    param(
        [string]$Exe,
        [string[]]$PrefixArgs = @()
    )

    try {
        $cmd = Get-Command -Name $Exe -ErrorAction SilentlyContinue | Select-Object -First 1
        if (-not $cmd) { return $null }
        $resolvedPath = $cmd.Source
        if (Test-IsWindowsStoreStub -ExecutablePath $resolvedPath) {
            return $null
        }

        $prevPref = $ErrorActionPreference
        try {
            $ErrorActionPreference = "Continue"
            $probeOutput = & $resolvedPath @PrefixArgs -c "import sys; print(f'{sys.version_info.major}.{sys.version_info.minor}|{sys.executable}')" 2>$null
            $probeExit = $LASTEXITCODE
        } finally {
            $ErrorActionPreference = $prevPref
        }
        if ($probeExit -ne 0 -or -not $probeOutput) {
            return $null
        }

        $line = ($probeOutput | Select-Object -Last 1).ToString().Trim()
        if ($line -match '^(\d+)\.(\d+)\|(.+)$') {
            $major = [int]$Matches[1]
            $minor = [int]$Matches[2]
            $realExe = $Matches[3].Trim()
            return [PSCustomObject]@{
                Exe     = $resolvedPath
                Args    = $PrefixArgs
                RealExe = $realExe
                Major   = $major
                Minor   = $minor
                Version = "$major.$minor"
            }
        }
    } catch {
        return $null
    }
    return $null
}

function Find-Python311Plus {
    $candidates = New-Object System.Collections.ArrayList
    [void]$candidates.Add(@{ Exe = "py"; Args = @("-3.12") })
    [void]$candidates.Add(@{ Exe = "py"; Args = @("-3.13") })
    [void]$candidates.Add(@{ Exe = "py"; Args = @("-3.11") })
    [void]$candidates.Add(@{ Exe = "py"; Args = @("-3") })
    [void]$candidates.Add(@{ Exe = "python"; Args = @() })
    [void]$candidates.Add(@{ Exe = "python3"; Args = @() })

    $searchGlobs = @()
    if ($env:LocalAppData) {
        $searchGlobs += (Join-Path $env:LocalAppData "Programs\Python\Python*\python.exe")
    }
    $searchGlobs += "C:\Program Files\Python*\python.exe"
    $searchGlobs += "C:\Python*\python.exe"

    $discoveredPaths = Get-ChildItem -Path $searchGlobs -ErrorAction SilentlyContinue |
        Sort-Object -Property FullName -Descending |
        Select-Object -ExpandProperty FullName -Unique

    foreach ($p in $discoveredPaths) {
        [void]$candidates.Add(@{ Exe = $p; Args = @() })
    }

    $tooOld = $null
    foreach ($item in $candidates) {
        $info = Test-PythonCandidate -Exe $item.Exe -PrefixArgs $item.Args
        if (-not $info) { continue }
        if ($info.Major -gt 3 -or ($info.Major -eq 3 -and $info.Minor -ge 11)) {
            return $info
        }
        if (-not $tooOld) {
            $tooOld = $info
        }
    }

    if ($tooOld) {
        Write-Host "Found Python $($tooOld.Version) at $($tooOld.RealExe), but Python 3.11 or newer is required." -ForegroundColor Red
    } else {
        Write-Host "No usable Python 3.11+ installation was found (Windows Store stubs are ignored)." -ForegroundColor Red
    }
    Write-Host "Install Python 3.12 from https://www.python.org/downloads/ (check 'Add python.exe to PATH')" -ForegroundColor Yellow
    Write-Host "or run: winget install -e --id Python.Python.3.12" -ForegroundColor Yellow
    Write-Host "Then open a new PowerShell window and run .\start_windows.ps1 again." -ForegroundColor Yellow
    return $null
}

function Resolve-VenvPython {
    param([string]$VenvPath)

    $relativePaths = @(
        "Scripts\python.exe",
        "Scripts\python",
        "bin\python.exe",
        "bin\python"
    )

    foreach ($rel in $relativePaths) {
        $candidate = Join-Path $VenvPath $rel
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            $prevPref = $ErrorActionPreference
            try {
                $ErrorActionPreference = "Continue"
                $null = & $candidate -c "import sys" 2>$null
                if ($LASTEXITCODE -eq 0) {
                    return (Resolve-Path -LiteralPath $candidate).Path
                }
            } catch {
                # Continue checking other layouts
            } finally {
                $ErrorActionPreference = $prevPref
            }
        }
    }
    return $null
}

function Read-DotEnvValue {
    param(
        [string]$EnvFilePath,
        [string]$Key
    )

    if (-not (Test-Path -LiteralPath $EnvFilePath -PathType Leaf)) {
        return $null
    }

    foreach ($rawLine in (Get-Content -LiteralPath $EnvFilePath -Encoding UTF8)) {
        $line = $rawLine.Trim()
        if (-not $line -or $line.StartsWith("#")) { continue }
        if ($line -match ("^" + [regex]::Escape($Key) + "\s*=\s*(.*)$")) {
            $val = $Matches[1].Trim()
            if (($val.StartsWith('"') -and $val.EndsWith('"')) -or ($val.StartsWith("'") -and $val.EndsWith("'"))) {
                if ($val.Length -ge 2) {
                    $val = $val.Substring(1, $val.Length - 2)
                }
            }
            return $val
        }
    }
    return $null
}

function Write-EnvoLog {
    param(
        [string]$Message,
        [string]$Color = "White",
        [string]$LogPath = ""
    )
    $stamp = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")
    $line = "[$stamp] $Message"
    if ($LogPath) {
        try {
            $logDir = Split-Path -Parent $LogPath
            if ($logDir -and -not (Test-Path -LiteralPath $logDir)) {
                New-Item -ItemType Directory -Path $logDir -Force | Out-Null
            }
            Add-Content -LiteralPath $LogPath -Value $line -Encoding UTF8
        } catch {
            # Best-effort logging
        }
    } else {
        Write-Host $Message -ForegroundColor $Color
    }
}

function Rotate-EnvoLogIfNeeded {
    param(
        [string]$LogPath,
        [long]$MaxBytes = 10485760
    )
    if (-not $LogPath) { return }
    if (-not (Test-Path -LiteralPath $LogPath -PathType Leaf)) { return }
    try {
        $info = Get-Item -LiteralPath $LogPath -ErrorAction SilentlyContinue
        if ($info -and $info.Length -gt $MaxBytes) {
            $backup = "$LogPath.1"
            if (Test-Path -LiteralPath $backup -PathType Leaf) {
                Remove-Item -LiteralPath $backup -Force -ErrorAction SilentlyContinue
            }
            Move-Item -LiteralPath $LogPath -Destination $backup -Force -ErrorAction SilentlyContinue
        }
    } catch {
        # Ignore rotation errors if file is momentarily locked
    }
}

Push-Location -LiteralPath $scriptDir
try {
    $requirementsPath = Join-Path $scriptDir "requirements.txt"
    if (-not (Test-Path -LiteralPath $requirementsPath -PathType Leaf)) {
        Write-Host "requirements.txt not found in $scriptDir. Run this script from the server directory." -ForegroundColor Red
        exit 1
    }

    $venvDir = Join-Path $scriptDir ".venv"
    $venvPython = if ($RecreateVenv) { $null } else { Resolve-VenvPython -VenvPath $venvDir }

    if (-not $venvPython) {
        $py = Find-Python311Plus
        if (-not $py) {
            exit 1
        }

        if (Test-Path -LiteralPath $venvDir) {
            Write-Host "Removing incomplete or stale virtual environment at $venvDir..." -ForegroundColor Yellow
            Remove-Item -LiteralPath $venvDir -Recurse -Force
        }

        Write-Host "Creating Python $($py.Version) virtual environment using $($py.RealExe)..." -ForegroundColor Green
        $pyArgs = @($py.Args)
        & $py.Exe @pyArgs -m venv $venvDir
        if ($LASTEXITCODE -ne 0) {
            Write-Host "Failed to create virtual environment (exit code $LASTEXITCODE)." -ForegroundColor Red
            exit 1
        }

        $venvPython = Resolve-VenvPython -VenvPath $venvDir
        if (-not $venvPython) {
            Write-Host "Virtual environment was created, but no working Python binary was found inside $venvDir." -ForegroundColor Red
            exit 1
        }
    }

    $venvBinDir = Split-Path -Parent $venvPython
    $pathSep = [System.IO.Path]::PathSeparator
    $env:VIRTUAL_ENV = $venvDir
    if (-not $env:PATH -or ($env:PATH -notlike "$venvBinDir*")) {
        $env:PATH = if ($env:PATH) { "$venvBinDir$pathSep$($env:PATH)" } else { $venvBinDir }
    }

    $needPipInstall = $true
    if ($SkipPip) {
        $prevPref = $ErrorActionPreference
        try {
            $ErrorActionPreference = "Continue"
            $null = & $venvPython -c "import fastapi, uvicorn, aiosqlite, httpx, dotenv, pydantic_settings, pypdf, docx, fpdf, PIL, openpyxl, pptx" 2>$null
            if ($LASTEXITCODE -eq 0) {
                $needPipInstall = $false
            }
        } catch {
            $needPipInstall = $true
        } finally {
            $ErrorActionPreference = $prevPref
        }
    }

    if ($needPipInstall) {
        # Ensure pip exists inside the virtual environment
        $hasPip = $false
        try {
            $prevPref = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            $null = & $venvPython -m pip --version 2>$null
            $hasPip = ($LASTEXITCODE -eq 0)
        } catch {
            $hasPip = $false
        } finally {
            $ErrorActionPreference = $prevPref
        }

        if (-not $hasPip) {
            Write-EnvoLog -Message "Bootstrapping pip inside .venv..." -Color "Yellow" -LogPath $LogFile
            & $venvPython -m ensurepip --upgrade
            if ($LASTEXITCODE -ne 0) {
                Write-EnvoLog -Message "Failed to initialize pip inside .venv." -Color "Red" -LogPath $LogFile
                exit 1
            }
        }

        Write-EnvoLog -Message "Installing server dependencies using $venvPython..." -Color "Green" -LogPath $LogFile
        $prevPref = $ErrorActionPreference
        try {
            $ErrorActionPreference = "Continue"
            & $venvPython -m pip install --disable-pip-version-check --upgrade pip
            if ($LASTEXITCODE -ne 0) {
                Write-EnvoLog -Message "Warning: pip self-upgrade failed; continuing with existing pip." -Color "Yellow" -LogPath $LogFile
            }

            & $venvPython -m pip install --disable-pip-version-check --prefer-binary -r $requirementsPath
            $pipExit = $LASTEXITCODE
        } finally {
            $ErrorActionPreference = $prevPref
        }
        if ($pipExit -ne 0) {
            Write-EnvoLog -Message "Dependency installation failed (exit code $pipExit)." -Color "Red" -LogPath $LogFile
            exit 1
        }
    }

    $envFile = Join-Path $scriptDir ".env"
    $envExample = Join-Path $scriptDir ".env.example"
    if (-not (Test-Path -LiteralPath $envFile -PathType Leaf)) {
        if (-not (Test-Path -LiteralPath $envExample -PathType Leaf)) {
            Write-Host ".env and .env.example were not found in $scriptDir." -ForegroundColor Red
            exit 1
        }
        Copy-Item -LiteralPath $envExample -Destination $envFile
        Write-Host "Created .env from .env.example." -ForegroundColor Yellow
        Write-Host "Edit $envFile to set LLM_API_KEY and a random ENVO_AUTH_TOKEN, then re-run .\start_windows.ps1." -ForegroundColor Yellow
        exit 0
    }

    $configuredToken = if ($env:ENVO_AUTH_TOKEN) { $env:ENVO_AUTH_TOKEN } else { Read-DotEnvValue -EnvFilePath $envFile -Key "ENVO_AUTH_TOKEN" }
    if (-not $configuredToken -or -not $configuredToken.Trim() -or $configuredToken.Trim() -eq "CHANGE_ME_GENERATE_A_LONG_RANDOM_TOKEN") {
        Write-Host "ENVO_AUTH_TOKEN in .env is unset or still using the default placeholder." -ForegroundColor Yellow
        Write-Host "Update ENVO_AUTH_TOKEN in $envFile before connecting from the Android app." -ForegroundColor Yellow
        exit 1
    }

    if ($SetupOnly) {
        Write-Host "Setup complete. Virtual environment ready at $venvDir." -ForegroundColor Green
        exit 0
    }

    $envHost = if ($env:ENVO_HOST) { $env:ENVO_HOST } else { Read-DotEnvValue -EnvFilePath $envFile -Key "ENVO_HOST" }
    if (-not $envHost) { $envHost = "127.0.0.1" }

    $envPort = if ($env:ENVO_PORT) { $env:ENVO_PORT } else { Read-DotEnvValue -EnvFilePath $envFile -Key "ENVO_PORT" }
    if (-not $envPort) { $envPort = "8765" }

    # Free ENVO_PORT if a previous uvicorn child survived Stop-ScheduledTask
    try {
        $stale = Get-NetTCPConnection -LocalPort ([int]$envPort) -State Listen -ErrorAction SilentlyContinue
        foreach ($conn in $stale) {
            if ($conn.OwningProcess -and $conn.OwningProcess -gt 4 -and $conn.OwningProcess -ne $PID) {
                Stop-Process -Id $conn.OwningProcess -Force -ErrorAction SilentlyContinue
            }
        }
        if ($stale) { Start-Sleep -Milliseconds 400 }
    } catch {
        # Best effort on older Windows SKUs
    }

    Write-EnvoLog -Message "Starting Agentfone Server on http://${envHost}:${envPort} (put behind Tailscale Serve or Caddy HTTPS)..." -Color "Green" -LogPath $LogFile
    $ErrorActionPreference = "Continue"
    while ($true) {
        Rotate-EnvoLogIfNeeded -LogPath $LogFile
        if ($LogFile) {
            $logDir = Split-Path -Parent $LogFile
            if ($logDir -and -not (Test-Path -LiteralPath $logDir)) {
                New-Item -ItemType Directory -Path $logDir -Force | Out-Null
            }
            & $venvPython -m uvicorn envo.server:app --host $envHost --port $envPort --ws-ping-interval 20 --ws-ping-timeout 20 *>> $LogFile
        } else {
            & $venvPython -m uvicorn envo.server:app --host $envHost --port $envPort --ws-ping-interval 20 --ws-ping-timeout 20
        }
        $exitCode = $LASTEXITCODE
        if ($NoAutoRestart -or $exitCode -eq 0) {
            exit $exitCode
        }
        Write-EnvoLog -Message "Envo server exited unexpectedly (code $exitCode). Restarting in 2 seconds..." -Color "Yellow" -LogPath $LogFile
        Start-Sleep -Seconds 2
    }
} finally {
    Pop-Location
}
