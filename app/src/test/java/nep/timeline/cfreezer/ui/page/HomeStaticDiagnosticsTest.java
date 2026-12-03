package nep.timeline.cfreezer.ui.page;

import java.lang.reflect.Proxy;
import java.util.*;
import nep.timeline.cfreezer.shared.binders.DataInterface;
import org.junit.Test;
import static org.junit.Assert.*;

public class HomeStaticDiagnosticsTest {
    @Test public void failedFieldsAreUnknownAndFailureRetainsTimestampedCache() throws Exception {
        InfoPageDataLoader.resetCacheForTests();
        DataInterface binder = (DataInterface) Proxy.newProxyInstance(DataInterface.class.getClassLoader(), new Class[]{DataInterface.class},
                (p,m,a) -> "get".equals(m.getName()) ? ("Version".equals(a[0]) ? "v4" : null) : null);
        InfoPageDataLoader.Snapshot first = InfoPageDataLoader.load(binder);
        try {
            assertEquals(true, first.getClass().getMethod("hasKey", String.class).invoke(first, "Version"));
            assertEquals(false, first.getClass().getMethod("hasKey", String.class).invoke(first, "ERROR_COUNT"));
            long time = (long) first.getClass().getMethod("getUpdatedAtWallMs").invoke(first);
            assertTrue(time > 0);
            InfoPageDataLoader.load(null);
            assertSame(first, InfoPageDataLoader.cached());
            assertEquals(time, InfoPageDataLoader.cached().getClass().getMethod("getUpdatedAtWallMs").invoke(first));
        } catch (NoSuchMethodException missing) { throw new AssertionError("Static diagnostic freshness/field availability missing", missing); }
    }
}
