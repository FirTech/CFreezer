package nep.timeline.cfreezer.hook.netlink;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * Wire-format tests for the ReKernel-X transport.
 *
 * <p>Two things here were discovered the hard way and must not regress: the family is called
 * {@code rekernel_x2} on this module (upstream clients hardcode {@code rekernel}), and the uid
 * attribute for ADD_MONITOR_NET is 40, not 2 — with 2 the kernel answers EINVAL and silently
 * registers nothing, so network events never arrive.
 *
 * <p>Every event is wrapped once in attribute 1. Inside it, binder events use attribute 10 (fields
 * 11 binder type, 12 oneway, 16 target uid, 17 transaction code) and network events use attribute
 * 30 (31 proto, 32 uid, 33 length). Missing that outer wrapper makes every event look unknown,
 * which is exactly how the network wake-up silently did nothing while the subscription reported
 * "已连接".
 */
public class GenlRekernelTest {
    @Test
    public void familyNamesCoverBothTheUpstreamAndTheXBuild() {
        assertEquals("rekernel_x2", GenlRekernel.FAMILY_NAMES[0]);
        assertEquals("rekernel", GenlRekernel.FAMILY_NAMES[1]);
    }

    @Test
    public void getFamilyRequestIsAWellFormedGenlControlMessage() {
        byte[] request = GenlRekernel.buildGetFamily("rekernel_x2");
        ByteBuffer buffer = ByteBuffer.wrap(request);
        buffer.order(ByteOrder.nativeOrder());

        assertEquals(request.length, buffer.getInt(0));
        assertEquals(16, buffer.getShort(4) & 0xFFFF);      // GENL_ID_CTRL
        assertEquals(1, buffer.getShort(6) & 0xFFFF);       // NLM_F_REQUEST
        assertEquals(3, buffer.get(16) & 0xFF);             // CTRL_CMD_GETFAMILY
        assertEquals(1, buffer.get(17) & 0xFF);             // version
        int attrLength = buffer.getShort(20) & 0xFFFF;
        assertEquals(2, buffer.getShort(22) & 0xFFFF);      // CTRL_ATTR_FAMILY_NAME
        byte[] name = new byte[attrLength - 4];
        buffer.position(24);
        buffer.get(name);
        assertEquals("rekernel_x2", new String(name, StandardCharsets.UTF_8).replace("\u0000", ""));
    }

    @Test
    public void familyReplyYieldsTheIdAndTheEventsGroup() {
        byte[] reply = familyReply("rekernel_x2", 68, "events", 11);

        GenlRekernel.Family family = GenlRekernel.parseFamilyReply(reply, reply.length, "rekernel_x2");

        assertNotNull(family);
        assertEquals(68, family.id);
        assertEquals(11, family.groupId);
        assertEquals("rekernel_x2", family.name);
    }

    @Test
    public void anErrorReplyResolvesToNothing() {
        ByteBuffer error = ByteBuffer.allocate(20).order(ByteOrder.nativeOrder());
        error.putInt(20);
        error.putShort((short) 2);   // NLMSG_ERROR
        error.putShort((short) 0);
        error.putInt(1);
        error.putInt(0);
        error.putInt(-2);            // ENOENT

        assertNull(GenlRekernel.parseFamilyReply(error.array(), 20, "rekernel_x2"));
    }

    @Test
    public void monitorNetMessageCarriesTheUidForTheResolvedFamily() {
        byte[] message = GenlRekernel.buildMonitorNet(68, 10325, true);
        ByteBuffer buffer = ByteBuffer.wrap(message).order(ByteOrder.nativeOrder());

        assertEquals(message.length, buffer.getInt(0));
        assertEquals(68, buffer.getShort(4) & 0xFFFF);        // resolved family id, not GENL_ID_CTRL
        assertEquals(1, buffer.getShort(6) & 0xFFFF);         // NLM_F_REQUEST
        assertEquals(2, buffer.get(16) & 0xFF);               // REKERNEL_C_ADD_MONITOR_NET
        assertEquals(1, buffer.get(17) & 0xFF);               // version
        assertEquals(8, buffer.getShort(20) & 0xFFFF);        // attr length: header + u32
        assertEquals(40, buffer.getShort(22) & 0xFFFF);       // REKERNEL_A_UID for this build
        assertEquals(10325, buffer.getInt(24));
    }

