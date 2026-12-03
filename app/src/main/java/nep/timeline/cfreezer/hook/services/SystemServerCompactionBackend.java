package nep.timeline.cfreezer.hook.services;

import android.os.Build;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
import nep.timeline.cfreezer.shared.util.MemoryCompactionPolicy;

/** Best-effort bridge to Android's own CachedAppOptimizer with no global AMS mutations. */
public final class SystemServerCompactionBackend {
    private static final String OPTIMIZER_CLASS = "com.android.server.am.CachedAppOptimizer";
    private static final String PROFILE_CLASS = OPTIMIZER_CLASS + "$CompactProfile";
    private static final String SOURCE_CLASS = OPTIMIZER_CLASS + "$CompactSource";

    private static volatile ClassLoader systemClassLoader;
    private static volatile Class<?> optimizerClass;
    private static volatile Object optimizerInstance;
    private static volatile Object compactProfileFull;
    private static volatile Object compactSourceApp;
    private static volatile Method compactAppMethod;
    private static volatile int compactInvocationStyle;
    private static volatile boolean constructorHookInstalled;

    private SystemServerCompactionBackend() {
    }

    public static String initialize(ClassLoader classLoader) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || classLoader == null) {
            return MemoryCompactionPolicy.BACKEND_NONE;
        }
        synchronized (SystemServerCompactionBackend.class) {
            systemClassLoader = classLoader;
            if (!resolveTypesLocked(classLoader)) {
                return MemoryCompactionPolicy.BACKEND_NONE;
            }
            installConstructorHookLocked();
            captureFromActivityManagerLocked();
            resolveCompactMethodLocked();
            return currentBackend();
        }
    }

    public static String currentBackend() {
        // The bridge is complete when the class, the instance and the compact method resolved.
        // Whether the platform flag (use_compaction) is currently on is a separate, repairable
        // condition: the settings application restores the flag at startup, so the backend is
        // reported here and the disabled state is surfaced through isDisabledBySystem().
        return optimizerInstance != null && compactAppMethod != null
                ? MemoryCompactionPolicy.BACKEND_AMS
                : MemoryCompactionPolicy.BACKEND_NONE;
    }

    /** True when the bridge is complete but the platform itself disabled compaction. */
    public static boolean isDisabledBySystem() {
        return optimizerInstance != null && compactAppMethod != null
                && !MemoryCompactionPolicy.amsCompactionEnabled(readUseCompaction());
    }

    /**
     * Reads CachedAppOptimizer.useCompaction(). Null means the capability could not be read
     * (unknown build), never "disabled": keep the legacy optimistic behaviour then.
     */
    private static Boolean readUseCompaction() {
        Object optimizer = optimizerInstance;
        if (optimizer == null) {
            return null;
        }
        try {
            for (Method method : optimizer.getClass().getMethods()) {
                if (method.getName().equals("useCompaction")
                        && method.getParameterTypes().length == 0) {
                    Object value = method.invoke(optimizer);
                    return value instanceof Boolean ? (Boolean) value : null;
                }
            }
        } catch (Throwable ignored) {
            // Fall through: an unreadable flag is unknown, not disabled.
        }
        return null;
    }

    public static boolean compact(ProcessRecord processRecord) {
        if (processRecord == null || processRecord.isDeathProcess()) {
            return false;
        }
        if (!MemoryCompactionPolicy.BACKEND_AMS.equals(initialize(systemClassLoader))) {
            return false;
        }
        Object optimizer = optimizerInstance;
        Method method = compactAppMethod;
        Object profile = compactProfileFull;
        Object source = compactSourceApp;
        Object systemRecord = processRecord.getSystemInstance();
        if (optimizer == null || method == null || systemRecord == null) {
            return false;
        }
        if (compactInvocationStyle != 2 && (profile == null || source == null)) {
            return false;
        }
        try {
            Object result = compactInvocationStyle == 2
                    ? method.invoke(optimizer, systemRecord)
                    : method.invoke(optimizer, systemRecord, profile, source, true);
            return !(result instanceof Boolean) || (Boolean) result;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean resolveTypesLocked(ClassLoader classLoader) {
        if (optimizerClass != null) {
            return true;
        }
        try {
            Class<?> optimizer = XposedHelpers.findClassIfExists(OPTIMIZER_CLASS, classLoader);
            Class<?> profileClass = XposedHelpers.findClassIfExists(PROFILE_CLASS, classLoader);
            Class<?> sourceClass = XposedHelpers.findClassIfExists(SOURCE_CLASS, classLoader);
            if (optimizer == null) {
                return false;
            }
            optimizerClass = optimizer;
            if (profileClass != null && sourceClass != null && profileClass.isEnum() && sourceClass.isEnum()) {
                compactProfileFull = Enum.valueOf((Class<Enum>) profileClass, "FULL");
                compactSourceApp = Enum.valueOf((Class<Enum>) sourceClass, "APP");
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void installConstructorHookLocked() {
        if (constructorHookInstalled || optimizerClass == null) {
            return;
        }
        try {
            Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllConstructors(
                    optimizerClass,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                captureInstance(param.thisObject);
                            } catch (Throwable ignored) {
                                // A constructor hook that throws would break the optimizer itself.
                            }
                        }
                    }
            );
            constructorHookInstalled = hooks != null;
        } catch (Throwable ignored) {
            // The AMS field lookup covers optimizers constructed before this deferred hook.
        }
    }

    private static void captureFromActivityManagerLocked() {
        Object ams = ActivityManagerService.instance;
        if (ams == null || optimizerInstance != null) {
            return;
        }
        captureInstance(readField(ams, "mCachedAppOptimizer"));
        if (optimizerInstance != null) {
            return;
        }
        Object oomAdjuster = readField(ams, "mOomAdjuster");
        captureInstance(readField(oomAdjuster, "mCachedAppOptimizer"));
    }

    private static void captureInstance(Object candidate) {
        if (candidate == null || optimizerClass == null || !optimizerClass.isInstance(candidate)) {
            return;
        }
        synchronized (SystemServerCompactionBackend.class) {
            optimizerInstance = candidate;
            resolveCompactMethodLocked();
        }
    }

    private static void resolveCompactMethodLocked() {
        if (compactAppMethod != null || optimizerClass == null) {
            return;
        }
        if (compactProfileFull != null && compactSourceApp != null) {
            for (Method method : optimizerClass.getDeclaredMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (!"compactApp".equals(method.getName()) || parameters.length != 4
                        || !parameters[1].isInstance(compactProfileFull)
                        || !parameters[2].isInstance(compactSourceApp)
                        || (parameters[3] != boolean.class && parameters[3] != Boolean.class)) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    compactAppMethod = method;
                    compactInvocationStyle = 1;
                    return;
                } catch (Throwable ignored) {
                    return;
                }
            }
        }
        // Android 12 exposes the same system operation as compactAppFull(ProcessRecord), before
        // the newer profile/source overload was introduced. It remains feature-probed.
        for (Method method : optimizerClass.getDeclaredMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (!"compactAppFull".equals(method.getName()) || parameters.length != 1) {
                continue;
            }
            try {
                method.setAccessible(true);
                compactAppMethod = method;
                compactInvocationStyle = 2;
                return;
            } catch (Throwable ignored) {
                return;
            }
        }
    }

    private static Object readField(Object instance, String name) {
        if (instance == null) {
            return null;
        }
        for (Class<?> current = instance.getClass(); current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(instance);
            } catch (NoSuchFieldException ignored) {
                // Continue through the class hierarchy.
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}
