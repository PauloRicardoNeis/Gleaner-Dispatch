# Finds a java.exe that is Java 21 or newer, which Gleaner Dispatch needs.
#
# Run as a script (gleaner.cmd does), it prints that java.exe's full path, or says on stderr where it
# looked and exits with 1, printing nothing on stdout. Dot-sourced (gleaner-service.ps1 does), it
# only defines Find-Java, which returns the path or the lines explaining why there is none.
#
# Where it looks, in this order (the first Java 21 or newer wins):
#   1. GLEANER_JAVA_HOME, for a Java that is only for Gleaner Dispatch
#   2. JAVA_HOME
#   3. every java.exe on the PATH, including launchers that stand in for one (Oracle's javapath,
#      scoop and Chocolatey shims): those are asked where their Java really is
#   4. %USERPROFILE%\.jdks (where IntelliJ IDEA and Gradle put downloaded JDKs) and the usual
#      install folders under Program Files, newest version first
# The shell launcher ./gleaner follows the same order for Linux and macOS.

$FindJavaMinimumVersion = 21

# The major version and the real java.exe behind a java.exe. A JDK says its version in the "release"
# file next to its bin folder; anything else, a shim for example, is asked, and tells where its
# Java lives (java.home). Returns $null when it cannot be run.
function Get-JavaInfo([string]$JavaExe) {
    $release = Join-Path (Split-Path (Split-Path $JavaExe)) 'release'
    if (Test-Path -LiteralPath $release) {
        $line = Select-String -LiteralPath $release -Pattern '^JAVA_VERSION="([^"]+)"' | Select-Object -First 1
        if ($line) { return [pscustomobject]@{ Major = ConvertTo-MajorVersion $line.Matches[0].Groups[1].Value; Exe = $JavaExe } }
    }
    # Started as a plain process: PowerShell 5.1 turns a native program's stderr, where Java
    # writes all of this, into errors that stop the script.
    try {
        $info = New-Object System.Diagnostics.ProcessStartInfo
        $info.FileName = $JavaExe
        $info.Arguments = '-XshowSettings:properties -version'
        $info.UseShellExecute = $false
        $info.RedirectStandardError = $true
        $info.RedirectStandardOutput = $true
        $info.CreateNoWindow = $true
        $process = [System.Diagnostics.Process]::Start($info)
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $text = $process.StandardError.ReadToEnd() + $stdout.Result
        $process.WaitForExit()
    } catch {
        return $null
    }
    if ($text -notmatch '(?m)^\s*java\.version = (\S+)') { return $null }
    $major = ConvertTo-MajorVersion $Matches[1]
    $exe = $JavaExe
    if ($text -match '(?m)^\s*java\.home = (.+?)\s*$') {
        $real = Join-Path $Matches[1] 'bin\java.exe'
        if (Test-Path -LiteralPath $real) { $exe = $real }
    }
    return [pscustomobject]@{ Major = $major; Exe = $exe }
}

# "21.0.12" -> 21, "17" -> 17, "1.8.0_402" -> 8.
function ConvertTo-MajorVersion([string]$Version) {
    $parts = $Version.Split('.')
    if ($parts[0] -eq '1' -and $parts.Count -gt 1) { return [int]$parts[1] }
    return [int]($parts[0] -replace '\D.*$', '')
}

# java.exe files under a folder of JDKs (each in its own subfolder), newest version first.
function Get-JavaInFolder([string]$Folder) {
    if (-not $Folder -or -not (Test-Path -LiteralPath $Folder)) { return @() }
    $found = Get-ChildItem -LiteralPath $Folder -Directory -ErrorAction SilentlyContinue |
        ForEach-Object { Join-Path $_.FullName 'bin\java.exe' } |
        Where-Object { Test-Path -LiteralPath $_ }
    return @($found | Sort-Object { $i = Get-JavaInfo $_; if ($i) { $i.Major } else { 0 } } -Descending)
}

# Returns @{ Path = <java.exe> } or @{ Problem = <lines saying where it looked> }.
function Find-Java {
    $candidates = New-Object System.Collections.Generic.List[object]
    $add = {
        param([string]$Where, [string]$JavaExe)
        if ($JavaExe -and (Test-Path -LiteralPath $JavaExe)) {
            $candidates.Add([pscustomobject]@{ Where = $Where; Path = (Resolve-Path -LiteralPath $JavaExe).Path })
        }
    }

    if ($env:GLEANER_JAVA_HOME) { & $add 'GLEANER_JAVA_HOME' (Join-Path $env:GLEANER_JAVA_HOME 'bin\java.exe') }
    if ($env:JAVA_HOME) { & $add 'JAVA_HOME' (Join-Path $env:JAVA_HOME 'bin\java.exe') }
    Get-Command java.exe -All -CommandType Application -ErrorAction SilentlyContinue |
        ForEach-Object { & $add 'the PATH' $_.Source }

    $folders = @(Join-Path $env:USERPROFILE '.jdks')
    foreach ($programFiles in @($env:ProgramFiles, ${env:ProgramFiles(x86)}) | Where-Object { $_ }) {
        foreach ($vendor in 'Eclipse Adoptium', 'Java', 'Microsoft', 'BellSoft', 'Zulu', 'Amazon Corretto', 'Semeru') {
            $folders += Join-Path $programFiles $vendor
        }
    }
    foreach ($folder in $folders) {
        foreach ($exe in Get-JavaInFolder $folder) { & $add $folder $exe }
    }

    $tooOld = @()
    $seen = @{}
    foreach ($candidate in $candidates) {
        if ($seen.ContainsKey($candidate.Path)) { continue }
        $seen[$candidate.Path] = $true
        $info = Get-JavaInfo $candidate.Path
        if ($info -and $info.Major -ge $FindJavaMinimumVersion) { return @{ Path = $info.Exe } }
        $what = if ($info) { "is Java $($info.Major)" } else { 'did not say its version' }
        $tooOld += "  $($candidate.Path) (from $($candidate.Where)) $what"
    }

    $problem = @("No Java $FindJavaMinimumVersion or newer was found.")
    if ($tooOld) { $problem += 'Found only:'; $problem += $tooOld }
    $problem += 'Looked at GLEANER_JAVA_HOME, JAVA_HOME, the PATH, %USERPROFILE%\.jdks and the JDK folders under Program Files.'
    $problem += "Install a Java $FindJavaMinimumVersion JDK (for example Temurin $FindJavaMinimumVersion from https://adoptium.net/temurin/releases/?version=$FindJavaMinimumVersion),"
    $problem += 'or set GLEANER_JAVA_HOME to the folder of one.'
    return @{ Problem = $problem }
}

if ($MyInvocation.InvocationName -ne '.') {
    $found = Find-Java
    if ($found.Path) {
        Write-Output $found.Path
        exit 0
    }
    foreach ($line in $found.Problem) { [Console]::Error.WriteLine($line) }
    exit 1
}