    @Test
    public void removingAMonitorUsesTheDelCommand() {
        byte[] message = GenlRekernel.buildMonitorNet(68, 1000, false);

        assertEquals(3, message[16] & 0xFF);                  // REKERNEL_C_DEL_MONITOR_NET
    }

    @Test
    public void monitoringIsRefusedWhileDisconnected() {
        assertFalse(GenlRekernel.setMonitorNet(10325, true));
        assertFalse(GenlRekernel.isConnected());
    }

    @Test
    public void aBinderEventIsDecodedFromItsDoubleNestedContainer() {
        byte[] event = binderEvent(68,
                u32(11, 1), u32(12, 0), u32(16, 10325), u32(17, 4), string(18, "IPhoneState"));
        Recorder recorder = new Recorder();

        GenlRekernel.dispatch(event, event.length, recorder);

        assertEquals(1, recorder.binders.size());
        String binder = recorder.binders.get(0);
        assertTrue(binder, binder.startsWith("type=1 oneway=false"));
        assertTrue(binder, binder.contains("target=10325"));
    }

    @Test
    public void anAsyncBinderBurstCarriesItsOwnType() {
        byte[] event = binderEvent(68, u32(11, 3), u32(12, 1), u32(16, 10325));
        Recorder recorder = new Recorder();

        GenlRekernel.dispatch(event, event.length, recorder);

        assertEquals(List.of("type=3 oneway=true target=10325 code=-1"), recorder.binders);
    }

    @Test
    public void aNetworkEventIsDecodedFromContainerThirty() {
        byte[] event = networkEvent(68, u32(31, 4), u32(32, 10325), u32(33, 297));
        Recorder recorder = new Recorder();

        GenlRekernel.dispatch(event, event.length, recorder);

        assertTrue(recorder.binders.isEmpty());
        assertEquals(List.of(10325), recorder.networks);
    }

    /**
     * Byte-for-byte the datagram this device's kernel sent for a real TCP burst on uid 10325.
     *
     * <p>It is wrapped in attribute 1 first, then attribute 30 — the wrapper is easy to miss when
     * reading the kernel's code, and missing it is silent: the event parses as an unknown container
     * and nothing wakes up.
     */
    @Test
    public void theRealDeviceNetworkDatagramDecodes() {
        byte[] event = hex("34 00 00 00 43 00 00 00 00 00 00 00 00 00 00 00 "
                + "01 01 00 00 "
                + "20 00 01 80 "
                + "1c 00 1e 80 "
                + "08 00 1f 00 04 00 00 00 "
                + "08 00 20 00 55 28 00 00 "
                + "08 00 21 00 64 05 00 00");
        Recorder recorder = new Recorder();

        GenlRekernel.dispatch(event, event.length, recorder);

        assertEquals(List.of(10325), recorder.networks);
    }

    @Test
    public void anEventWithoutAKnownContainerIsIgnored() {
        byte[] event = flatEvent(68, u32(11, 1));
        Recorder recorder = new Recorder();

        GenlRekernel.dispatch(event, event.length, recorder);

        assertTrue(recorder.binders.isEmpty());
        assertTrue(recorder.networks.isEmpty());
    }

    @Test
    public void aBinderContainerWithoutTheInnerFieldsIsIgnored() {
        byte[] event = genlMessage(68, attr(0x8001, u32(11, 1)));
        Recorder recorder = new Recorder();

        GenlRekernel.dispatch(event, event.length, recorder);

        assertTrue(recorder.binders.isEmpty());
    }

    @Test
    public void anErrorReplyExposesItsErrno() {
        ByteBuffer error = ByteBuffer.allocate(20).order(ByteOrder.nativeOrder());
        error.putInt(20);
        error.putShort((short) 2);   // NLMSG_ERROR
        error.putShort((short) 0);
        error.putInt(7);
        error.putInt(0);
        error.putInt(-22);           // EINVAL, what a wrong uid attribute produced here

        assertEquals(-22, GenlRekernel.errorCode(error.array(), 20));
        assertEquals(0, GenlRekernel.errorCode(flatEvent(68, u32(11, 1)), 24));
    }

