$ErrorActionPreference = 'Stop'

Add-Type @'
using System;
using System.Runtime.InteropServices;

public static class DesktopWindow {
    private const uint WM_CLOSE = 0x0010;

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool PostMessage(IntPtr window, uint message, IntPtr wParam, IntPtr lParam);

    public static bool Close(IntPtr window) {
        return PostMessage(window, WM_CLOSE, IntPtr.Zero, IntPtr.Zero);
    }
}
'@

$project = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$launcher = Join-Path $project 'application/build/install/desktop/bin/desktop.bat'
$agent = Join-Path $project 'application/build/libs/windows-smoke-agent.jar'
$scratch = New-Item -ItemType Directory -Path (Join-Path $env:RUNNER_TEMP "colony-smoke-$([guid]::NewGuid())")
$signals = New-Item -ItemType Directory -Path (Join-Path $scratch 'signals')
$defaultDesktopOpts = $env:DESKTOP_OPTS
$launches = @()

function Start-Desktop($role, $saves) {
    $env:DESKTOP_OPTS = $defaultDesktopOpts
    if ($role -ne 'smoke') {
        $env:DESKTOP_OPTS += " `"-javaagent:$agent=$role`" `"-Dcolony.smoke.signals=$($signals.FullName)`""
    }
    $arguments = '/d /s /c ""{0}" "{1}" --autosave-ticks=60"' -f $launcher, $saves
    Start-Process $env:ComSpec -ArgumentList $arguments -WorkingDirectory $scratch.FullName -PassThru -NoNewWindow `
        -RedirectStandardOutput (Join-Path $scratch "$role.log") `
        -RedirectStandardError (Join-Path $scratch "$role.err.log")
}

function Wait-Ready($process, $description, [scriptblock]$condition) {
    $deadline = [DateTime]::UtcNow.AddSeconds(90)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($process.HasExited) { throw "Desktop exited early ($($process.ExitCode)) while $description" }
        $result = & $condition
        if ($result) { return $result }
        Start-Sleep -Milliseconds 100
    }
    throw "Timed out while $description"
}

function Wait-Signal($process, $name) {
    $path = Join-Path $signals $name
    Wait-Ready $process "waiting for $name" {
        if (Test-Path -LiteralPath $path) { Get-Content -LiteralPath $path -Raw }
    }
}

function Close-Desktop($process, $window) {
    if (!$window -or ![DesktopWindow]::Close($window)) { throw 'Could not send WM_CLOSE' }
    if (!$process.WaitForExit(60000)) { throw 'Desktop did not exit after WM_CLOSE' }
    if ($process.ExitCode -ne 0) { throw "Desktop returned exit code $($process.ExitCode)" }
}

try {
    $smoke = Start-Desktop 'smoke' (Join-Path $scratch 'empty-saves')
    $launches += $smoke
    $window = Wait-Ready $smoke 'opening the installed desktop window' {
        Get-Process -Name java -ErrorAction SilentlyContinue |
            Where-Object { $_.StartTime -ge $smoke.StartTime -and $_.MainWindowTitle -eq 'Colony Stories' } |
            Select-Object -First 1 -ExpandProperty MainWindowHandle
    }
    Close-Desktop $smoke $window
    Write-Host 'The installed desktop opened its native window and exited on WM_CLOSE.'

    $saves = Join-Path $scratch 'shared-saves'
    $owner = Start-Desktop 'owner' $saves
    $launches += $owner
    $ownerJvm = [int](Wait-Signal $owner 'owner-saved')

    $reader = Start-Desktop 'reader' $saves
    $launches += $reader
    $readerJvm = [int](Wait-Signal $reader 'reader-locked')
    Write-Host 'The second JVM showed the save lock notice.'

    $lastTick = [long](Wait-Signal $owner 'owner-advanced')
    Close-Desktop $owner (Get-Process -Id $ownerJvm).MainWindowHandle
    New-Item -ItemType File -Path (Join-Path $signals 'owner-closed') | Out-Null

    $recoveredTick = [long](Wait-Signal $reader 'reader-recovered')
    if ($recoveredTick -ne $lastTick) { throw "Expected tick $lastTick, recovered tick $recoveredTick" }
    Close-Desktop $reader (Get-Process -Id $readerJvm).MainWindowHandle
    Write-Host "The second JVM recovered tick $recoveredTick in pause after native close."
} finally {
    $env:DESKTOP_OPTS = $defaultDesktopOpts
    foreach ($process in $launches) {
        if (!$process.HasExited) { taskkill.exe /PID $process.Id /T /F | Out-Host }
    }
    foreach ($log in Get-ChildItem -Path $scratch -Filter '*.log') {
        Write-Host $log.Name
        Get-Content -LiteralPath $log.FullName
    }
    Remove-Item -LiteralPath $scratch.FullName -Recurse -Force
}
