<#
    Verifies that an application with an executing broadcast receiver is reported with the
    broadcast exemption, and that the report is withdrawn once the receiver finishes.

    Drives the sibling anr-probe APK: its receiver occupies its main thread for 25 seconds. That
    blocking window is what makes the observation deterministic - the module reads the receiver
    counter on ProcessRecord, which is only non-zero while a receiver executes, so a momentary
    delivery would be a race rather than a test.

    The decisive evidence is the Settings.Global snapshot, because that is the only channel that
    carries reason codes to the UI (the Binder snapshot reports process state without a reason).
    Three phases must be visible in one run:
        1. before the probe process exists   -> no entry for the probe
        2. while its receiver is executing   -> an entry reading BROADCASTING
        3. after the receiver ends           -> the entry is gone again
    Phase 2 proves the producer and the write path; phase 3 proves the tag does not keep claiming
    an exemption that has ended.

    The probe is uninstalled again, and the application settings file is hashed before and after
    to show the run did not leave configuration changes behind.
#>
param(
    [string]$Serial = "127.0.0.1:7555",
    [string]$EvidenceDir = (Join-Path $PSScriptRoot "evidence"),
    [int]$ObserveSeconds = 55
)

$ErrorActionPreference = "Continue"
$adb = "D:\APP\android-sdk\platform-tools\adb.exe"
$apk = Join-Path $PSScriptRoot "build\outputs\apk\debug\AnrRecoveryProbe-debug.apk"
$packageName = "dev.tombstone.anrprobe"
$component = "$packageName/.AnrProbeReceiver"
$action = "$packageName.BLOCK_FOR_ANR"
$settingsPath = "/data/misc/Freezer/ApplicationSettings.json"
$reasonsKey = "freezer_monitor_dynamic_reasons"
$runId = [guid]::NewGuid().ToString("N")

New-Item -ItemType Directory -Force -Path $EvidenceDir | Out-Null
$timelinePath = Join-Path $EvidenceDir "settings-timeline.txt"
$installedByScript = $false
$broadcastProcess = $null
$timeline = New-Object System.Collections.Generic.List[string]
$settingsBefore = $null
$probeEntrySeen = $false
$probeEntryGone = $false

# A caller never has to guard against adb producing no output or writing to stderr.
function Get-ShellText([string]$Command) {
    $lines = @(& $adb -s $Serial shell $Command 2>&1) |
        Where-Object { $_ -ne $null -and ([string]$_).Trim().Length -gt 0 }
    if ($lines.Count -eq 0) { return "" }
    return ([string]($lines | Select-Object -First 1)).Trim()
}

