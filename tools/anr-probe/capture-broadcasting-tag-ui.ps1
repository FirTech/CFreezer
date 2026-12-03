<#
    Captures the monitor row of an application whose broadcast receiver is executing, so the
    rendered tag can be read rather than inferred.

    Do not start the probe process beforehand. The broadcast itself must cold-start it: a
    process that already exists as a background application gets frozen by the core on the next
    freeze attempt (freezeInterval is 5s here), and a frozen process cannot execute its
    receiver, so the receiver counter stays at zero and the exemption never appears. Letting
    the broadcast create the process is what puts an executing receiver in front of the core.

    The probe APK declares an activity on purpose: the monitor list only shows packages that
    declare one, so an installer-only APK would be filtered out before any row could render.
    The activity is never launched here - it only makes the package eligible.

    The receiver occupies its main thread for 25 seconds, which is far longer than the freeze
    interval, so every freeze attempt inside that window sees it and reschedules. The entry
    therefore stays published for the whole window, and the tag is expected for as long as it
    does: a row showing the green exemption tag rather than a frozen tag.
#>
param(
    [string]$Serial = "127.0.0.1:7555",
    [string]$EvidenceDir = (Join-Path $PSScriptRoot "evidence\ui")
)

$ErrorActionPreference = "Continue"
$adb = "D:\APP\android-sdk\platform-tools\adb.exe"
$apk = Join-Path $PSScriptRoot "build\outputs\apk\debug\AnrRecoveryProbe-debug.apk"
$packageName = "dev.tombstone.anrprobe"
$component = "$packageName/.AnrProbeReceiver"
$action = "$packageName.BLOCK_FOR_ANR"
$modulePackage = "nep.timeline.freezerUI"
$reasonsKey = "freezer_monitor_dynamic_reasons"
$runId = [guid]::NewGuid().ToString("N")

New-Item -ItemType Directory -Force -Path $EvidenceDir | Out-Null
$installedByScript = $false
$broadcastProcess = $null
$observations = New-Object System.Collections.Generic.List[string]
$captured = 0

function Get-ShellText([string]$Command) {
    $lines = @(& $adb -s $Serial shell $Command 2>&1) |
        Where-Object { $_ -ne $null -and ([string]$_).Trim().Length -gt 0 }
    if ($lines.Count -eq 0) { return "" }
    return ([string]($lines | Select-Object -First 1)).Trim()
}

function Save-Screenshot([string]$Name) {
    $remote = "/data/local/tmp/$Name.png"
    $local = Join-Path $EvidenceDir "$Name.png"
    Get-ShellText "screencap -p $remote" | Out-Null
    & $adb -s $Serial pull $remote $local 2>&1 | Select-String 'pulled' | ForEach-Object { $_.Line }
    Get-ShellText "rm -f $remote" | Out-Null
}

try {
    if (-not (Test-Path -LiteralPath $apk)) { throw "Probe APK not found: $apk" }
    $existing = Get-ShellText "pm path $packageName"
    if ($existing) { throw "Refusing to replace an already-installed package: $existing" }

    & $adb -s $Serial install $apk 2>&1 | Select-String 'Success|Failure' | ForEach-Object { $_.Line }
    $installedByScript = $true

    # Only the monitor is started. The probe must not have a process yet, otherwise the core
    # freezes it before the broadcast can reach it.
    # The list is polled only while it is visible, so the screen has to be on and the monitor in
    # the foreground for the row to repaint at all.
    Get-ShellText "input keyevent KEYCODE_WAKEUP" | Out-Null
    Get-ShellText "wm dismiss-keyguard" | Out-Null
    Start-Sleep -Seconds 1
    Get-ShellText "am start -n $modulePackage/.MainActivity" | Out-Null
    Start-Sleep -Seconds 4

    # The list is a separate tab from the landing page, and the exemption tag is rendered in a
    # list row. Open it before any capture: screenshots of the landing page prove nothing.
    Get-ShellText "input tap 541 1835" | Out-Null
    Start-Sleep -Seconds 4
    Save-Screenshot "00-list-before"

    $broadcastProcess = Start-Process -FilePath $adb `
        -ArgumentList @("-s", $Serial, "shell", "am", "broadcast", "--receiver-foreground",
                        "-n", $component, "-a", $action, "--es", "runId", $runId) `
        -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $EvidenceDir "broadcast.out") `
        -RedirectStandardError (Join-Path $EvidenceDir "broadcast.err")

    $started = Get-Date
    while (((Get-Date) - $started).TotalSeconds -lt 34) {
        $elapsed = "{0,5:N1}s" -f ((Get-Date) - $started).TotalSeconds
        $reasons = Get-ShellText "settings get global $reasonsKey"
        $present = $reasons -match [regex]::Escape($packageName)
        $probePid = Get-ShellText "pidof $packageName"
        $observations.Add(("{0}  reported={1} pid={2}  {3}" -f $elapsed, $present, $probePid, $reasons))

        if ($present) {
            # The monitor polls every 1.2s, so one short beat after the entry is published the
            # row has had a chance to repaint.
            Start-Sleep -Milliseconds 1500
            if ($captured -lt 4) {
                $captured++
                Save-Screenshot ("0{0}-list-tag-{1}s" -f $captured, [int]((Get-Date) - $started).TotalSeconds)
            }
        }
        Start-Sleep -Seconds 1
    }

    # Once the receiver ends, the next freeze attempt succeeds, so the row should have moved on.
    Start-Sleep -Seconds 10
    Save-Screenshot "09-list-after"
    $observations.Add(("{0,5:N1}s  after      {1}" -f ((Get-Date) - $started).TotalSeconds, (Get-ShellText "settings get global $reasonsKey")))

    "OBSERVATIONS:"
    $observations | ForEach-Object { $_ }
    $observations | Set-Content -Path (Join-Path $EvidenceDir "observations.txt") -Encoding UTF8
    "SCREENSHOTS_CAPTURED=$captured"

    & $adb -s $Serial shell "su -c 'cp /data/misc/Freezer/log/current.log /data/local/tmp/v4.log; chmod 644 /data/local/tmp/v4.log'" 2>&1 | Out-Null
    & $adb -s $Serial pull /data/local/tmp/v4.log (Join-Path $EvidenceDir "current.log") 2>&1 | Select-String 'pulled'
    & $adb -s $Serial shell "su -c 'rm -f /data/local/tmp/v4.log'" 2>&1 | Out-Null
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

Get-ChildItem $EvidenceDir | Select-Object Name, Length
