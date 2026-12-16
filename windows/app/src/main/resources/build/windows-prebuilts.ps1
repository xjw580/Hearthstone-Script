#requires -Version 7.0
param(
    [Parameter(Mandatory)][string]$JarPath,
    [Parameter(Mandatory)][string]$SourceDir,
    [Parameter(Mandatory)][string]$OutputDir
)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
$output = [IO.File]::Open((Join-Path $OutputDir 'hs-script.exe'), 'Create', 'Write')
try {
    foreach ($path in @((Join-Path $SourceDir 'exe/hs-script.exe'), $JarPath)) {
        $inputStream = [IO.File]::OpenRead($path)
        try { $inputStream.CopyTo($output) } finally { $inputStream.Dispose() }
    }
} finally { $output.Dispose() }
Copy-Item -LiteralPath (Join-Path $SourceDir 'exe/update.exe') -Destination $OutputDir
New-Item -ItemType Directory -Path (Join-Path $OutputDir 'lib') -Force | Out-Null
Copy-Item -LiteralPath (Join-Path $SourceDir 'dll') -Destination (Join-Path $OutputDir 'lib/dll') -Recurse
Copy-Item -LiteralPath (Join-Path $SourceDir 'tools') -Destination (Join-Path $OutputDir 'tools') -Recurse
