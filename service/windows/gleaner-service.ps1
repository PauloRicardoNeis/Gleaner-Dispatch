# Keeps Gleaner Dispatch running in the background on Windows: the commands are in $Usage below,
# the explanation in docs\service.md. Run it through gleaner-service.cmd next to this file, which
# needs no change to PowerShell's execution policy. Windows PowerShell 5.1 is enough; no
# administrator rights are needed.
[CmdletBinding(SupportsShouldProcess = $true)]
param(
    [Parameter(Position = 0)]
    [string]$Command = 'help',
    # stop and uninstall: also stop a Gleaner Dispatch on the port that was started from another folder.
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
# Load these now: loaded later under -WhatIf, they would print a "What if" line for each alias they define.
$whatIf = $WhatIfPreference
$WhatIfPreference = $false
Import-Module NetTCPIP, CimCmdlets, ScheduledTasks
$WhatIfPreference = $whatIf

$Usage = @'
Usage: gleaner-service <command>

  start                         Start Gleaner Dispatch hidden, unless it already runs on its port.
  stop [-Force] [-WhatIf]       Stop it, and any agent it is running.
  status                        Is it set to start at sign-in, is it running, where are the logs.
  install [-WhatIf]             Start it each time you sign in (a scheduled task for you alone), and now.
  uninstall [-Force] [-WhatIf]  Remove the scheduled task and stop it.

stop and uninstall only stop the copy started from this folder. -Force also stops a Gleaner
Dispatch on the port that was started from somewhere else or by hand. -WhatIf prints what would
be done and changes nothing. The port and the folders come from GLEANER_PORT, GLEANER_CONFIG_DIR
and GLEANER_DATA_DIR, as for the app. See docs\service.md.
'@

$TaskName = 'Gleaner Dispatch'
$StartTimeoutSeconds = 120

$Root = Split-Path (Split-Path $PSScriptRoot)
$BackendDir = Join-Path $Root 'backend'
$JarDir = Join-Path $BackendDir 'build\libs'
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
# The app's own log, and this script's: at sign-in nobody sees the hidden window, so what the
# script has to say (no Java, port taken, not built) goes to service.log as well.
$LogFile = Join-Path $DataDir 'logs\gleaner.log'
$ServiceLog = Join-Path $DataDir 'logs\service.log'
$WritesServiceLog = $Command -in 'start', 'stop', 'install', 'uninstall'

. (Join-Path $PSScriptRoot 'find-java.ps1')

# ---- Output -----------------------------------------------------------------------------------

function Write-ServiceLog([string]$Level, [string]$Text) {
    if (-not $WritesServiceLog -or $WhatIfPreference) { return }
    try {
        New-Item -ItemType Directory -Force -Path (Split-Path $ServiceLog) | Out-Null
        $stamp = Get-Date -Format 'yyyy-MM-dd HH:mm:ss'
        $lines = $Text -split "`r?`n" | ForEach-Object { "$stamp $Level $Command`: $_" }
        Add-Content -LiteralPath $ServiceLog -Value $lines -Encoding UTF8
    } catch { }  # never let the log stop the script
}

function Write-Line([string]$Text) {
    Write-Host $Text
    Write-ServiceLog 'INFO ' $Text
}

function Write-Problem([string]$Text) {
    $Host.UI.WriteErrorLine("gleaner-service: $Text")
    Write-ServiceLog 'ERROR' $Text
}

function Stop-WithError([string]$Text) { Write-Problem $Text; exit 1 }

# ---- Finding what to run --------------------------------------------------------------------

# The runnable jar (not the "-plain" one, which has no libraries inside), newest first.
function Find-Jar {
    if (Test-Path -LiteralPath $JarDir) {
        $jar = Get-ChildItem -LiteralPath $JarDir -Filter 'gleaner-dispatch-*.jar' |
            Where-Object { $_.BaseName -notlike '*-plain' } |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if ($jar) { return $jar.FullName }
    }
    Stop-WithError "the app is not built yet. Build it with: cd `"$BackendDir`"; .\gradlew.bat build -PwithFrontend"
}

# javaw.exe of a Java 21 or newer: the same as java.exe, without a console window.
function Find-Javaw {
    $found = Find-Java
    if (-not $found.Path) { Stop-WithError ($found.Problem -join "`r`n") }
    $javaw = Join-Path (Split-Path $found.Path) 'javaw.exe'
    if (-not (Test-Path -LiteralPath $javaw)) { Stop-WithError "$($found.Path) has no javaw.exe next to it; use a full JDK." }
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

# Who listens on the port. Kind is
#   none     nothing listens
#   ours     Gleaner Dispatch run from this folder's backend\build\libs (by start or by gleaner.cmd serve)
#   other    a Gleaner Dispatch run from another folder, or from a relative path that cannot be traced
#   foreign  some other program
function Get-PortState {
    $listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $listener) { return [pscustomobject]@{ Kind = 'none'; Process = $null; Jar = $null } }
    $process = Get-CimInstance Win32_Process -Filter "ProcessId = $($listener.OwningProcess)"
    $jar = Get-JarOf $process
    $kind = if (-not $jar) { 'foreign' } elseif (Test-IsOurJar $jar) { 'ours' } else { 'other' }
    return [pscustomobject]@{ Kind = $kind; Process = $process; Jar = $jar }
}

# The gleaner-dispatch jar on a process's command line, as written there, or $null.
function Get-JarOf($Process) {
    if (-not $Process -or -not $Process.CommandLine) { return $null }
    if ($Process.CommandLine -match '-jar\s+(?:"([^"]+)"|(\S+))') {
        $jar = if ($Matches[1]) { $Matches[1] } else { $Matches[2] }
        if ((Split-Path $jar -Leaf) -like 'gleaner-dispatch-*.jar') { return $jar }
    }
    return $null
}

# Only a full path into this folder's backend\build\libs counts. A relative path depends on the
# folder the process was started in, which Windows does not tell us, so it never counts.
function Test-IsOurJar([string]$Jar) {
    if (-not [IO.Path]::IsPathRooted($Jar)) { return $false }
    $folder = [IO.Path]::GetFullPath((Split-Path $Jar)).TrimEnd('\')
    return [string]::Equals($folder, [IO.Path]::GetFullPath($JarDir).TrimEnd('\'), [StringComparison]::OrdinalIgnoreCase)
}

function Format-Owner($State) {
    $text = "$($State.Process.Name) (process $($State.Process.ProcessId))"
    if ($State.Jar) { $text += ", running $($State.Jar)" }
    return $text
}

# ---- Commands -------------------------------------------------------------------------------

function Invoke-Start {
    $state = Get-PortState
    switch ($state.Kind) {
        'ours' {
            Write-Line "Gleaner Dispatch is already running (process $($state.Process.ProcessId)) at http://127.0.0.1:$Port/. Not starting a second copy."
            return
        }
        'other' { Stop-WithError "port $Port is taken by another Gleaner Dispatch, not started from this folder: $(Format-Owner $state). Not starting a second copy." }
        'foreign' { Stop-WithError "port $Port is taken by $(Format-Owner $state). Stop it, or set GLEANER_PORT to another port." }
    }

    $javaw = Find-Javaw
    $jar = Find-Jar
    New-Item -ItemType Directory -Force -Path (Split-Path $LogFile) | Out-Null

    # One string: Start-Process in PowerShell 5.1 does not quote list items that contain spaces.
    # The log setting makes Spring Boot write to a file that rolls over daily and at 10 MB.
    $arguments = "-jar `"$jar`" `"--logging.file.name=$LogFile`""
    if (-not $PSCmdlet.ShouldProcess("$javaw $arguments", 'Start')) { return }
    # The app inherits these; the log file and the app then agree on the data folder.
    $env:GLEANER_CONFIG_DIR = $ConfigDir
    $env:GLEANER_DATA_DIR = $DataDir
    $process = Start-Process -FilePath $javaw -ArgumentList $arguments -WorkingDirectory $BackendDir -PassThru

    Write-Line "Starting Gleaner Dispatch (process $($process.Id)) with $javaw, log in $LogFile ..."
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

# Stops what is on the port if it is ours (or another Gleaner Dispatch, with -Force).
# Returns $true when nothing of ours is left running, $false after saying why not. With
# -NotOursIsFine (uninstall), a program on the port that is not ours is reported and left alone
# without counting as a failure.
function Stop-Gleaner([switch]$NotOursIsFine) {
    $state = Get-PortState
    $leaveAlone = { param([string]$Text) if ($NotOursIsFine) { Write-Line $Text; $true } else { Write-Problem $Text; $false } }
    switch ($state.Kind) {
        'none' {
            Write-Line "Gleaner Dispatch is not running (nothing listens on port $Port)."
            return $true
        }
        'foreign' {
            return & $leaveAlone "Port $Port is taken by $(Format-Owner $state), which is not Gleaner Dispatch. Not stopping it."
        }
        'other' {
            if (-not $Force) {
                return & $leaveAlone "The Gleaner Dispatch on port $Port was not started from this folder ($(Format-Owner $state)). Not stopping it; add -Force to stop it anyway."
            }
        }
    }
    $processId = $state.Process.ProcessId
    if (-not $PSCmdlet.ShouldProcess("process $processId ($($state.Jar)) and the agents it started", 'Stop Gleaner Dispatch')) { return $true }

    # /T takes the agents the app started with it; /F because a window-less Java cannot be asked to close.
    & taskkill.exe /PID $processId /T /F | Out-Null
    $deadline = (Get-Date).AddSeconds(15)
    while ((Get-PortState).Kind -ne 'none' -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 300 }
    if ((Get-PortState).Kind -ne 'none') {
        Write-Problem "process $processId is still listening on port $Port."
        return $false
    }
    Write-Line "Gleaner Dispatch stopped (process $processId)."
    return $true
}

function Invoke-Stop {
    if (-not (Stop-Gleaner)) { exit 1 }
}

function Invoke-Status {
    $task = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    $lastFailed = $false
    if ($task) {
        $info = $task | Get-ScheduledTaskInfo
        $ran = $info.LastRunTime -and $info.LastRunTime.Year -gt 2000
        $lastRun = if ($ran) { $info.LastRunTime } else { 'never' }
        # 267011 (0x41303) is "has not yet run".
        $lastFailed = $ran -and $info.LastTaskResult -ne 0 -and $info.LastTaskResult -ne 267011
        Write-Line "Start at sign-in: yes (scheduled task '$TaskName', $($task.State), last started $lastRun, last result $($info.LastTaskResult))"
    } else {
        Write-Line 'Start at sign-in: no (run "gleaner-service install" to turn it on)'
    }

    $state = Get-PortState
    switch ($state.Kind) {
        'ours' {
            $answers = if (Test-Answers) { 'answers' } else { 'does not answer yet' }
            Write-Line "Running:          yes, process $($state.Process.ProcessId) since $($state.Process.CreationDate), $answers at http://127.0.0.1:$Port/"
        }
        'other' { Write-Line "Running:          no. A Gleaner Dispatch is running on port $Port, but it is not this install's: $(Format-Owner $state)" }
        'foreign' { Write-Line "Running:          no; port $Port is taken by $(Format-Owner $state)" }
        'none' { Write-Line "Running:          no (nothing listens on port $Port)" }
    }

    Write-Line "This install:     $Root"
    Write-Line "Folders:          config $ConfigDir, data $DataDir"
    Write-Line "App log:          $(Format-LogFile $LogFile)"
    Write-Line "Service log:      $(Format-LogFile $ServiceLog)"

    # The last thing the script logged was an error (or the task says the last start failed): show it.
    if (Test-Path -LiteralPath $ServiceLog) {
        $tail = @(Get-Content -LiteralPath $ServiceLog -Tail 10)
        if ($lastFailed -or ($tail -and $tail[-1] -match '^\S+ \S+ ERROR ')) {
            Write-Line 'The last start or stop failed. The end of the service log:'
            $tail | ForEach-Object { Write-Line "  $_" }
        }
    }
}

function Format-LogFile([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return "$Path (not written yet)" }
    $log = Get-Item -LiteralPath $Path
    return "$Path ($([math]::Ceiling($log.Length / 1KB)) KB, last written $($log.LastWriteTime))"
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
    Write-Line "Logs:            $LogFile, $ServiceLog"

    if (-not $PSCmdlet.ShouldProcess($TaskName, 'Register the scheduled task')) { return }
    # Fail now, not at the next sign-in, when there is no Java 21 or no jar.
    Find-Javaw | Out-Null
    Find-Jar | Out-Null
    Register-ScheduledTask -TaskName $TaskName -InputObject $task -Force | Out-Null
    Write-Line "Registered. Gleaner Dispatch will start each time you sign in. Starting it now:"
    Invoke-Start
}

# Removing the task never depends on stopping the app: first the task, then the app, and both
# outcomes are reported.
function Invoke-Uninstall {
    $task = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    if (-not $task) {
        Write-Line "There is no scheduled task '$TaskName'; nothing to remove."
    } elseif ($PSCmdlet.ShouldProcess($TaskName, 'Remove the scheduled task')) {
        Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
        Write-Line "Removed the scheduled task '$TaskName'. Gleaner Dispatch no longer starts when you sign in."
    }
    if (-not (Stop-Gleaner -NotOursIsFine)) { exit 1 }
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
