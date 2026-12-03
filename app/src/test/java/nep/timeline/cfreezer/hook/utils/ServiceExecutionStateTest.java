package nep.timeline.cfreezer.hook.utils;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class ServiceExecutionStateTest {
    static class Services {
        final Set<Object> mExecutingServices = new HashSet<>();
        boolean mHasForegroundServices = true;
    }
    static class Modern { final Services mServices = new Services(); }
    static class Legacy { final Set<Object> executingServices = new HashSet<>(); }

    @Test public void blocksOnlyWhileAtLeastOneCallbackIsOutstanding() {
        Modern p = new Modern();
        assertFalse(ServiceExecutionState.active(p));
        p.mServices.mExecutingServices.add("create");
        p.mServices.mExecutingServices.add("bind");
        p.mServices.mExecutingServices.remove("create");
        assertTrue(ServiceExecutionState.active(p));
        p.mServices.mExecutingServices.clear();
        assertFalse(ServiceExecutionState.active(p));
    }

    @Test public void supportsLegacyShapeAndUnknownFields() {
        Legacy p = new Legacy();
        p.executingServices.add("start");
        assertTrue(ServiceExecutionState.active(p));
        assertFalse(ServiceExecutionState.active(new Object()));
    }
}
