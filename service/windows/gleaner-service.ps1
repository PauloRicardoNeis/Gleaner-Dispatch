# Keeps Gleaner Dispatch running in the background on Windows: the commands are in $Usage below,
# the explanation in docs\service.md. Run it through gleaner-service.cmd next to this file, which
# needs no change to PowerShell's execution policy. Windows PowerShell 5.1 is enough; no
# administrator rights are needed.
[CmdletBinding(SupportsShouldProcess = $true)]
param(
    [Parameter(Position = 0)]
    [string]$Command = 'help'
)

$ErrorActionPreference = 'Stop'
# Load these now: loaded later under -WhatIf, they would print a "What if" line for each alias they define.
$whatIf = $WhatIfPreference
$WhatIfPreference = $false
Import-Module NetTCPIP, CimCmdlets, ScheduledTasks
$WhatIfPreference = $whatIf

$Usage = @'
Usage: gleaner-service <command>

  start                 Start Gleaner Dispatch hidden, unless it already runs on its port.
  stop                  Stop it, and any agent it is running.
  status                Is it set to start at sign-in, is it running, where is the log.
  install [-WhatIf]     Start it each time you sign in (a scheduled task for you alone), and now.
  uninstall [-WhatIf]   Stop it and remove the scheduled task.

-WhatIf prints what would be done and changes nothing. The port and the folders come from
GLEANER_PORT, GLEANER_CONFIG_DIR and GLEANER_DATA_DIR, as for the app. See docs\service.md.
'@

$TaskName = 'Gleaner Dispatch'
$StartTimeoutSeconds = 120

$Root = Split-Path (Split-Path $PSScriptRoot)
$BackendDir = Join-Path $Root 'backend'
$Port = if ($env:GLEANER_PORT) { [int]$env:GLEANER_PORT } else { 8080 }
$StatusUrl = "http://127.0.0.1:$Port/api/status"
# The repository's config\ and data\, or the folders GLEANER_CONFIG_DIR and GLEANER_DATA_DIR name
# (a relative one counts from backend\, as it always has). Start passes them to the app as full
# paths, so the app never has to guess them from the folder it was started in.
function Resolve-Folder([string]$FromEnvironment, [string]$Default) {
    $folder = if ($FromEnvironment) { $FromEnvironment } else { $Default }
    return [IO.Path]::GetFullPath([IO.Path]::Combine($BackendDir, $folder))
}
$ConfigDir = Resolve-Folder $env:GLEANER_CONFIG_DIR '..\config'
$DataDir = Resolve-Folder $env:GLEANER_DATA_DIR '..\data'
$LogFile = Join-Path $DataDir 'logs\gleaner.log'

function Write-Line([string]$Text) { Write-Host $Text }
function Stop-WithError([string]$Text) { $Host.UI.WriteErrorLine("gleaner-service: $Text"); exit 1 }

# ---- Finding what to run --------------------------------------------------------------------

