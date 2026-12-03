package nep.timeline.cfreezer.hook.services;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.FrozenRW;

/**
 * Releases cgroup-v1 frozen processes that the kernel has already been asked to kill.
 *
 * <p>The v1 freezer does not deliver SIGKILL to a frozen task: the signal waits in the pending set
 * until something thaws the cgroup. Measured on the test device — {@code kill -9} on a frozen pid
 * leaves it in {@code /dev/freezer/frozen/cgroup.procs} with {@code SigPnd: 0x100} and state
 * {@code D}; writing the pid to {@code /thaw} lets the signal land and the process exits. cgroup v2
 * has no such behaviour (the same test with {@code cgroup.freeze=1} kills immediately), so this is
 * a v1-only failure mode.
 *
 * <p>Without the sweep, an application killed while frozen (lmkd under memory pressure, force-stop,
 * uninstall) keeps its memory forever: it cannot exit, AMS never sees a death, and no thaw is ever
 * sent for it. That is the "V1 内存泄漏" shape — not a kernel leak, a process that can never die.
 *
 * <p>Runs only when the V1 method is selected, reads one cgroup file plus one {@code status} per
 * frozen pid every 30 seconds, and does nothing on an idle device.
 */
public final class V1KillSweeper {
    static final long INTERVAL_MS = 30_000L;
    private static volatile boolean started;

    private V1KillSweeper() {
    }

    public static void start() {
        if (started) {
            return;
        }
        started = true;
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "V1KillSweeper");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(
                V1KillSweeper::sweepSafely, INTERVAL_MS, INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private static void sweepSafely() {
        try {
            sweep();
        } catch (Throwable ignored) {
            // A sweep must never take the scheduler down; the next tick retries.
        }
    }

    /** Thaws every frozen pid with a queued SIGKILL. Returns how many were released. */
    static int sweep() {
        if (!FrozenRW.isV1Selected()) {
            return 0;
        }
        int released = 0;
        List<Integer> pids = FrozenRW.membershipFrozenPids();
        for (Integer pid : pids) {
            if (pid == null || !FrozenRW.killPending(pid)) {
                continue;
            }
            if (FrozenRW.thawMembershipPid(pid)) {
                released++;
                Log.i("V1 冻结进程收到 SIGKILL -> 已解冻让其退出 -> pid=" + pid);
            }
        }
        return released;
    }
}
