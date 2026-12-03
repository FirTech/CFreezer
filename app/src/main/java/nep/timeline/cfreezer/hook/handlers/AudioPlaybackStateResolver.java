package nep.timeline.cfreezer.hook.handlers;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.handlers.AudioPlaybackStatePolicy.PlayerEvidence;
import nep.timeline.cfreezer.hook.handlers.AudioPlaybackStatePolicy.SessionEvidence;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.hook.virtuals.AudioPlaybackConfigurationReflect;

/** Combines actual player state with the app's user-scoped media session when necessary. */
final class AudioPlaybackStateResolver {
    private static final long SNAPSHOT_MS = 750L;
    private static final AtomicBoolean warnedPlayerUnavailable = new AtomicBoolean();
    private static final AtomicBoolean warnedSessionUnavailable = new AtomicBoolean();
    private static final AtomicInteger playerRevision = new AtomicInteger();
    // Owned by the audio probe worker. Invalidating from an audio event never waits for a query.
    private static Snapshot snapshot;
    private static boolean routingObserved;

    private record Snapshot(long time, int revision, Map<Integer, PlayerEvidence> players, Set<Integer> otherStreams) {}

    private AudioPlaybackStateResolver() {
    }

    static Boolean hasActivePlayback(int uid, String packageName, boolean pausedAfterLastStart, boolean background) {
        Context context = ActivityManagerService.getContext();
        if (context == null)
            return null;

        long callingIdentity = Binder.clearCallingIdentity();
        try {
            var players = readPlayers(context);
            PlayerEvidence player = players.players().get(uid);
            return AudioPlaybackStatePolicy.resolve(player, routingObserved, pausedAfterLastStart,
                    background && !players.otherStreams().contains(uid),
                    () -> readSession(context, uid, packageName), () -> readMusicOutput(context));
        } finally {
            Binder.restoreCallingIdentity(callingIdentity);
        }
    }

    static void invalidatePlayers() {
        playerRevision.incrementAndGet();
    }

    private static Snapshot readPlayers(Context context) {
        long now = SystemClock.uptimeMillis();
        int revision = playerRevision.get();
        if (snapshot != null && snapshot.revision() == revision && now - snapshot.time() < SNAPSHOT_MS)
            return snapshot;

        Map<Integer, PlayerEvidence> players = new HashMap<>();
        Set<Integer> otherStreams = new HashSet<>();
        try {
            AudioManager manager = context.getSystemService(AudioManager.class);
            if (manager != null) {
                List<AudioPlaybackConfiguration> configurations = manager.getActivePlaybackConfigurations();
                boolean unattributed = false;
                for (AudioPlaybackConfiguration configuration : configurations) {
                    AudioPlaybackConfigurationReflect player = new AudioPlaybackConfigurationReflect(configuration);
                    boolean started = player.getPlayerState() == AudioHandler.PLAYER_STATE_STARTED;
                    Boolean hasOutputRoute = started || !routingObserved ? player.hasOutputRoute() : null;
                    routingObserved |= Boolean.TRUE.equals(hasOutputRoute);
                    int uid = player.getClientUid();
                    if (uid < 0) {
                        unattributed = true;
                        continue;
                    }
                    players.merge(uid, PlayerEvidence.from(started, hasOutputRoute), PlayerEvidence::strongest);
                    if (started && configuration.getAudioAttributes().getVolumeControlStream() != AudioManager.STREAM_MUSIC)
                        otherStreams.add(uid);
                }
                if (unattributed)
                    logUnavailable(warnedPlayerUnavailable, "播放器 UID 匿名化，使用媒体会话或开始事件");
            }
        } catch (Throwable failure) {
            logUnavailable(warnedPlayerUnavailable, "播放器状态不可用，使用媒体会话或开始事件 "
                    + failure.getClass().getSimpleName());
        }
        snapshot = new Snapshot(now, revision, players, otherStreams);
        return snapshot;
    }

    private static Boolean readMusicOutput(Context context) {
        try {
            AudioManager manager = context.getSystemService(AudioManager.class);
            if (manager == null) return null;
            if (manager.isMusicActive()) return true;
            // A device-wide active stream cannot prove this UID is playing. Only a known
            // negative for local and remote output can rule out a residual music track.
            Object remote = XposedHelpers.callMethod(manager, "isMusicActiveRemotely");
            return remote instanceof Boolean active ? active : null;
        } catch (RuntimeException | LinkageError | de.robv.android.xposed.XposedHelpers.InvocationTargetError unavailable) {
            return null;
        }
    }

    private static SessionEvidence readSession(Context context, int uid, String packageName) {
        try {
            MediaSessionManager manager = context.getSystemService(MediaSessionManager.class);
            if (manager == null)
                return SessionEvidence.UNAVAILABLE;
            UserHandle user = UserHandle.getUserHandleForUid(uid);
            List<?> controllers;
            if (user.equals(Process.myUserHandle())) {
                controllers = manager.getActiveSessions(null);
            } else {
                controllers = (List<?>) XposedHelpers.callMethod(manager, "getActiveSessionsForUser",
                        new Class<?>[]{ComponentName.class, UserHandle.class}, null, user);
            }
            if (controllers == null)
                return SessionEvidence.UNAVAILABLE;
            boolean paused = false;
            boolean transitioning = false;
            for (Object item : controllers) {
                if (!(item instanceof MediaController controller) || !packageName.equals(controller.getPackageName()))
                    continue;
                PlaybackState playback = controller.getPlaybackState();
                if (playback == null)
                    continue;
                switch (playback.getState()) {
                    case PlaybackState.STATE_PLAYING -> { return SessionEvidence.PLAYING; }
                    case PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> paused = true;
                    case PlaybackState.STATE_NONE, PlaybackState.STATE_ERROR -> { }
                    default -> transitioning = true;
                }
            }
            return paused && !transitioning ? SessionEvidence.PAUSED_OR_STOPPED : SessionEvidence.OTHER;
        } catch (Throwable failure) {
            logUnavailable(warnedSessionUnavailable, "媒体会话状态不可用 " + failure.getClass().getSimpleName());
            return SessionEvidence.UNAVAILABLE;
        }
    }

    private static void logUnavailable(AtomicBoolean logged, String detail) {
        if (logged.compareAndSet(false, true))
            Log.w("音频检测降级 -> " + detail);
    }
}
