package nep.timeline.cfreezer.hook.utils;

import org.junit.Test;

import static org.junit.Assert.*;

public class LegacyServiceUnbindTraceTest {
    private static final String UNBIND = "updateOomAdj_unbindService";

    private static class Service {}
    private static class Compatible {
        private boolean bumpServiceExecutingLocked(Service service, boolean fg, String phase, String reason) {
            return false;
        }
    }
    private static class WrongReturn {
        private void bumpServiceExecutingLocked(Service service, boolean fg, String phase, String reason) {}
    }

    @Test public void requiresTheExactLegacyDispatchSignature() throws NoSuchMethodException {
        assertNotNull(LegacyServiceUnbindTrace.unbindDispatchMethod(Compatible.class, Service.class));
        assertNull(LegacyServiceUnbindTrace.unbindDispatchMethod(WrongReturn.class, Service.class));
        assertThrows(NoSuchMethodException.class,
                () -> LegacyServiceUnbindTrace.unbindDispatchMethod(Compatible.class, Object.class));
    }

    @Test public void attributesOnlyTheHostInsideTheConfirmedUnbindPass() {
        Object host = new Object();
        assertNull(LegacyServiceUnbindTrace.dispatchScope(host, "destroy", UNBIND));
        assertNull(LegacyServiceUnbindTrace.dispatchScope(host, "unbind", "updateOomAdj_processEnd"));
        assertNull(LegacyServiceUnbindTrace.dispatchScope(null, "unbind", UNBIND));
        assertNull(LegacyServiceUnbindTrace.pendingScope(null, UNBIND));
        var dispatch = LegacyServiceUnbindTrace.dispatchScope(host, "unbind", UNBIND);
        assertNotNull(dispatch);
        assertFalse(dispatch.matches(host));
        assertNull(LegacyServiceUnbindTrace.pendingScope(dispatch, "updateOomAdj_processEnd"));
        var pending = LegacyServiceUnbindTrace.pendingScope(dispatch, UNBIND);
        assertTrue(pending.matches(host));
        assertFalse(pending.matches(new Object()));
    }
}
