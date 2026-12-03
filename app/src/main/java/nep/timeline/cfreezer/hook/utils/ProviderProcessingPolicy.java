package nep.timeline.cfreezer.hook.utils;

public final class ProviderProcessingPolicy {
    public static final int MODE_IGNORE = 0;
    public static final int MODE_BLOCK = 1;
    public static final int MODE_UNFREEZE = 2;
    public static final int MODE_ONLY_BLOCK_DOCUMENTS = 3;
    public static final int MODE_ONLY_UNFREEZE_DOCUMENTS = 4;

    private ProviderProcessingPolicy() {
    }

    public static boolean shouldBlock(int mode, boolean documentProvider) {
        return mode == MODE_BLOCK || (mode == MODE_ONLY_BLOCK_DOCUMENTS && documentProvider);
    }

    public static boolean shouldUnfreeze(int mode, boolean documentProvider) {
        return mode == MODE_UNFREEZE || (mode == MODE_ONLY_UNFREEZE_DOCUMENTS && documentProvider);
    }

    public static boolean shouldBlockFrozenProvider(int mode, boolean documentProvider, boolean appFrozen) {
        return appFrozen && shouldBlock(mode, documentProvider);
    }

    static boolean isMiSoundHealthQuery(String caller, String owner, String authority) {
        return "com.miui.misound".equals(caller) && "com.mi.health".equals(owner)
                && "com.mi.health.provider.main".equals(authority);
    }

    public static boolean isDocumentProvider(String authority, String providerName) {
        return containsDocumentMarker(authority) || containsDocumentMarker(providerName);
    }

    private static boolean containsDocumentMarker(String value) {
        if (value == null)
            return false;
        String normalized = value.toLowerCase();
        return normalized.contains("documents") || normalized.contains("documentsprovider");
    }
}
