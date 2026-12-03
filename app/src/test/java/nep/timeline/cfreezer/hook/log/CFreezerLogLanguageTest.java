package nep.timeline.cfreezer.hook.log;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CFreezerLogLanguageTest {
    @Test
    public void formatsLevelNamesByConfiguredLanguage() {
        assertEquals("DEBUG", LogLanguage.level(0, LogLanguage.DEBUG));
        assertEquals("INFO", LogLanguage.level(0, LogLanguage.INFO));
        assertEquals("WARN", LogLanguage.level(0, LogLanguage.WARN));
        assertEquals("ERROR", LogLanguage.level(0, LogLanguage.ERROR));

        assertEquals("调试", LogLanguage.level(1, LogLanguage.DEBUG));
        assertEquals("信息", LogLanguage.level(1, LogLanguage.INFO));
        assertEquals("警告", LogLanguage.level(1, LogLanguage.WARN));
        assertEquals("错误", LogLanguage.level(1, LogLanguage.ERROR));

        assertEquals("デバッグ", LogLanguage.level(2, LogLanguage.DEBUG));
        assertEquals("情報", LogLanguage.level(2, LogLanguage.INFO));
        assertEquals("警告", LogLanguage.level(2, LogLanguage.WARN));
        assertEquals("エラー", LogLanguage.level(2, LogLanguage.ERROR));
    }
}
