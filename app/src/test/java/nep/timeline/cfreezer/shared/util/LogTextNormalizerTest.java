package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LogTextNormalizerTest {
    @Test
    public void repairsLosslessGbkMojibakeAtTheLoggingBoundary() {
        assertEquals("\u7cfb\u7edf", LogTextNormalizer.normalize("\u7eef\u8364\u7cba"));
        assertEquals("\u4e34\u65f6\u89e3\u51bb", LogTextNormalizer.normalize("\u6d93\u5b58\u6902\u7459\uff45\u5595"));
    }

    @Test
    public void preservesNormalChineseAndAsciiText() {
        assertEquals("\u4e34\u65f6\u89e3\u51bb", LogTextNormalizer.normalize("\u4e34\u65f6\u89e3\u51bb"));
        assertEquals("Intent", LogTextNormalizer.normalize("Intent"));
    }
}
