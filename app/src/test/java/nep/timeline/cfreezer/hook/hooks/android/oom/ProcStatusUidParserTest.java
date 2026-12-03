package nep.timeline.cfreezer.hook.hooks.android.oom;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ProcStatusUidParserTest {
    @Test
    public void parsesRealUidRowsAndRejectsMalformedStatus() {
        assertEquals(10321, ProcStatusUidParser.parseUid("Name:\ttest\nUid:\t10321\t10321\t10321\t10321\n"));
        assertEquals(-1, ProcStatusUidParser.parseUid("Name:\ttest\nUid:\tabc\n"));
        assertEquals(-1, ProcStatusUidParser.parseUid("Name:\ttest\n"));
    }
}