# The runnable jar (not the "-plain" one, which has no libraries inside), newest first.
function Find-Jar {
    $libs = Join-Path $BackendDir 'build\libs'
    if (Test-Path -LiteralPath $libs) {
        $jar = Get-ChildItem -LiteralPath $libs -Filter 'gleaner-dispatch-*.jar' |
            Where-Object { $_.BaseName -notlike '*-plain' } |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if ($jar) { return $jar.FullName }
    }
    Stop-WithError "the app is not built yet. Build it with: cd `"$BackendDir`"; .\gradlew.bat build -PwithFrontend"
}

# javaw.exe of a Java 21 or newer: the same as java.exe, without a console window.
function Find-Javaw {
    $java = & (Join-Path $PSScriptRoot 'find-java.ps1')
    if ($LASTEXITCODE -ne 0 -or -not $java) { exit 1 }  # find-java.ps1 has said why
    $javaw = Join-Path (Split-Path $java) 'javaw.exe'
    if (-not (Test-Path -LiteralPath $javaw)) { Stop-WithError "$java has no javaw.exe next to it; use a full JDK." }
    return $javaw
}

# ---- What is on the port --------------------------------------------------------------------

function Test-Answers {
    try {
        $response = Invoke-WebRequest -Uri $StatusUrl -UseBasicParsing -TimeoutSec 5
        return $response.StatusCode -eq 200
    } catch {
        return $false
    }
}

# The process listening on the port, with its command line, or $null.
function Get-PortOwner {
    $listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $listener) { return $null }
    return Get-CimInstance Win32_Process -Filter "ProcessId = $($listener.OwningProcess)"
}

function Test-IsGleaner($Process) {
    return $Process -and $Process.CommandLine -and $Process.CommandLine -match 'gleaner-dispatch-[^\\/]*\.jar'
}

# ---- Commands -------------------------------------------------------------------------------

function Invoke-Start {
    $owner = Get-PortOwner
    if ($owner) {
        if (Test-IsGleaner $owner) {
            Write-Line "Gleaner Dispatch is already running (process $($owner.ProcessId)) at http://127.0.0.1:$Port/. Not starting a second copy."
            return
        }
        Stop-WithError "port $Port is taken by $($owner.Name) (process $($owner.ProcessId)). Stop it, or set GLEANER_PORT to another port."
    }

    $javaw = Find-Javaw
    $jar = Find-Jar
    New-Item -ItemType Directory -Force -Path (Split-Path $LogFile) | Out-Null

    # One string: Start-Process in PowerShell 5.1 does not quote list items that contain spaces.
    # The log setting makes Spring Boot write to a file that rolls over at 10 MB, keeping 7 old ones.
    $arguments = "-jar `"$jar`" `"--logging.file.name=$LogFile`""
    if (-not $PSCmdlet.ShouldProcess("$javaw $arguments", 'Start')) { return }
    # The app inherits these; the log file and the app then agree on the data folder.
    $env:GLEANER_CONFIG_DIR = $ConfigDir
    $env:GLEANER_DATA_DIR = $DataDir
    $process = Start-Process -FilePath $javaw -ArgumentList $arguments -WorkingDirectory $BackendDir -PassThru

    Write-Line "Starting Gleaner Dispatch (process $($process.Id)), log in $LogFile ..."
    $deadline = (Get-Date).AddSeconds($StartTimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $answers = Test-Answers
        if ($answers) {
            # The web server is up a moment before the app has finished starting, which can still fail.
            Start-Sleep -Seconds 2
        }
        if ($process.HasExited) {
            Show-StartFailure $process.Id
            Stop-WithError "the app stopped right after starting (exit code $($process.ExitCode)). Its error is above; the whole log is in $LogFile"
        }
        if ($answers) {
            Write-Line "Gleaner Dispatch is running at http://127.0.0.1:$Port/"
            return
        }
        Start-Sleep -Seconds 1
    }
    Stop-WithError "the app did not answer on $StatusUrl within $StartTimeoutSeconds seconds. It may still be starting; see $LogFile"
}

function Invoke-Stop {
    $owner = Get-PortOwner
    if (-not $owner) {
        Write-Line "Gleaner Dispatch is not running (nothing listens on port $Port)."
        return
    }
    if (-not (Test-IsGleaner $owner)) {
        Stop-WithError "port $Port is taken by $($owner.Name) (process $($owner.ProcessId)), which is not Gleaner Dispatch. Not stopping it."
    }
    if (-not $PSCmdlet.ShouldProcess("process $($owner.ProcessId) and the agents it started", 'Stop Gleaner Dispatch')) { return }

    # /T takes the agents the app started with it; /F because a window-less Java cannot be asked to close.
    & taskkill.exe /PID $owner.ProcessId /T /F | Out-Null
    $deadline = (Get-Date).AddSeconds(15)
    while ((Get-PortOwner) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 300 }
    if (Get-PortOwner) { Stop-WithError "process $($owner.ProcessId) is still listening on port $Port." }
    Write-Line "Gleaner Dispatch stopped (process $($owner.ProcessId))."
}

