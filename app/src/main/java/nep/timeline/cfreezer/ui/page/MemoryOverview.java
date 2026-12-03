package nep.timeline.cfreezer.ui.page;

import java.util.HashMap;
import java.util.Map;

public final class MemoryOverview {
    public final boolean physicalAvailable, swapAvailable;
    /**
     * Swap/ZRAM totals from {@code /proc/meminfo}. On Android the swap device is zram, so "swap"
     * here is the compressed store rather than a separate disk partition; the card labels it as
     * ZRAM for that reason. These values are valid only when {@link #swapAvailable} is true, where
     * zero total means swap is genuinely not enabled.
     */
    public final long totalBytes, availableBytes, usedBytes;
    public final long swapTotalBytes, swapFreeBytes, swapUsedBytes;

    private MemoryOverview(long total, long available, long swapTotal, long swapFree) {
        physicalAvailable = total > 0 && available >= 0 && available <= total;
        swapAvailable = swapTotal >= 0 && swapFree >= 0 && swapFree <= swapTotal;
        totalBytes = physicalAvailable ? total : -1;
        availableBytes = physicalAvailable ? available : -1;
        usedBytes = physicalAvailable ? total - available : -1;
        swapTotalBytes = swapAvailable ? swapTotal : -1;
        swapFreeBytes = swapAvailable ? swapFree : -1;
        swapUsedBytes = swapAvailable ? swapTotal - swapFree : -1;
    }

    public static MemoryOverview unavailable() {
        return new MemoryOverview(-1, -1, -1, -1);
    }

    public static MemoryOverview parse(String text) {
        if (text == null || text.length() > 131072) return unavailable();
        Map<String, Long> values = new HashMap<>();
        for (String line : text.split("\n")) {
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String key = line.substring(0, colon).trim();
            if (!key.equals("MemTotal") && !key.equals("MemAvailable")
                    && !key.equals("SwapTotal") && !key.equals("SwapFree")) continue;
            long bytes = -1;
            String[] parts = line.substring(colon + 1).trim().split("\\s+");
            if (parts.length == 2 && parts[1].equals("kB")) {
                try {
                    long kb = Long.parseLong(parts[0]);
                    if (kb >= 0 && kb <= Long.MAX_VALUE / 1024) bytes = kb * 1024;
                } catch (NumberFormatException ignored) { }
            }
            values.put(key, values.containsKey(key) ? -1L : bytes);
        }
        return new MemoryOverview(values.getOrDefault("MemTotal", -1L),
                values.getOrDefault("MemAvailable", -1L),
                values.getOrDefault("SwapTotal", -1L), values.getOrDefault("SwapFree", -1L));
    }
}
