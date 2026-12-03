package nep.timeline.cfreezer.hook.utils;

import android.content.Intent;
import android.os.Build;

public final class BroadcastArgsResolver {
    private BroadcastArgsResolver() {
    }

    /** broadcastIntentLocked 参数里第一个 Intent 的下标；找不到返回 -1。 */
    public static int intentIndex(Class<?>[] parameterTypes) {
        if (parameterTypes == null)
            return -1;
        for (int i = 0; i < parameterTypes.length; i++)
            if (parameterTypes[i] == Intent.class)
                return i;
        return -1;
    }

    public static int userIdIndex(int sdkInt) {
        if (sdkInt > Build.VERSION_CODES.TIRAMISU)
            return 21;
        if (sdkInt > Build.VERSION_CODES.S_V2 && sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            return 20;
        return 19;
    }

    public static int senderUid(Object[] args, int sdkInt) {
        int senderUidIndex = userIdIndex(sdkInt) - 3;
        if (args == null || senderUidIndex < 0 || senderUidIndex >= args.length || !(args[senderUidIndex] instanceof Integer))
            return -1;
        return (int) args[senderUidIndex];
    }
}
