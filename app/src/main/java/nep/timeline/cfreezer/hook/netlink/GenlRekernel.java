package nep.timeline.cfreezer.hook.netlink;

import android.os.Build;
import android.system.Os;
import android.system.OsConstants;

import androidx.annotation.RequiresApi;

import java.io.Closeable;
import java.nio.ByteBuffer;
import java.net.SocketAddress;
import java.util.HashMap;
import java.util.Map;
import java.nio.charset.StandardCharsets;

import nep.timeline.cfreezer.hook.log.Log;

/**
 * The generic-netlink transport used by ReKernel-X, alongside the legacy text transport.
 *
 * <p>ReKernel (the original module) published {@code /proc/rekernel/<unit>} and spoke UTF-8
 * {@code type=Binder;…} on a custom netlink protocol. ReKernel-X keeps the same <em>payload</em> but
 * moves the transport to a generic-netlink family and a multicast group, and publishes no proc node
 * at all — which is why the old probe reported "未检测到 ReKernel" with the module loaded.
 *
 * <p>Family names differ between builds: upstream releases register {@code rekernel}, the ReKernel-X
 * build on this device registers {@code rekernel_x2}. Both are tried; the first that answers wins.
 */
public final class GenlRekernel {
    private static final int NETLINK_GENERIC = 16;
    private static final int GENL_ID_CTRL = 16;
    private static final int CTRL_CMD_GETFAMILY = 3;
    private static final int CTRL_ATTR_FAMILY_ID = 1;
    private static final int CTRL_ATTR_FAMILY_NAME = 2;
    private static final int CTRL_ATTR_MCAST_GROUPS = 7;
    private static final int CTRL_ATTR_MCAST_GRP_NAME = 1;
    private static final int CTRL_ATTR_MCAST_GRP_ID = 2;
    private static final short NLM_F_REQUEST = 0x01;
    private static final int NLMSG_HDRLEN = 16;
    private static final int GENL_HDRLEN = 4;
    private static final int NLA_HDRLEN = 4;
    private static final int NLA_TYPE_MASK = 0x3fff;
    private static final int NLMSG_ERROR = 2;
    private static final int NLMSG_DONE = 3;

    /** Payload attribute the kernel puts the {@code type=…;} text into. */
    private static final int REKERNEL_A_MSG = 1;

    private static final int SOL_NETLINK = 270;
    private static final int NETLINK_ADD_MEMBERSHIP = 1;

    /** Family names, newest first. */
    static final String[] FAMILY_NAMES = {"rekernel_x2", "rekernel"};

    /** Commands the kernel accepts (same ids the legacy text protocol's cmds used). */
    private static final byte REKERNEL_C_ADD_MONITOR_NET = 2;
    private static final byte REKERNEL_C_DEL_MONITOR_NET = 3;
    /**
     * Numeric id of the uid attribute for this module build.
     *
     * <p>Upstream clients use 2, which this kernel rejects with EINVAL: disassembling
     * {@code rkx_genl_monitor_net} shows it reads {@code info->attrs[40]} and takes a u32 from the
     * attribute payload. Sending attr 2 never registered anything, so network events were silent
     * while the subscription itself worked.
     */
    private static final int REKERNEL_A_UID = 40;
    private static final byte REKERNEL_VERSION = 1;

    private static volatile NetlinkClient socket;
    private static volatile Family liveFamily;

    private GenlRekernel() {
    }

    /** A decoded kernel event, handed to the caller instead of a text payload. */
    public interface Events {
        void binder(int binderType, boolean oneway, int targetUid, int binderCode);

        void network(int targetUid);
    }

    /**
     * Every event is wrapped once in attribute 1 (NLA_F_NESTED). Inside that wrapper the child id
     * says which event it is: 10 wraps a binder transaction, 30 wraps a network packet.
     *
     * <p>Attribute ids are the module's own, read from the kernel's emission on the device:
     * 11 binder type (1 transaction, 2 reply, 3 free-buffer burst), 12 oneway, 16 target uid.
     */
    private static final int REKERNEL_A_EVENT = 1;
    private static final int REKERNEL_A_BINDER_FIELDS = 10;
    private static final int REKERNEL_A_BINDER_CODE = 11;
    private static final int REKERNEL_A_ONEWAY = 12;
    private static final int REKERNEL_A_TARGET_UID = 16;
    private static final int REKERNEL_A_TRANSACTION_CODE = 17;
    /** Network events: child 30 of the wrapper, holding 31 proto, 32 uid, 33 length. */
    private static final int REKERNEL_A_NET_CONTAINER = 30;
    private static final int REKERNEL_A_NET_PROTO = 31;
    private static final int REKERNEL_A_NET_UID = 32;