    @Test
    public void alignmentFollowsTheNetlinkRules() {
        assertEquals(4, GenlRekernel.align4(1));
        assertEquals(4, GenlRekernel.align4(4));
        assertEquals(8, GenlRekernel.align4(5));
        assertEquals(8, GenlRekernel.align4(8));
        assertEquals(12, GenlRekernel.align4(9));
    }

    // ---- fixtures ----

    private static final class Recorder implements GenlRekernel.Events {
        final List<String> binders = new ArrayList<>();
        final List<Integer> networks = new ArrayList<>();

        @Override
        public void binder(int binderType, boolean oneway, int targetUid, int code) {
            binders.add("type=" + binderType + " oneway=" + oneway + " target=" + targetUid
                    + " code=" + code);
        }

        @Override
        public void network(int targetUid) {
            networks.add(targetUid);
        }
    }

    private static byte[] u32(int type, int value) {
        return attr(type, ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putInt(value).array());
    }

    private static byte[] hex(String spaced) {
        String[] parts = spaced.trim().split("\\s+");
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return out;
    }

    private static byte[] string(int type, String value) {
        return attr(type, (value + "\u0000").getBytes(StandardCharsets.UTF_8));
    }

    /** Binder events: attribute 1 (nested) wrapping attribute 10 (nested) wrapping the fields. */
    private static byte[] binderEvent(int familyId, byte[]... fields) {
        return genlMessage(familyId, attr(0x8001, attr(0x800a, concat(fields))));
    }

    /** Network events: attribute 1 (nested) wrapping attribute 30, which holds 31/32/33. */
    private static byte[] networkEvent(int familyId, byte[]... fields) {
        return genlMessage(familyId, attr(0x8001, attr(0x801e, concat(fields))));
    }

    private static byte[] flatEvent(int familyId, byte[]... attrs) {
        return genlMessage(familyId, concat(attrs));
    }

    private static byte[] genlMessage(int familyId, byte[] attrs) {
        int total = 16 + 4 + attrs.length;
        ByteBuffer buffer = ByteBuffer.allocate(total).order(ByteOrder.nativeOrder());
        buffer.putInt(total);
        buffer.putShort((short) familyId);
        buffer.putShort((short) 0);
        buffer.putInt(1);
        buffer.putInt(0);
        buffer.put((byte) 1);          // REKERNEL_C_EVENT
        buffer.put((byte) 1);
        buffer.putShort((short) 0);
        buffer.put(attrs);
        return buffer.array();
    }

    private static byte[] familyReply(String name, int familyId, String groupName, int groupId) {
        byte[] familyName = (name + "\u0000").getBytes(StandardCharsets.UTF_8);
        byte[] groupNameAttr = attr(1, (groupName + "\u0000").getBytes(StandardCharsets.UTF_8));
        byte[] groupIdAttr = attr(2, ByteBuffer.allocate(4).order(ByteOrder.nativeOrder())
                .putInt(groupId).array());
        byte[] group = attr(1, concat(groupNameAttr, groupIdAttr));
        byte[] familyIdAttr = attr(1, ByteBuffer.allocate(2).order(ByteOrder.nativeOrder())
                .putShort((short) familyId).array());
        byte[] attrs = concat(concat(familyIdAttr, attr(2, familyName)), attr(7, group));

        int total = 16 + 4 + attrs.length;
        ByteBuffer buffer = ByteBuffer.allocate(total).order(ByteOrder.nativeOrder());
        buffer.putInt(total);
        buffer.putShort((short) 16);   // GENL_ID_CTRL
        buffer.putShort((short) 0);
        buffer.putInt(1);
        buffer.putInt(0);
        buffer.put((byte) 3);
        buffer.put((byte) 1);
        buffer.putShort((short) 0);
        buffer.put(attrs);
        return buffer.array();
    }

    private static byte[] attr(int type, byte[] payload) {
        int length = 4 + payload.length;
        int aligned = GenlRekernel.align4(length);
        ByteBuffer buffer = ByteBuffer.allocate(aligned).order(ByteOrder.nativeOrder());
        buffer.putShort((short) length);
        buffer.putShort((short) type);
        buffer.put(payload);
        return buffer.array();
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] part : parts) {
            total += part.length;
        }
        byte[] result = new byte[total];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, result, offset, part.length);
            offset += part.length;
        }
        return result;
    }
}
