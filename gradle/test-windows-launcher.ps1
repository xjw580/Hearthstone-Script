param(
    [Parameter(Mandatory)][string]$PackageDirectory,
    [Parameter(Mandatory)][string]$ReportDirectory
)
$ErrorActionPreference = 'Stop'
$PackageDirectory = (Get-Item -LiteralPath $PackageDirectory).FullName
$entry = Join-Path $PackageDirectory 'hs-script.exe'
if (Test-Path -LiteralPath (Join-Path $PackageDirectory 'config')) { throw 'Expected clean configuration' }
New-Item -ItemType Directory -Path $ReportDirectory -Force | Out-Null
$principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator) -or ![Environment]::UserInteractive) {
    throw 'The packaged EXE requires an elevated interactive Windows desktop runner.'
}

$report = Join-Path $ReportDirectory 'launcher.log'
$entryHash = (Get-FileHash -LiteralPath $entry).Hash
$instanceName = '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\.exe$'
$owned = [Collections.Generic.List[Diagnostics.Process]]::new()
$paths = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)

function Start-Instance {
    $start = [Diagnostics.ProcessStartInfo]::new($entry, '--window=MAIN')
    $start.WorkingDirectory = $PackageDirectory
    $start.UseShellExecute = $false
    $launcher = [Diagnostics.Process]::Start($start)
    $owned.Add($launcher)
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        $child = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($launcher.Id)" |
            Where-Object { $_.Name -match $instanceName -and (Split-Path -Parent $_.ExecutablePath) -eq $PackageDirectory }
        if ($child) { break }
        if ($launcher.HasExited -and $launcher.ExitCode -ne 0) { throw "Entry failed with $($launcher.ExitCode)" }
        if ($timer.Elapsed.TotalSeconds -gt 10) { throw "No instance found for entry $($launcher.Id)" }
        Start-Sleep -Milliseconds 30
    } while ($true)

    if (@($child).Count -ne 1) { throw 'Expected one direct instance per launch' }
    $process = Get-Process -Id $child.ProcessId
    # Keep the process handle even when the single-instance guard exits immediately.
    $null = $process.Handle
    if ($process.Path -ne $child.ExecutablePath) { throw 'Unexpected instance path' }
    $owned.Add($process)
    if (!$launcher.WaitForExit(10000) -or $launcher.ExitCode -ne 0) { throw 'Entry did not exit cleanly' }
    if (!$paths.Add($child.ExecutablePath)) { throw "Reused instance name $($child.Name)" }
    if ((Get-FileHash -LiteralPath $child.ExecutablePath).Hash -ne $entryHash) { throw 'Incomplete EXE or embedded JAR' }
    "Entry $($launcher.Id) started $($process.Id) $($child.Name)" | Add-Content -LiteralPath $report
    return $process
}

function Wait-MainWindow($Process) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        $Process.Refresh()
        if ($Process.HasExited) { throw "Instance $($Process.Id) exited before showing the main window" }
        if ($Process.MainWindowTitle -eq 'hs-script' -and $Process.Responding) { return }
        if ($timer.Elapsed.TotalSeconds -gt 60) { throw "Instance $($Process.Id) main window timeout" }
        Start-Sleep -Milliseconds 150
    } while ($true)
}

function Assert-CleanExit($Process) {
    if (!$Process.WaitForExit(20000) -or $Process.ExitCode -ne 0) {
        throw "Instance $($Process.Id) failed to exit cleanly"
    }
}

$unrelated = Join-Path $PackageDirectory "$([guid]::NewGuid()).exe"
[IO.File]::Copy((Join-Path $PackageDirectory 'update.exe'), $unrelated)
try {
    $first = Start-Instance
    Wait-MainWindow $first
    $firstPath = $first.Path
    $firstWindow = $first.MainWindowHandle
    $duplicate = Start-Instance
    Assert-CleanExit $duplicate
    $first.Refresh()
    if ($first.HasExited -or !(Test-Path -LiteralPath $firstPath) -or
        $first.MainWindowHandle -ne $firstWindow -or !$first.Responding) {
        throw 'Duplicate launch disrupted the original instance'
    }
    if (!$first.CloseMainWindow()) { throw 'Main window rejected close request' }
    Assert-CleanExit $first
    'Single-instance guard and normal close passed' | Add-Content -LiteralPath $report

    $crashed = Start-Instance
    Wait-MainWindow $crashed
    $crashed.Kill()
    if (!$crashed.WaitForExit(10000)) { throw 'Crash simulation failed' }
    $restarted = Start-Instance
    Wait-MainWindow $restarted
    foreach ($path in $paths) {
        if ($path -ne $restarted.Path -and (Test-Path -LiteralPath $path)) { throw "Stale instance $path" }
    }
    if (!(Test-Path -LiteralPath $unrelated)) { throw 'Cleanup removed an unrelated GUID-named executable' }
    if (!$restarted.CloseMainWindow()) { throw 'Restarted window rejected close request' }
    Assert-CleanExit $restarted
    foreach ($file in Get-ChildItem -LiteralPath $PackageDirectory -Recurse -File) {
        [IO.File]::Open($file.FullName, 'Open', 'Read', 'None').Dispose()
    }
    'Crash cleanup, restart and file release passed' | Add-Content -LiteralPath $report
} catch {
    $_ | Out-String | Add-Content -LiteralPath $report
    throw
} finally {
    [IO.File]::Delete($unrelated)
    foreach ($process in $owned) {
        if (!$process.HasExited) { $process.Kill($true); $process.WaitForExit(5000) | Out-Null }
        $process.Dispose()
    }
    $log = Join-Path $PackageDirectory 'log'
    if (Test-Path -LiteralPath $log) { Copy-Item -LiteralPath $log -Destination $ReportDirectory -Recurse -Force }
}
