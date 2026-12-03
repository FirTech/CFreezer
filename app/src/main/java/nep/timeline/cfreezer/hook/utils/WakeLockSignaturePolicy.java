package nep.timeline.cfreezer.hook.utils;

import android.os.Build;
import android.os.IBinder;
import android.os.WorkSource;

/**
 * {@code PowerManagerService.acquireWakeLockInternal} 的参数签名判据。
 *
 * <p>只有两个输入（是否三星、SDK_INT），却有三个分支；抽成纯函数是为了能在 JVM 单元测试里
 * 覆盖全部分支 —— hook 本体依赖 Xposed 与 system_server，无法单测。
 *
 * <p>与 Cirno 的差异仅为**结构**：Cirno 把这三个分支内联在 hook 的 {@code getTargetParam()} 里，
 * 这里搬进独立类。返回的参数数组与 Cirno 逐项一致。
 */
public final class WakeLockSignaturePolicy {
    private WakeLockSignaturePolicy() {
    }

    public static Object[] parameterTypes(boolean samsung, int sdkInt) {
        if (samsung && sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            return new Object[]{IBinder.class, int.class, int.class, String.class, String.class, WorkSource.class,
                    String.class, int.class, int.class, "android.os.IWakeLockCallback", boolean.class};
        if (sdkInt > Build.VERSION_CODES.S_V2)
            return new Object[]{IBinder.class, int.class, int.class, String.class, String.class, WorkSource.class,
                    String.class, int.class, int.class, "android.os.IWakeLockCallback"};
        return new Object[]{IBinder.class, int.class, int.class, String.class, String.class, WorkSource.class,
                String.class, int.class, int.class};
    }
}
