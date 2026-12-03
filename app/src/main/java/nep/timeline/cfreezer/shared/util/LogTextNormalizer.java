package nep.timeline.cfreezer.shared.util;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** Repairs text supplied by external hooks that was losslessly decoded with GBK. */
public final class LogTextNormalizer {
    private static final Charset GBK = Charset.forName("GBK");

    private LogTextNormalizer() {
    }

    public static String normalize(String value) {
        if (value == null || value.isEmpty() || isAscii(value)) {
            return value == null ? "" : value;
        }

        final String repaired;
        try {
            repaired = new String(value.getBytes(GBK), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return value;
        }

        if (repaired.equals(value)
                || repaired.indexOf('\ufffd') >= 0
                || !containsCjk(repaired)
                || !looksLikeCompactMojibake(value, repaired)) {
            return value;
        }
        return repaired;
    }

    private static boolean isAscii(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) > 0x7f) {
                return false;
            }
        }
        return true;
    }

    private static boolean looksLikeCompactMojibake(String source, String repaired) {
        return source.length() >= 2
                && repaired.length() < source.length()
                && countCjk(source) >= 2;
    }

    private static boolean containsCjk(String value) {
        return countCjk(value) > 0;
    }

    private static int countCjk(String value) {
        int count = 0;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character >= '\u4e00' && character <= '\u9fff') {
                count++;
            }
        }
        return count;
    }
}
