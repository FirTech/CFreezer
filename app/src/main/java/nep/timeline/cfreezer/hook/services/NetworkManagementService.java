package nep.timeline.cfreezer.hook.services;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;

public class NetworkManagementService {
    public static volatile Object instance;
    private static Object mNetdService;
    private static Class<?> UidRangeParcel;
    private static volatile boolean socketDestroyUnavailable;

    public static void setInstance(Object obj, ClassLoader classLoader) {
        instance = obj;
        mNetdService = XposedHelpers.getObjectField(obj, "mNetdService");
        UidRangeParcel = XposedHelpers.findClass("android.net.UidRangeParcel", classLoader);
    }

    public static void socketDestroy(AppRecord appRecord) {
        if (appRecord == null || mNetdService == null || UidRangeParcel == null)
            return;
        if (socketDestroyUnavailable)
            return;

        try {
            Object uidRangeParcels = Array.newInstance(UidRangeParcel, 1);
            int uid = appRecord.getUid();
            Array.set(uidRangeParcels, 0, newUidRangeParcel(UidRangeParcel, uid));
            XposedHelpers.callMethod(mNetdService, "socketDestroy", uidRangeParcels, new int[0]);
            Log.d(appRecord.getPackageNameWithUser() + " disconnect network sockets");
        } catch (Throwable throwable) {
            String summary = throwableSummary(throwable);
            if (isPermanentUnsupported(throwable)) {
                socketDestroyUnavailable = true;
                Log.w("disconnect network sockets disabled: " + summary);
                return;
            }
            Log.w(appRecord.getPackageNameWithUser() + " disconnect network sockets failed: " + summary);
        }
    }

    static Object newUidRangeParcel(Class<?> parcelClass, int uid) throws ReflectiveOperationException {
        try {
            Constructor<?> constructor = parcelClass.getDeclaredConstructor(int.class, int.class);
            constructor.setAccessible(true);
            return constructor.newInstance(uid, uid);
        } catch (NoSuchMethodException ignored) {
            Object parcel = parcelClass.getDeclaredConstructor().newInstance();
            setIntField(parcel, "start", uid);
            setIntField(parcel, "stop", uid);
            return parcel;
        }
    }

    private static void setIntField(Object target, String name, int value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(target, value);
    }

    static boolean isPermanentUnsupported(Throwable throwable) {
        return rootCause(throwable) instanceof UnsupportedOperationException;
    }

    static String throwableSummary(Throwable throwable) {
        Throwable root = rootCause(throwable);
        String message = root.getMessage();
        return root.getClass().getSimpleName() + (message == null || message.isEmpty() ? "" : ": " + message);
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable root = throwable == null ? new RuntimeException("unknown") : throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }
}