    /** A resolved generic-netlink family: the id to address it and the "events" group to join. */
    public static final class Family {
        public final String name;
        public final int id;
        public final int groupId;

        Family(String name, int id, int groupId) {
            this.name = name;
            this.id = id;
            this.groupId = groupId;
        }
    }

    /**
     * Resolves one of {@link #FAMILY_NAMES} without keeping a socket.
     *
     * <p>This is the honest probe: a loaded module that failed to register its family answers
     * nothing here, and that is exactly the state the device was in when the dashboard reported
     * "未检测到 ReKernel" with {@code rekernel_x} visibly loaded.
     */
    public static Family resolve(ClassLoader classLoader) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
            return null;
        for (String name : FAMILY_NAMES) {
            Family family = resolve(classLoader, name);
            if (family != null) {
                return family;
            }
        }
        return null;
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    static Family resolve(ClassLoader classLoader, String name) {
        try (NetlinkClient client = new NetlinkClient(classLoader, NETLINK_GENERIC)) {
            if (!client.getMDescriptor().valid()) {
                return null;
            }
            client.bind((SocketAddress) new NetlinkSocketAddress(0, 0).toInstance(classLoader));
            byte[] request = buildGetFamily(name);
            Os.write(client.getMDescriptor(), request, 0, request.length);
            ByteBuffer reply = client.recvMessage(2_000L);
            return parseFamilyReply(reply.array(), reply.limit(), name);
        } catch (Throwable throwable) {
            return null;
        }
    }

