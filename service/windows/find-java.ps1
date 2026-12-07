# Prints the full path of a java.exe that is Java 21 or newer, which Gleaner Dispatch needs.
# Used by gleaner.cmd and gleaner-service.ps1. When there is none, it says on stderr where it looked
# and exits with 1, printing nothing on stdout.
#
# Where it looks, in this order (the first Java 21 or newer wins):
#   1. GLEANER_JAVA_HOME, for a Java that is only for Gleaner Dispatch
#   2. JAVA_HOME
#   3. every java.exe on the PATH
#   4. %USERPROFILE%\.jdks (where IntelliJ IDEA and Gradle put downloaded JDKs) and the usual
#      install folders under Program Files, newest version first

$ErrorActionPreference = 'Stop'

$MinimumVersion = 21

# The major version of a java.exe: from the "release" file next to its bin folder, else by asking it.
function Get-JavaMajorVersion([string]$JavaExe) {
    $release = Join-Path (Split-Path (Split-Path $JavaExe)) 'release'
    if (Test-Path -LiteralPath $release) {
        $line = Select-String -LiteralPath $release -Pattern '^JAVA_VERSION="([^"]+)"' | Select-Object -First 1
        if ($line) { return ConvertTo-MajorVersion $line.Matches[0].Groups[1].Value }
    }
    try {
        # "java -version" writes to stderr; 2>&1 turns those lines into records, hence "| Out-String".
        $text = & $JavaExe -version 2>&1 | Out-String
        if ($text -match 'version "([^"]+)"') { return ConvertTo-MajorVersion $Matches[1] }
    } catch { }
    return 0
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
    return @($found | Sort-Object { Get-JavaMajorVersion $_ } -Descending)
}

$candidates = New-Object System.Collections.Generic.List[object]
function Add-Candidate([string]$Where, [string]$JavaExe) {
    if ($JavaExe -and (Test-Path -LiteralPath $JavaExe)) {
        $candidates.Add([pscustomobject]@{ Where = $Where; Path = (Resolve-Path -LiteralPath $JavaExe).Path })
    }
}

if ($env:GLEANER_JAVA_HOME) { Add-Candidate 'GLEANER_JAVA_HOME' (Join-Path $env:GLEANER_JAVA_HOME 'bin\java.exe') }
if ($env:JAVA_HOME) { Add-Candidate 'JAVA_HOME' (Join-Path $env:JAVA_HOME 'bin\java.exe') }
Get-Command java.exe -All -CommandType Application -ErrorAction SilentlyContinue |
    ForEach-Object { Add-Candidate 'the PATH' $_.Source }

$folders = @(Join-Path $env:USERPROFILE '.jdks')
foreach ($programFiles in @($env:ProgramFiles, ${env:ProgramFiles(x86)}) | Where-Object { $_ }) {
    foreach ($vendor in 'Eclipse Adoptium', 'Java', 'Microsoft', 'BellSoft', 'Zulu', 'Amazon Corretto', 'Semeru') {
        $folders += Join-Path $programFiles $vendor
    }
}
foreach ($folder in $folders) {
    foreach ($exe in Get-JavaInFolder $folder) { Add-Candidate $folder $exe }
}

$tooOld = @()
$seen = @{}
foreach ($candidate in $candidates) {
    if ($seen.ContainsKey($candidate.Path)) { continue }
    $seen[$candidate.Path] = $true
    $version = Get-JavaMajorVersion $candidate.Path
    if ($version -ge $MinimumVersion) {
        Write-Output $candidate.Path
        exit 0
    }
    $tooOld += "  $($candidate.Path) (from $($candidate.Where)) is Java $version"
}

$message = @("No Java $MinimumVersion or newer was found.")
if ($tooOld) { $message += 'Found only older ones:'; $message += $tooOld }
$message += 'Looked at GLEANER_JAVA_HOME, JAVA_HOME, the PATH, %USERPROFILE%\.jdks and the JDK folders under Program Files.'
$message += "Install a Java $MinimumVersion JDK (for example Temurin $MinimumVersion from https://adoptium.net/temurin/releases/?version=$MinimumVersion),"
$message += 'or set GLEANER_JAVA_HOME to the folder of one.'
foreach ($line in $message) { [Console]::Error.WriteLine($line) }
exit 1
