package nep.timeline.cfreezer.hook.handlers;

import android.os.SystemClock;

import java.util.Set;

import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.entity.AppState;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;

public class AudioHandler {
    public static final int PLAYER_STATE_RELEASED = 0;
    public static final int PLAYER_STATE_IDLE = 1;
    public static final int PLAYER_STATE_STARTED = 2;
    public static final int PLAYER_STATE_PAUSED = 3;
    public static final int PLAYER_STATE_STOPPED = 4;
    public static final Set<Integer> LISTEN_EVENT = Set.of(PLAYER_STATE_RELEASED, PLAYER_STATE_IDLE,
            PLAYER_STATE_STARTED, PLAYER_STATE_PAUSED, PLAYER_STATE_STOPPED);
    private static final long START_EVENT_GRACE_MS = 2_000L;
    private static final long UNAVAILABLE_EVIDENCE_GRACE_MS = 30_000L;
    private static final long CHECK_PROGRESS_MS = 250L;

    public static void invalidatePlaybackSnapshot() {
        AudioPlaybackStateResolver.invalidatePlayers();
    }

    public static void call(AppRecord appRecord, int event, int interfaceId) {
        if (!allowsAudioExemption(appRecord))
            return;

        AppState state = appRecord.getAppState();
        state.getAudioProbe().invalidate();
        Set<Integer> players = state.getInterfaceIds();
        if (event == PLAYER_STATE_STARTED) {
            players.add(interfaceId);
            long now = SystemClock.uptimeMillis();
            state.setLastPlaybackStartUptime(now);
            state.setLastPlaybackEvidenceUptime(now);
            if (updatePlaybackState(appRecord, true, "开始事件")) {
                CFreezerHandler.sendAuthorizedThawMessage(appRecord,
                        nep.timeline.cfreezer.hook.utils.UnfreezeTicket.Authorization.ACTIVE_TASK);
                CFreezerHandler.sendFreezeMessage(appRecord, GlobalConfigs.freezeInterval());
            }
        } else {
            long now = SystemClock.uptimeMillis();
            if (players.remove(interfaceId) && (event == PLAYER_STATE_PAUSED || event == PLAYER_STATE_STOPPED))
                state.setLastPlaybackPauseUptime(now);
            requestProbe(appRecord, now, false);
        }
    }

    /** Uses event/cache evidence and can briefly defer while a worker refreshes it. */
    public static long prepareForFreeze(AppRecord appRecord) {
        if (!allowsAudioExemption(appRecord))
            return 0L;

        AppState state = appRecord.getAppState();
        long now = SystemClock.uptimeMillis();
        long startGraceMs = START_EVENT_GRACE_MS - (now - state.getLastPlaybackStartUptime());
        if (!state.getInterfaceIds().isEmpty() && startGraceMs > 0L)
            return startGraceMs;

        // The freeze executor has already verified that this target is in the background.
        requestProbe(appRecord, now, true);
        long waitMs = state.getAudioProbe().remainingWaitMs(now);
        if (waitMs > 0L)
            return Math.min(waitMs, CHECK_PROGRESS_MS);

        if (state.isAudio() && !hasRecentEvidence(state, now)) {
            updatePlaybackState(appRecord, false, "播放证据已过期");
            return Math.max(0L, GlobalConfigs.freezeInterval());
        }
        return 0L;
    }

    private static void requestProbe(AppRecord appRecord, long now, boolean backgroundFreeze) {
        AppState state = appRecord.getAppState();
        AudioProbeState probe = state.getAudioProbe();
        boolean background = backgroundFreeze || !state.isVisible();
        int revision = probe.begin(now, backgroundFreeze);
        if (revision < 0)
            return;
        boolean pausedAfterLastStart = state.getLastPlaybackPauseUptime() > state.getLastPlaybackStartUptime();
        if (!Handlers.audioProbe.post(() -> {
            Boolean active = AudioPlaybackStateResolver.hasActivePlayback(
                    appRecord.getUid(), appRecord.getPackageName(), pausedAfterLastStart, background);
            Handlers.audio.post(() -> applyProbe(appRecord, revision, active));
        })) {
            probe.complete(revision, now);
        }
    }

    private static void applyProbe(AppRecord appRecord, int revision, Boolean playback) {
        AppState state = appRecord.getAppState();
        long now = SystemClock.uptimeMillis();
        if (!state.getAudioProbe().complete(revision, now)) {
            if (allowsAudioExemption(appRecord) && state.isAudio()
                    && (state.getInterfaceIds().isEmpty()
                    || state.getLastPlaybackPauseUptime() > state.getLastPlaybackStartUptime()))
                requestProbe(appRecord, now, false);
            return;
        }
        if (!allowsAudioExemption(appRecord))
            return;

        boolean active = AudioPlaybackStatePolicy.shouldKeepAudioExemption(playback, hasRecentEvidence(state, now));
        if (Boolean.TRUE.equals(playback))
            state.setLastPlaybackEvidenceUptime(now);
        else if (Boolean.FALSE.equals(playback))
            state.setLastPlaybackEvidenceUptime(-1L);

        if (updatePlaybackState(appRecord, active, playback == null ? "播放状态暂不可用" : "播放器/媒体会话")) {
            if (active)
                CFreezerHandler.sendAuthorizedThawMessage(appRecord,
                        nep.timeline.cfreezer.hook.utils.UnfreezeTicket.Authorization.ACTIVE_TASK);
            CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, active ? GlobalConfigs.freezeInterval()
                    : nep.timeline.cfreezer.hook.utils.FrozenWakePolicy.taskRefreezeDelay());
        }
    }

    private static boolean hasRecentEvidence(AppState state, long now) {
        long evidence = state.getLastPlaybackEvidenceUptime();
        return evidence >= 0L && now - evidence < UNAVAILABLE_EVIDENCE_GRACE_MS;
    }

    private static boolean updatePlaybackState(AppRecord appRecord, boolean active, String source) {
        if (!appRecord.getAppState().setAudio(active))
            return false;
        Log.d("应用 " + appRecord.getPackageNameWithUser() + (active ? " 开始播放音频" : " 停止播放音频")
                + " 来源=" + source + " uid=" + appRecord.getUid());
        CoreMonitorNotifier.notifyAppStateChanged(appRecord, active ? "audio_start" : "audio_stop");
        return true;
    }

    public static void reconcilePolicy(AppRecord appRecord) {
        if (appRecord == null)
            return;

        AppState state = appRecord.getAppState();
        state.getAudioProbe().invalidate();
        if (!allowsAudioExemption(appRecord)) {
            state.getInterfaceIds().clear();
            state.setLastPlaybackEvidenceUptime(-1L);
            state.setLastPlaybackPauseUptime(-1L);
            updatePlaybackState(appRecord, false, "策略");
            if (!state.isVisible())
                CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, 0L);
            return;
        }
        requestProbe(appRecord, SystemClock.uptimeMillis(), false);
    }

    static boolean allowsAudioExemption(AppRecord appRecord) {
        return appRecord != null
                && CFreezerService.shouldHonorDynamicExemptions(appRecord.getPackageName(), appRecord.getUserId())
                && !AppConfigs.isForceFreezeBackgroundLevel(appRecord.getPackageName(), appRecord.getUserId())
                && AppConfigs.shouldRespectBackgroundAudio(appRecord.getPackageName(), appRecord.getUserId());
    }
}
