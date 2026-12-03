package nep.timeline.cfreezer.binder;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;

import nep.timeline.cfreezer.shared.local.AdvancedRuntimeController;

/**
 * Receives the monitor snapshot binder from system_server. The manager process reads this binder
 * directly; Settings.Global remains only as a boot-time fallback when the provider is unavailable.
 */
public final class MonitorBinderProvider extends ContentProvider {
    public static final String AUTHORITY = "nep.timeline.cfreezer.monitor";
    private static final String METHOD_REGISTER = "register";
    private static final String METHOD_GET = "get";
    private static final String KEY_MONITOR_SERVICE = "monitor_service";

    private static final Object LOCK = new Object();
    private static IBinder cachedBinder;
    private static IBinder.DeathRecipient deathRecipient;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (METHOD_REGISTER.equals(method)) {
            if (Binder.getCallingUid() != Process.SYSTEM_UID) {
                throw new SecurityException("only system uid can register monitor binder");
            }
            if (replaceBinder(extras == null ? null : extras.getBinder(KEY_MONITOR_SERVICE)) && getContext() != null)
                AdvancedRuntimeController.onCoreConnected(getContext());
            return Bundle.EMPTY;
        }
        if (METHOD_GET.equals(method)) {
            if (getContext() == null
                    || Binder.getCallingUid() != getContext().getApplicationInfo().uid) {
                throw new SecurityException("only manager uid can query monitor binder");
            }
            Bundle result = new Bundle();
            IBinder binder = getBinder();
            if (binder != null) {
                result.putBinder(KEY_MONITOR_SERVICE, binder);
            }
            return result;
        }
        return null;
    }

    private static boolean replaceBinder(IBinder binder) {
        synchronized (LOCK) {
            if (binder == cachedBinder)
                return false;
            clearLocked();
            if (binder == null)
                return false;
            cachedBinder = binder;
            deathRecipient = () -> {
                synchronized (LOCK) {
                    if (cachedBinder == binder)
                        clearLocked();
                }
            };
            try {
                binder.linkToDeath(deathRecipient, 0);
                return true;
            } catch (RemoteException ignored) {
                clearLocked();
                return false;
            }
        }
    }

    private static IBinder getBinder() {
        synchronized (LOCK) {
            return cachedBinder != null && cachedBinder.isBinderAlive() ? cachedBinder : null;
        }
    }

    private static void clearLocked() {
        if (cachedBinder != null && deathRecipient != null) {
            cachedBinder.unlinkToDeath(deathRecipient, 0);
        }
        cachedBinder = null;
        deathRecipient = null;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
