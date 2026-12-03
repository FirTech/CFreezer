# Active Broadcast Freeze Probe

This isolated test APK occupies its manifest broadcast receiver main thread for 25 seconds. Send only to a disposable test emulator with the Freezer module enabled. Do not target a personal app.

Build from the ASCII-mapped project path:

```powershell
X:\Freezer-Tombstone\gradlew.bat -p X:\Freezer-Tombstone\tools\anr-probe assembleDebug --no-daemon
```

The receiver is sent with `am broadcast --receiver-foreground`. The expected behavior is that the active receiver prevents its app from being frozen, the callback logs both `BEGIN` and `END` with the same run ID, and the system-server PID remains stable. The script checks the probe PID against module freeze logs so historical runs cannot affect the result.

After the run, force-stop and uninstall `dev.tombstone.anrprobe`, verify no probe process remains, and confirm `/data/misc/Freezer/ApplicationSettings.json` has its original hash.

## Two harnesses

| Script | Answers |
|---|---|
| `verify-broadcasting-tag.ps1` | Does the producer fire, and does the `Settings.Global` snapshot carry `BROADCASTING` while the receiver runs and drop it afterwards? |
| `capture-broadcasting-tag-ui.ps1` | Does the monitor **row** actually render the green `广播` tag, and does it give way to a frozen tag once the receiver ends? |

Both uninstall the probe and hash `ApplicationSettings.json` before and after. Neither reboots the device; hook-side changes need a manual restart to take effect.

## Two traps that produce false negatives

**Never start the probe process before sending the broadcast.** The broadcast must cold-start it. An already-running probe is a background app, so the core freezes it on the next attempt (`freezeInterval` is 5 s here); a frozen process cannot execute its receiver, so the receiver counter stays at zero and the exemption never appears. Starting the process first yields a run that looks like "the producer never fires" even though the code is correct.

**The tag renders on the 应用列表 tab, not the landing page.** `capture-broadcasting-tag-ui.ps1` taps it (`541,1835`) before capturing; a screenshot of the landing page proves nothing about a list row. The probe APK declares an activity for the same class of reason: the list only shows packages that declare one (`PackageUtils.java:207-211`), so an installer-only APK can never produce a visible row. That activity is never launched - it only makes the package eligible.