function Invoke-Status {
    $task = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    if ($task) {
        $info = $task | Get-ScheduledTaskInfo
        $lastRun = if ($info.LastRunTime -and $info.LastRunTime.Year -gt 2000) { $info.LastRunTime } else { 'never' }
        Write-Line "Start at sign-in: yes (scheduled task '$TaskName', $($task.State), last started $lastRun, last result $($info.LastTaskResult))"
    } else {
        Write-Line 'Start at sign-in: no (run "gleaner-service install" to turn it on)'
    }

    $owner = Get-PortOwner
    if ($owner -and (Test-IsGleaner $owner)) {
        $answers = if (Test-Answers) { 'answers' } else { 'does not answer yet' }
        Write-Line "Running:          yes, process $($owner.ProcessId) since $($owner.CreationDate), $answers at http://127.0.0.1:$Port/"
    } elseif ($owner) {
        Write-Line "Running:          no; port $Port is taken by $($owner.Name) (process $($owner.ProcessId))"
    } else {
        Write-Line "Running:          no (nothing listens on port $Port)"
    }

    Write-Line "Folders:          config $ConfigDir, data $DataDir"
    if (Test-Path -LiteralPath $LogFile) {
        $log = Get-Item -LiteralPath $LogFile
        Write-Line "Log:              $LogFile ($([math]::Round($log.Length / 1KB)) KB, last written $($log.LastWriteTime))"
    } else {
        Write-Line "Log:              $LogFile (not written yet)"
    }
}

# The scheduled task, built but not registered.
function New-GleanerTask {
    $powershell = Join-Path $PSHOME 'powershell.exe'
    $script = Join-Path $PSScriptRoot 'gleaner-service.ps1'
    $action = New-ScheduledTaskAction -Execute $powershell -WorkingDirectory $Root `
        -Argument "-NoProfile -NonInteractive -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$script`" start"
    $user = "$env:USERDOMAIN\$env:USERNAME"
    # A trigger and principal for this user only: that is what lets a user without administrator rights register it.
    $trigger = New-ScheduledTaskTrigger -AtLogOn -User $user
    $principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
    # The action only starts the app and returns, so the task needs no time limit. On a laptop
    # it must also start, and keep the app, on battery.
    $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
        -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew
    $description = 'Starts Gleaner Dispatch in the background when you sign in. Installed by service\windows\gleaner-service.ps1; see docs\service.md.'
    return New-ScheduledTask -Action $action -Trigger $trigger -Principal $principal -Settings $settings -Description $description
}

function Invoke-Install {
    $task = New-GleanerTask
    $action = $task.Actions[0]
    Write-Line "Scheduled task:  $TaskName"
    Write-Line "When:            at sign-in of $($task.Principal.UserId) (no administrator rights, runs only while you are signed in)"
    Write-Line "Runs:            $($action.Execute) $($action.Arguments)"
    Write-Line "In folder:       $($action.WorkingDirectory)"
    Write-Line "App address:     http://127.0.0.1:$Port/"
    Write-Line "Log:             $LogFile"

    if (-not $PSCmdlet.ShouldProcess($TaskName, 'Register the scheduled task')) { return }
    # Fail now, not at the next sign-in, when there is no Java 21 or no jar.
    Find-Javaw | Out-Null
    Find-Jar | Out-Null
    Register-ScheduledTask -TaskName $TaskName -InputObject $task -Force | Out-Null
    Write-Line "Registered. Gleaner Dispatch will start each time you sign in. Starting it now:"
    Invoke-Start
}

function Invoke-Uninstall {
    Invoke-Stop
    $task = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    if (-not $task) {
        Write-Line "There is no scheduled task '$TaskName'; nothing to remove."
        return
    }
    if (-not $PSCmdlet.ShouldProcess($TaskName, 'Remove the scheduled task')) { return }
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
    Write-Line "Removed the scheduled task '$TaskName'. Gleaner Dispatch no longer starts when you sign in."
}

# The first error the given process wrote to the log and the lines after it, else the end of the log.
function Show-StartFailure([int]$ProcessId) {
    if (-not (Test-Path -LiteralPath $LogFile)) { return }
    $lines = @(Get-Content -LiteralPath $LogFile)
    $first = 0..($lines.Count - 1) | Where-Object { $lines[$_] -match " ERROR $ProcessId --- " } | Select-Object -First 1
    $shown = if ($null -ne $first) { $lines[$first..([math]::Min($first + 15, $lines.Count - 1))] } else { $lines | Select-Object -Last 20 }
    $shown | ForEach-Object { Write-Line "  $_" }
}

switch ($Command) {
    'start' { Invoke-Start }
    'stop' { Invoke-Stop }
    'status' { Invoke-Status }
    'install' { Invoke-Install }
    'uninstall' { Invoke-Uninstall }
    'help' { Write-Line $Usage }
    default { $Host.UI.WriteErrorLine("gleaner-service: unknown command '$Command'.`r`n"); Write-Line $Usage; exit 2 }
}
exit 0
