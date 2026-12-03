package nep.timeline.cfreezer.hook.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class NativeThawShadowTest {
    private static class NativeFixture {
        @SuppressWarnings("unused")
        private boolean thaw(int uid, String reason) { return false; }

        @SuppressWarnings("unused")
        private static boolean staticThaw(int uid, String reason) { return false; }
    }

    @Test
    public void rejectsOverloadsAndDifferentReturnTypes() {
        Class<?> type = NativeFixture.class;
        assertNotNull(NativeThawShadow.exact(type, boolean.class, "thaw", int.class, String.class));
        assertNull(NativeThawShadow.exact(type, boolean.class, "thaw", int.class));
        assertNull(NativeThawShadow.exact(type, void.class, "thaw", int.class, String.class));
        assertNull(NativeThawShadow.exact(type, boolean.class, "staticThaw", int.class, String.class));
    }

    @Test
    public void relatesOnlyTheTicketFromTheExactHandoff() {
        var ticket = UnfreezeTicket.issue(10325, 4, UnfreezeTicket.Origin.AMS_HANDOFF);
        assertEquals("none_at_call", NativeThawShadow.ticketState(null, 10325, 4));
        assertEquals("matched", NativeThawShadow.ticketState(ticket, 10325, 4));
        assertEquals("uid_mismatch", NativeThawShadow.ticketState(ticket, 99910325, 4));
        assertEquals("generation_mismatch", NativeThawShadow.ticketState(ticket, 10325, 5));
        assertEquals("generation_unknown", NativeThawShadow.ticketState(ticket, 10325, -1));
    }

    @Test
    public void requiresAnActivityEntryBeforeLabelingATopRequestAsActivity() {
        var top = new StackTraceElement("com.android.server.am.ActivityManagerService$LocalService",
                "addPendingTopUid", "ActivityManagerService.java", 1);
        var recents = new StackTraceElement("com.android.server.wm.ActivityTaskSupervisor",
                "startActivityFromRecents", "ActivityTaskSupervisor.java", 1);
        var broadcast = new StackTraceElement("com.android.server.am.BroadcastQueueModernImpl",
                "dispatchReceivers", "BroadcastQueueModernImpl.java", 1);
        assertEquals("next_top", NativeThawShadow.trigger(new StackTraceElement[]{top}));
        assertEquals("recents_restore", NativeThawShadow.trigger(new StackTraceElement[]{top, recents}));
        assertEquals("broadcast_dispatch", NativeThawShadow.trigger(new StackTraceElement[]{broadcast}));
    }
}