try {
    if (-not (Test-Path -LiteralPath $apk)) { throw "Probe APK not found: $apk" }

    $api = Get-ShellText 'getprop ro.build.version.sdk'
    if ($api -ne "35") { throw "Pinned to Android API 35; connected API is '$api'." }

    $existing = Get-ShellText "pm path $packageName"
    if ($existing) { throw "Refusing to replace an already-installed package: $existing" }

    $settingsBefore = (Get-ShellText "su -c 'sha256sum $settingsPath'").Split(' ')[0]
    "APPLICATION_SETTINGS_BEFORE=$settingsBefore"

    & $adb -s $Serial install $apk 2>&1 | Select-String 'Success|Failure' | ForEach-Object { $_.Line }
    $installedByScript = $true

    $baseline = Get-ShellText "settings get global $reasonsKey"
    $timeline.Add(("  {0,7}  baseline                 {1}" -f "0.0s", $baseline))

    $broadcastProcess = Start-Process -FilePath $adb `
        -ArgumentList @("-s", $Serial, "shell", "am", "broadcast", "--receiver-foreground",
                        "-n", $component, "-a", $action, "--es", "runId", $runId) `
        -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $EvidenceDir "broadcast.out") `
        -RedirectStandardError (Join-Path $EvidenceDir "broadcast.err")

    $started = Get-Date
    $previousReasons = $baseline
    $previousPid = ""
    while (((Get-Date) - $started).TotalSeconds -lt $ObserveSeconds) {
        $elapsed = "{0,6:N1}s" -f ((Get-Date) - $started).TotalSeconds
        $reasons = Get-ShellText "settings get global $reasonsKey"
        $pidNow = Get-ShellText "pidof $packageName"

        if ($reasons -ne $previousReasons) {
            $timeline.Add(("{0}  reasons      CHANGED    {1}" -f $elapsed, $reasons))
            $previousReasons = $reasons
        }
        if ($pidNow -ne $previousPid) {
            $state = if ($pidNow) { "pid=$pidNow" } else { "exited" }
            $timeline.Add(("{0}  probe process           {1}" -f $elapsed, $state))
            $previousPid = $pidNow
        }

        if ($reasons -match [regex]::Escape($packageName)) {
            if (-not $probeEntrySeen) {
                $timeline.Add(("{0}  >> probe entry present" -f $elapsed))
                $probeEntrySeen = $true
            }
        } elseif ($probeEntrySeen -and -not $probeEntryGone) {
            # Gated on $probeEntryGone: without it every later sample keeps reporting the
            # withdrawal again, which reads as if the entry were flapping.
            $timeline.Add(("{0}  >> probe entry withdrawn" -f $elapsed))
            $probeEntryGone = $true
        }

        Start-Sleep -Milliseconds 300
    }

    "OBSERVED:"
    $timeline | ForEach-Object { $_ }
    $timeline | Set-Content -Path $timelinePath -Encoding UTF8
    "TIMELINE_FILE=$timelinePath"

    # The module log is pulled rather than grepped in place: its lines are Chinese and the pattern
    # would be mangled by the `adb shell` hop.
    & $adb -s $Serial shell "su -c 'cp /data/misc/Freezer/log/current.log /data/local/tmp/v1.log; chmod 644 /data/local/tmp/v1.log'" 2>&1 | Out-Null
    & $adb -s $Serial pull /data/local/tmp/v1.log (Join-Path $EvidenceDir "current.log") 2>&1 | Select-String 'pulled'
    & $adb -s $Serial shell "su -c 'rm -f /data/local/tmp/v1.log'" 2>&1 | Out-Null

    $log = Get-Content (Join-Path $EvidenceDir "current.log") -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
    if ($log) {
        $runLines = ($log -split "`n") | Where-Object { $_ -match [regex]::Escape($packageName) }
        "MODULE_LOG_LINES_FOR_PROBE=$($runLines.Count)"
        $runLines | ForEach-Object { $_.Trim() }
    }

    "PROBE_ENTRY_SEEN=$probeEntrySeen"
    "PROBE_ENTRY_WITHDRAWN=$probeEntryGone"
}
finally {
    if ($broadcastProcess) {
        try {
            $broadcastProcess.Refresh()
            if (-not $broadcastProcess.HasExited) { $broadcastProcess.WaitForExit(30000) | Out-Null }
        } catch { Write-Warning "Broadcast process inspection failed: $_" }
    }

    if ($installedByScript) {
        Get-ShellText "am force-stop $packageName" | Out-Null
        & $adb -s $Serial shell "pm uninstall $packageName" 2>&1 | Select-String 'Success|Failure' | ForEach-Object { $_.Line }
    }
}

if ($settingsBefore) {
    $after = (Get-ShellText "su -c 'sha256sum $settingsPath'").Split(' ')[0]
    "APPLICATION_SETTINGS_AFTER=$after"
    if ($settingsBefore -ne $after) { Write-Warning "ApplicationSettings.json changed during the run." }
}

$remaining = Get-ShellText "pm path $packageName"
$remainingPid = Get-ShellText "pidof $packageName"
if ($remaining -or $remainingPid) { Write-Warning "Probe cleanup incomplete: package=$remaining pid=$remainingPid" } else { "PROBE_CLEANUP=complete" }
