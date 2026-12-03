param(
    [string]$Serial = "127.0.0.1:16416"
)

$ErrorActionPreference = "Stop"
$adb = "D:\APP\android-sdk\platform-tools\adb.exe"
$apk = Join-Path $PSScriptRoot "build\outputs\apk\debug\AnrRecoveryProbe-debug.apk"
$packageName = "dev.tombstone.anrprobe"
$component = "$packageName/.AnrProbeReceiver"
$action = "$packageName.BLOCK_FOR_ANR"
$settingsPath = "/data/misc/Freezer/ApplicationSettings.json"
$moduleLogGlob = "/data/adb/lspd/log/modules_*.log"
$installedByScript = $false
$broadcastProcess = $null
$settingsBefore = $null
$systemServerBefore = $null
$runId = [guid]::NewGuid().ToString("N")
$stdoutPath = Join-Path $env:TEMP ("broadcast-probe-" + $runId + ".out")
$stderrPath = Join-Path $env:TEMP ("broadcast-probe-" + $runId + ".err")

try {
    if (-not (Test-Path -LiteralPath $apk)) {
        throw "Probe APK not found. Build it first: X:\gradlew.bat -p X:\tools\anr-probe assembleDebug --no-daemon"
    }

    $api = (& $adb -s $Serial shell getprop ro.build.version.sdk).Trim()
    if ($api -ne "35") {
        throw "This controlled run is pinned to Android API 35; connected API is $api."
    }

    $existingPackage = & $adb -s $Serial shell pm path $packageName
    if ($existingPackage) {
        throw "Refusing to replace an already-installed package: $existingPackage"
    }

    $settingsBefore = (& $adb -s $Serial shell su -c "sha256sum $settingsPath").Split(" ")[0]
    $systemServerBefore = (& $adb -s $Serial shell pidof system_server).Trim()
    if (-not $systemServerBefore) {
        throw "system_server PID unavailable before the test."
    }

    & $adb -s $Serial install $apk
    if ($LASTEXITCODE -ne 0) {
        throw "Probe APK installation failed."
    }
    $installedByScript = $true

    $broadcastProcess = Start-Process `
        -FilePath $adb `
        -ArgumentList @("-s", $Serial, "shell", "am", "broadcast", "--receiver-foreground", "-n", $component, "-a", $action, "--es", "runId", $runId) `
        -PassThru `
        -WindowStyle Hidden `
        -RedirectStandardOutput $stdoutPath `
        -RedirectStandardError $stderrPath

    $deadline = [DateTimeOffset]::UtcNow.AddSeconds(40)
    $probeLogs = @()
    $beginLine = $null
    $endLine = $null
    while ([DateTimeOffset]::UtcNow -lt $deadline) {
        $logcat = & $adb -s $Serial logcat -d -v brief -t 5000
        $probeLogs = @($logcat | Where-Object { $_ -like "*BroadcastFreezeProbe*runId=$runId*" })
        $beginLine = $probeLogs | Where-Object { $_ -match "BEGIN pid=" } | Select-Object -First 1
        $endLine = $probeLogs | Where-Object { $_ -match "END pid=" } | Select-Object -First 1
        if ($endLine) {
            break
        }

        Start-Sleep -Seconds 1
    }

    if (-not $beginLine -or -not $endLine) {
        throw "Probe BEGIN/END logs did not appear for run $runId within 40 seconds."
    }

    if ($beginLine -notmatch "BEGIN pid=(\d+)") {
        throw "Could not parse probe PID from: $beginLine"
    }
    $probePid = $Matches[1]

    $moduleLines = & $adb -s $Serial shell su -c "grep -F $packageName $moduleLogGlob"
    $freezeLines = @($moduleLines | Where-Object { $_ -like "*冻结成功*pid=$probePid*" })
    if ($freezeLines.Count -gt 0) {
        throw "Probe process $probePid was frozen while its receiver was active: $freezeLines"
    }

    if (-not $broadcastProcess.WaitForExit(10000)) {
        throw "Foreground broadcast command did not finish after receiver END."
    }

    $systemServerAfter = (& $adb -s $Serial shell pidof system_server).Trim()
    if ($systemServerBefore -ne $systemServerAfter) {
        throw "system_server PID changed: $systemServerBefore -> $systemServerAfter"
    }

    "ACTIVE_RECEIVER_FREEZE=prevented"
    "PROBE_RUN_ID=$runId"
    "PROBE_PID=$probePid"
    "SYSTEM_SERVER_PID=$systemServerAfter"
    "PROBE_BEGIN=$beginLine"
    "PROBE_END=$endLine"
}
finally {
    if ($broadcastProcess) {
        try {
            $broadcastProcess.Refresh()
            if (-not $broadcastProcess.HasExited) {
                Stop-Process -Id $broadcastProcess.Id -Force -ErrorAction SilentlyContinue
            }
        } catch {
            Write-Warning "Could not inspect or stop adb broadcast process: $_"
        }
    }

    if ($installedByScript) {
        & $adb -s $Serial shell am force-stop $packageName | Out-Null
        & $adb -s $Serial uninstall $packageName | Out-Null
    }

    if (Test-Path -LiteralPath $stdoutPath) {
        Remove-Item -LiteralPath $stdoutPath -Force
    }
    if (Test-Path -LiteralPath $stderrPath) {
        Remove-Item -LiteralPath $stderrPath -Force
    }
}

if ($settingsBefore) {
    $settingsAfter = (& $adb -s $Serial shell su -c "sha256sum $settingsPath").Split(" ")[0]
    if ($settingsBefore -ne $settingsAfter) {
        throw "ApplicationSettings.json changed during the test: $settingsBefore -> $settingsAfter"
    }

    "APPLICATION_SETTINGS_SHA256=$settingsAfter"
}

$remainingPackage = & $adb -s $Serial shell pm path $packageName
$remainingPid = (& $adb -s $Serial shell pidof $packageName).Trim()
if ($remainingPackage -or $remainingPid) {
    throw "Probe cleanup incomplete: package=$remainingPackage pid=$remainingPid"
}

"PROBE_CLEANUP=complete"