    /**
     * Subscribes to the family's {@code events} group and forwards every payload to {@code sink}.
     *
     * <p>The text inside the attribute is byte-for-byte the same payload the legacy transport
     * carried, so the caller reuses its existing parser instead of learning a second vocabulary.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    public static boolean start(ClassLoader classLoader, Events sink) {
        Family family = resolve(classLoader);
        if (family == null) {
            return false;
        }
        try {
            NetlinkClient client = new NetlinkClient(classLoader, NETLINK_GENERIC);
            if (!client.getMDescriptor().valid()) {
                return false;
            }
            client.bind((SocketAddress) new NetlinkSocketAddress(0, 0).toInstance(classLoader));
            if (family.groupId > 0) {
                try {
                    IoUtils.setsockoptInt(classLoader, client.getMDescriptor(), SOL_NETLINK,
                            NETLINK_ADD_MEMBERSHIP, family.groupId);
                    Log.i("ReKernel-X 已加入组 " + family.groupId);
                } catch (Throwable throwable) {
                    Log.e("ReKernel-X 加入组失败 group=" + family.groupId + " "
                            + throwable.getClass().getSimpleName());
                    return false;
                }
            }
            Log.i("已连接至 ReKernel-X (family=" + family.name + " id=" + family.id
                    + " group=" + family.groupId + ")");
            socket = client;
            liveFamily = family;
            // Dedicated thread, not Handlers.rekernel: the loop never returns to its looper, and the
            // dispatcher posts every event back onto that same handler. Running the loop there
            // starved the queue, so events arrived but were never processed (and the retry timer
            // could not fire either).
            Thread reader = new Thread(() -> receiveLoop(client, family, sink), "ReKernel-X");
            reader.setDaemon(true);
            reader.start();
            return true;
        } catch (Throwable throwable) {
            Log.e("ReKernel-X 订阅失败", throwable instanceof Exception ? (Exception) throwable : null);
            return false;
        }
    }

    public static boolean isConnected() {
        return socket != null && liveFamily != null;
    }

    /**
     * Registers (or unregisters) a uid for network-packet events.
     *
     * <p>The kernel only reports packets for uids on its monitor list — without this call the
     * subscription is silent for network events no matter how well it is connected. The binder
     * events need no registration.
     */
    public static boolean setMonitorNet(int uid, boolean add) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
            return false;
        NetlinkClient client = socket;
        Family family = liveFamily;
        if (client == null || family == null || uid <= 0) {
            return false;
        }
        try {
            byte[] message = buildMonitorNet(family.id, uid, add);
            return client.sendMessage(message, 0, message.length, 1_000L);
        } catch (Throwable throwable) {
            return false;
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static void receiveLoop(NetlinkClient client, Family family, Events sink) {
        while (true) {
            try {
                ByteBuffer buffer = client.recvMessage();
                receivedDatagrams++;
                if (receivedDatagrams <= 3) {
                    ByteBuffer probe = ByteBuffer.wrap(buffer.array()).order(java.nio.ByteOrder.nativeOrder());
                    int type = probe.getShort(4) & 0xFFFF;
                    Log.i("ReKernel-X 收到 datagram len=" + buffer.limit() + " type=" + type
                            + " cmd=" + (buffer.limit() > 16 ? (probe.get(16) & 0xFF) : -1));
                }
                int error = errorCode(buffer.array(), buffer.limit());
                if (error != 0) {
                    // A rejected command used to be invisible: the write succeeded, the kernel
                    // answered EINVAL, and nobody read the reply.
                    logCommandError(error);
                    continue;
                }
                dispatch(buffer.array(), buffer.limit(), sink);
                logStatistics();
            } catch (Throwable ignored) {
                // A single malformed datagram must not end the subscription.
            }
        }
    }

    // ---- wire format (pure, covered by unit tests) ----

    static int align4(int length) {
        return (length + 3) & ~3;
    }

    static byte[] buildGetFamily(String name) {
        byte[] text = (name + "\u0000").getBytes(StandardCharsets.UTF_8);
        int attrLength = align4(NLA_HDRLEN + text.length);
        int total = NLMSG_HDRLEN + GENL_HDRLEN + attrLength;
        ByteBuffer buffer = ByteBuffer.allocate(total);
        buffer.order(java.nio.ByteOrder.nativeOrder());
        buffer.putInt(total);
        buffer.putShort((short) GENL_ID_CTRL);
        buffer.putShort(NLM_F_REQUEST);
        buffer.putInt(1);
        buffer.putInt(0);
        buffer.put((byte) CTRL_CMD_GETFAMILY);
        buffer.put((byte) 1);
        buffer.putShort((short) 0);
        buffer.putShort((short) (NLA_HDRLEN + text.length));
        buffer.putShort((short) CTRL_ATTR_FAMILY_NAME);
        buffer.put(text);
        while (buffer.position() < total) {
            buffer.put((byte) 0);
        }
        return buffer.array();
    }

    /** A genl message carrying one u32 uid for ADD/DEL_MONITOR_NET. */
    static byte[] buildMonitorNet(int familyId, int uid, boolean add) {
        int total = NLMSG_HDRLEN + GENL_HDRLEN + align4(NLA_HDRLEN + 4);
        ByteBuffer buffer = ByteBuffer.allocate(total);
        buffer.order(java.nio.ByteOrder.nativeOrder());
        buffer.putInt(total);
        buffer.putShort((short) familyId);
        buffer.putShort(NLM_F_REQUEST);
        buffer.putInt(1);
        buffer.putInt(0);
        buffer.put(add ? REKERNEL_C_ADD_MONITOR_NET : REKERNEL_C_DEL_MONITOR_NET);
        buffer.put(REKERNEL_VERSION);
        buffer.putShort((short) 0);
        buffer.putShort((short) (NLA_HDRLEN + 4));
        buffer.putShort((short) REKERNEL_A_UID);
        buffer.putInt(uid);
        while (buffer.position() < total) {
            buffer.put((byte) 0);
        }
        return buffer.array();
    }

    /** Reads family id and the id of the multicast group called "events". */
    static Family parseFamilyReply(byte[] data, int length, String name) {
        if (data == null || length < NLMSG_HDRLEN + GENL_HDRLEN + NLA_HDRLEN) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        buffer.order(java.nio.ByteOrder.nativeOrder());
        int messageLength = buffer.getInt(0);
        int messageType = buffer.getShort(4) & 0xFFFF;
        if (messageType == NLMSG_ERROR || messageType == NLMSG_DONE || messageType != GENL_ID_CTRL) {
            return null;
        }
        int end = Math.min(messageLength, length);
        int position = NLMSG_HDRLEN + GENL_HDRLEN;
        int familyId = -1;
        int groupId = -1;
        while (position + NLA_HDRLEN <= end) {
            int attrLength = buffer.getShort(position) & 0xFFFF;
            int attrType = buffer.getShort(position + 2) & NLA_TYPE_MASK;
            if (attrLength < NLA_HDRLEN) {
                break;
            }
            int dataPos = position + NLA_HDRLEN;
            int dataLen = attrLength - NLA_HDRLEN;
            if (attrType == CTRL_ATTR_FAMILY_ID && dataLen >= 2) {
                familyId = buffer.getShort(dataPos) & 0xFFFF;
            } else if (attrType == CTRL_ATTR_MCAST_GROUPS) {
                groupId = parseEventsGroup(buffer, dataPos, dataPos + dataLen);
            }
            position += align4(attrLength);
        }
        return familyId < 0 ? null : new Family(name, familyId, groupId);
    }

    private static int parseEventsGroup(ByteBuffer buffer, int start, int end) {
        int position = start;
        while (position + NLA_HDRLEN <= end) {
            int attrLength = buffer.getShort(position) & 0xFFFF;
            if (attrLength < NLA_HDRLEN) {
                break;
            }
            int groupStart = position + NLA_HDRLEN;
            int groupEnd = Math.min(position + attrLength, end);
            String groupName = null;
            int groupId = -1;
            int cursor = groupStart;
            while (cursor + NLA_HDRLEN <= groupEnd) {
                int nestedLength = buffer.getShort(cursor) & 0xFFFF;
                int nestedType = buffer.getShort(cursor + 2) & NLA_TYPE_MASK;
                if (nestedLength < NLA_HDRLEN) {
                    break;
                }
                int valuePos = cursor + NLA_HDRLEN;
                int valueLen = nestedLength - NLA_HDRLEN;
                if (nestedType == CTRL_ATTR_MCAST_GRP_NAME) {
                    int trimmed = valueLen;
                    while (trimmed > 0 && buffer.get(valuePos + trimmed - 1) == 0) {
                        trimmed--;
                    }
                    groupName = new String(buffer.array(), buffer.arrayOffset() + valuePos,
                            trimmed, StandardCharsets.UTF_8);
                } else if (nestedType == CTRL_ATTR_MCAST_GRP_ID && valueLen >= 4) {
                    groupId = buffer.getInt(valuePos);
                }
                cursor += align4(nestedLength);
            }
            if ("events".equals(groupName)) {
                return groupId;
            }
            position += align4(attrLength);
        }
        return -1;
    }

    private static volatile int loggedError = Integer.MIN_VALUE;
    private static volatile int receivedDatagrams;
    private static volatile int binderEvents;
    private static volatile int networkEvents;
    private static volatile int unknownEvents;
    private static volatile long lastStatisticsAt = System.currentTimeMillis();
    private static final long STATISTICS_INTERVAL_MS = 60_000L;

    private static void logCommandError(int error) {
        if (loggedError == error) {
            return;
        }
        loggedError = error;
        Log.e("ReKernel-X 命令被内核拒绝: errno=" + error);
    }

    /**
     * Prints one line a minute with what actually came off the socket.
     *
     * <p>Without it "connected but nothing happens" is indistinguishable from "connected and every
     * event was decoded to nothing", which is exactly the state this transport was in for a day:
     * the subscription reported success while the container id was wrong.
     */
    private static void logStatistics() {
        long now = System.currentTimeMillis();
        if (now - lastStatisticsAt < STATISTICS_INTERVAL_MS) {
            return;
        }
        lastStatisticsAt = now;
        Log.d("ReKernel-X 统计 -> 收包=" + receivedDatagrams + " binder=" + binderEvents
                + " 网络包=" + networkEvents + " 未识别=" + unknownEvents);
    }

    /**
     * Decodes one event and forwards it.
     *
     * <p>Every message is wrapped once in attribute 1 (with NLA_F_NESTED). Inside that wrapper the
     * attribute id says which event it is: 10 wraps a binder transaction (children 11..18), 30 wraps
     * a network packet (children 31 proto, 32 uid, 33 length). This build does <em>not</em> use the
     * legacy {@code type=Binder;…} text, so the old parser would have dropped every event.
     */
    static void dispatch(byte[] data, int length, Events sink) {
        if (sink == null || data == null || length < NLMSG_HDRLEN + GENL_HDRLEN + NLA_HDRLEN) {
            return;
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        buffer.order(java.nio.ByteOrder.nativeOrder());
        int end = Math.min(buffer.getInt(0), length);
        int position = NLMSG_HDRLEN + GENL_HDRLEN;
        while (position + NLA_HDRLEN <= end) {
            int attrLength = buffer.getShort(position) & 0xFFFF;
            int attrType = buffer.getShort(position + 2) & NLA_TYPE_MASK;
            if (attrLength < NLA_HDRLEN) {
                return;
            }
            int dataPos = position + NLA_HDRLEN;
            int dataEnd = Math.min(position + attrLength, end);
            if (attrType == REKERNEL_A_EVENT) {
                Map<Integer, byte[]> wrapper = children(data, dataPos, dataEnd);
                byte[] binderFields = wrapper.get(REKERNEL_A_BINDER_FIELDS);
                if (binderFields != null) {
                    Map<Integer, byte[]> event = attributes(binderFields);
                    int targetUid = u32(event.get(REKERNEL_A_TARGET_UID));
                    if (targetUid > 0) {
                        binderEvents++;
                        sink.binder(u32(event.get(REKERNEL_A_BINDER_CODE)),
                                u32(event.get(REKERNEL_A_ONEWAY)) == 1, targetUid,
                                u32(event.get(REKERNEL_A_TRANSACTION_CODE)));
                    } else {
                        unknownEvents++;
                    }
                    return;
                }
                byte[] netFields = wrapper.get(REKERNEL_A_NET_CONTAINER);
                if (netFields != null) {
                    Map<Integer, byte[]> event = attributes(netFields);
                    int uid = u32(event.get(REKERNEL_A_NET_UID));
                    if (uid > 0) {
                        networkEvents++;
                        sink.network(uid);
                    } else {
                        unknownEvents++;
                    }
                    return;
                }
                unknownEvents++;
                return;
            }
            position += align4(attrLength);
        }
        unknownEvents++;
    }

    /** Splits {@code [start, end)} into attributes keyed by id. */
    static Map<Integer, byte[]> children(byte[] data, int start, int end) {
        Map<Integer, byte[]> result = new HashMap<>();
        ByteBuffer buffer = ByteBuffer.wrap(data);
        buffer.order(java.nio.ByteOrder.nativeOrder());
        int position = start;
        while (position + NLA_HDRLEN <= end) {
            int attrLength = buffer.getShort(position) & 0xFFFF;
            if (attrLength < NLA_HDRLEN) {
                break;
            }
            int attrType = buffer.getShort(position + 2) & NLA_TYPE_MASK;
            int valuePos = position + NLA_HDRLEN;
            int valueLen = Math.min(attrLength - NLA_HDRLEN, end - valuePos);
            byte[] value = new byte[valueLen];
            System.arraycopy(data, valuePos, value, 0, valueLen);
            result.put(attrType, value);
            position += align4(attrLength);
        }
        return result;
    }

    /** Splits an already-extracted attribute payload (no netlink header) into attributes. */
    static Map<Integer, byte[]> attributes(byte[] payload) {
        return children(payload, 0, payload.length);
    }

    static int u32(byte[] value) {
        if (value == null || value.length < 4) {
            return -1;
        }
        return ByteBuffer.wrap(value).order(java.nio.ByteOrder.nativeOrder()).getInt();
    }

    /** The errno carried by an NLMSG_ERROR reply, or 0 when the message is not an error. */
    static int errorCode(byte[] data, int length) {
        if (data == null || length < NLMSG_HDRLEN + 4) {
            return 0;
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        buffer.order(java.nio.ByteOrder.nativeOrder());
        if ((buffer.getShort(4) & 0xFFFF) != NLMSG_ERROR) {
            return 0;
        }
        return buffer.getInt(NLMSG_HDRLEN);
    }

}
