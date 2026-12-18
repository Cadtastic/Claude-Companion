#Requires -Version 5.1
<#
.SYNOPSIS
    Runs the R1 setup tool with the first Python 3.10+ found.
.DESCRIPTION
    A thin launcher. All logic lives in the r1setup Python package next to this
    file, so Windows, macOS and Linux behave the same. See docs/setup-script.md.
.EXAMPLE
    .\r1-setup.ps1 --dry-run
#>
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$versionCheck = 'import sys; sys.exit(0 if sys.version_info >= (3, 10) else 1)'

$candidates = @(
    @{ Exe = 'py'; Prefix = @('-3') },
    @{ Exe = 'python'; Prefix = @() },
    @{ Exe = 'python3'; Prefix = @() }
)

foreach ($candidate in $candidates) {
    if (-not (Get-Command $candidate.Exe -ErrorAction SilentlyContinue)) { continue }
    $prefix = $candidate.Prefix
    try {
        # Under 'Stop', Windows PowerShell 5.1 throws if a native program writes to a
        # redirected stderr (the Microsoft Store python stub does), so treat that as "no".
        & $candidate.Exe @prefix -c $versionCheck 2>$null
        if ($LASTEXITCODE -ne 0) { continue }
    }
    catch { continue }

    $previous = $env:PYTHONPATH
    $env:PYTHONPATH = if ($previous) { "$here;$previous" } else { $here }
    try {
        & $candidate.Exe @prefix -m r1setup @args
        exit $LASTEXITCODE
    }
    finally {
        $env:PYTHONPATH = $previous
    }
}

[Console]::Error.WriteLine('Python 3.10 or newer is required. Install it with "winget install Python.Python.3.13" (or from python.org with "Add python.exe to PATH" ticked), open a new terminal and run this again.')
exit 1
