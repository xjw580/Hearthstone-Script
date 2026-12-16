param(
    [Parameter(Mandatory)][string]$PackageDirectory,
    [Parameter(Mandatory)][string]$ReportDirectory
)
$ErrorActionPreference = 'Stop'
$entry = Join-Path $PackageDirectory 'hs-script.exe'
if (Test-Path -LiteralPath (Join-Path $PackageDirectory 'config')) { throw 'Expected clean configuration' }
New-Item -ItemType Directory -Path $ReportDirectory -Force | Out-Null
$principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator) -or ![Environment]::UserInteractive) {
    throw 'The packaged EXE requires an elevated interactive Windows desktop runner.'
}

function Test-Launch([int]$Run) {
    $start = [Diagnostics.ProcessStartInfo]::new($entry, '--window=MAIN')
    $start.WorkingDirectory = $PackageDirectory
    $start.UseShellExecute = $false
    $launcher = [Diagnostics.Process]::Start($start)
    $owned = @($launcher)
    $timer = [Diagnostics.Stopwatch]::StartNew()
    try {
        do {
            $children = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($launcher.Id)" |
                Where-Object { $_.Name -in 'java.exe','javaw.exe' -and $_.CommandLine.Contains($PackageDirectory) }
            foreach ($child in $children) {
                if ($child.ProcessId -notin $owned.Id) { $owned += Get-Process -Id $child.ProcessId }
            }
            $alive = @($owned | Where-Object { !$_.HasExited })
            if (!$alive) { throw "Launch $Run exited before showing the main window" }
            foreach ($process in $alive) { $process.Refresh() }
            $window = $alive | Where-Object { $_.MainWindowTitle -eq 'hs-script' -and $_.Responding } | Select-Object -First 1
            if ($window) { break }
            if ($timer.Elapsed.TotalSeconds -gt 60) { throw "Launch $Run main window timeout" }
            Start-Sleep -Milliseconds 150
        } while ($true)
        if (!$window.CloseMainWindow()) { throw 'Main window rejected close request' }
        foreach ($process in $owned) {
            if (!$process.WaitForExit(20000) -or $process.ExitCode -ne 0) {
                throw "Launch $Run failed to exit cleanly: $($process.Id)"
            }
        }
        foreach ($file in Get-ChildItem -LiteralPath $PackageDirectory -Recurse -File) {
            [IO.File]::Open($file.FullName, 'Open', 'Read', 'None').Dispose()
        }
        "Launch $Run passed" | Add-Content -LiteralPath (Join-Path $ReportDirectory 'launcher.log')
    } catch {
        $_ | Out-String | Add-Content -LiteralPath (Join-Path $ReportDirectory 'launcher.log')
        throw
    } finally {
        foreach ($process in $owned) {
            if (!$process.HasExited) { $process.Kill($true); $process.WaitForExit(5000) | Out-Null }
            $process.Dispose()
        }
        $log = Join-Path $PackageDirectory 'log'
        if (Test-Path -LiteralPath $log) { Copy-Item -LiteralPath $log -Destination (Join-Path $ReportDirectory "run-$Run") -Recurse -Force }
    }
}

Test-Launch 1
Test-Launch 2
