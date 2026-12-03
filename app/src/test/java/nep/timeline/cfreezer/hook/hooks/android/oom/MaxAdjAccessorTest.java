package nep.timeline.cfreezer.hook.hooks.android.oom;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MaxAdjAccessorTest {
    private static final class DirectRecord {
        int mMaxAdj = 900;
    }

    private static final class State {
        int mMaxAdj = 900;
    }

    private static final class NestedRecord {
        final State mState = new State();
    }

    private static final class UnsupportedRecord {
        String mMaxAdj = "900";
    }

    @Test
    public void overridesAndRestoresDirectMaxAdj() {
        DirectRecord record = new DirectRecord();

        MaxAdjAccessor.Access access = MaxAdjAccessor.resolve(record);

        assertTrue(access.apply(500));
        assertEquals(500, record.mMaxAdj);
        assertTrue(access.restore());
        assertEquals(900, record.mMaxAdj);
    }

    @Test
    public void resolvesNestedProcessStateMaxAdj() {
        NestedRecord record = new NestedRecord();

        assertTrue(MaxAdjAccessor.resolve(record).apply(800));
        assertEquals(800, record.mState.mMaxAdj);
    }

    @Test
    public void unknownLayoutsAreNoOps() {
        MaxAdjAccessor.Access access = MaxAdjAccessor.resolve(new UnsupportedRecord());

        assertFalse(access.apply(500));
        assertFalse(access.restore());
    }
}
