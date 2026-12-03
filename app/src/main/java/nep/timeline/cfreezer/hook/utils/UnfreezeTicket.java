package nep.timeline.cfreezer.hook.utils;

import java.util.concurrent.atomic.AtomicLong;

import android.os.SystemClock;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;

/** In-memory trace of one thaw request. Shadow checks never grant or deny recovery. */
public record UnfreezeTicket(String requestId, int uid, int generation, Origin origin,
                             Authorization authorization, long expiresAt) {
    public enum Origin { AMS_HANDOFF, EXECUTOR, UPSTREAM }
    public enum KernelThawSource {
        CONFIG_RELOAD, JOB_RECHECK, SYSTEM_FREEZE_UNSUPPORTED, CONCURRENT_FREEZE_CANCEL,
        FOREGROUND_FREEZE_ROLLBACK, FOREGROUND_FREEZE_CORRECTION, TOP_ADJ_CORRECTION,
        QUEUED_THAW, AUTOFILL, INPUT_METHOD, ACTIVE_TASK, AUTHORIZED_REQUEST,
        TEMPORARY_WAKE, BINDER_CALLBACK, SYNC_BINDER_TRANSACTION
    }
    public enum Authorization {
        USER_ACTIVITY, SHELL_ACTIVITY, FOREGROUND_ACTIVITY, SHARESHEET_SELECTION, VISIBLE_WINDOW, ACTIVE_TASK, FOREGROUND_PROVIDER,
        FOREGROUND_SERVICE, VERIFIED_EXIT_DEPENDENCY, TRUSTED_PUSH, BOUND_WIDGET_UPDATE,
        WIDGET_INTERACTION, NOTIFICATION_INTERACTION, ALARM_CLOCK, APPROVED_JOB,
        CONFIGURED_INTERVAL, ANR_FALLBACK, ACCOUNT_SYNC, QUICK_SETTINGS_TILE, HARDWARE_MEDIA_KEY
    }

    /** A confirmed executor write that observers can correlate with the same freeze generation. */
    public record ConfirmedThaw(UnfreezeTicket ticket, KernelThawSource source) {
        public boolean matchesGeneration(int uid, int originallyFrozenGeneration, int currentGeneration) {
            return ticket.uid() == uid && ticket.generation() == originallyFrozenGeneration
                    && currentGeneration == originallyFrozenGeneration + 1;
        }

        public String fields() {
            return " requestId=" + ticket.requestId() + " targetUid=" + ticket.uid()
                    + " freezeGeneration=" + ticket.generation() + " kernelThawSource=" + source;
        }
    }

    private static final String ID_PREFIX = Long.toHexString(System.currentTimeMillis()) + "-";
    private static final AtomicLong NEXT_REQUEST_ID = new AtomicLong();
    private static final long OBSERVATION_WINDOW_MS = 5_000L;
    private static final ThreadLocal<UnfreezeTicket> SCOPED = new ThreadLocal<>();

    public static UnfreezeTicket issue(int uid, int generation, Origin origin) {
        return new UnfreezeTicket(ID_PREFIX + NEXT_REQUEST_ID.incrementAndGet(), uid, generation, origin, null, 0);
    }

    /** Only an upstream caller with concrete policy evidence may call this. */
    public static UnfreezeTicket authorize(AppRecord app, Authorization authorization) {
        if (app == null || authorization == null || (!app.isFrozen() && !FrozenUidIndex.contains(app.getUid())))
            return null;
        var ticket = new UnfreezeTicket(ID_PREFIX + NEXT_REQUEST_ID.incrementAndGet(), app.getUid(),
                app.freezeGeneration(), Origin.UPSTREAM, authorization,
                SystemClock.uptimeMillis() + OBSERVATION_WINDOW_MS);
        ticket.log("issued", "");
        return ticket;
    }

    /** Scope is the synchronous framework call, never a UID-wide lookup of recent requests. */
    public static Scope enter(UnfreezeTicket ticket) {
        if (ticket == null) return null;
        var previous = SCOPED.get();
        SCOPED.set(ticket);
        return new Scope(previous);
    }

    public record Scope(UnfreezeTicket previous) {
        public void close() {
            if (previous == null) SCOPED.remove();
            else SCOPED.set(previous);
        }
    }

    public static boolean inAuthorizedScope() {
        return SCOPED.get() != null;
    }

    public static UnfreezeTicket scoped(int uid, int generation) {
        return scoped(uid, generation, SystemClock.uptimeMillis());
    }

    static UnfreezeTicket scoped(int uid, int generation, long uptime) {
        var ticket = SCOPED.get();
        return ticket != null && "matched".equals(ticket.authorizationCheck(uid, generation, uptime)) ? ticket : null;
    }

    public static UnfreezeTicket forPendingRecovery(UnfreezeTicket queued, UnfreezeTicket incoming,
                                                     int uid, int generation, long uptime) {
        if (queued != null && "matched".equals(queued.authorizationCheck(uid, generation, uptime)))
            return queued;
        return incoming != null && "matched".equals(incoming.authorizationCheck(uid, generation, uptime))
                ? incoming : null;
    }

    /** The executor advances the generation when it claims the original freeze for recovery. */
    public boolean coversInFlightProviderThaw(int targetUid, int currentGeneration, long uptime) {
        return authorization == Authorization.FOREGROUND_PROVIDER
                && currentGeneration == generation + 1
                && "matched".equals(authorizationCheck(targetUid, generation, uptime));
    }

    public String authorizationCheck(int targetUid, int currentGeneration) {
        return authorizationCheck(targetUid, currentGeneration, authorization == null ? 0L : SystemClock.uptimeMillis());
    }

    String authorizationCheck(int targetUid, int currentGeneration, long uptime) {
        if (authorization == null) return "none";
        String match = verification(targetUid, currentGeneration);
        if (!"matched".equals(match)) return match;
        return uptime < expiresAt ? "matched" : "expired";
    }

    public String verification(int targetUid, int freezeGeneration) {
        if (uid != targetUid) return "uid_mismatch";
        if (generation != freezeGeneration) return "generation_mismatch";
        return "matched";
    }

    public void log(String stage, String detail) {
        // Raw diagnostics use the existing asynchronous journal and do not form a timeline row.
        Log.i("WAKE_TICKET mode=shadow requestId=" + requestId
                + " targetUid=" + uid + " freezeGeneration=" + generation
                + " wakeId=" + uid + "/" + generation + " ticketOrigin=" + origin
                + " ticketStage=" + stage + " authorization=" + (authorization == null ? "none" : authorization) + detail);
    }
}
