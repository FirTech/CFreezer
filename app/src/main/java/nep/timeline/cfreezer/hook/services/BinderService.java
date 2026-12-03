package nep.timeline.cfreezer.hook.services;

import android.os.Build;
import android.system.ErrnoException;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.netlink.GenlRekernel;
import nep.timeline.cfreezer.hook.netlink.NetlinkClient;
import nep.timeline.cfreezer.hook.netlink.NetlinkSocketAddress;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.StringUtils;

public class BinderService {
    private final static ExecutorService executorService = Executors.newSingleThreadExecutor();
    public static boolean received = false;
    private static boolean isRunning = false;
    private static final int NETLINK_UNIT_DEFAULT = 22;
    private static final int NETLINK_UNIT_MAX = 26;

    private static Map<String, String> parseParams(String message) {
        Map<String, String> map = new HashMap<>();
        for (String keyValue : message.split(",")) {
            String[] split = keyValue.split("=");
            if (split.length == 2)
                map.put(split[0].trim(), split[1].trim());
        }

        return map;
    }

    public static void start(ClassLoader classLoader) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Log.i("ReKernel 事件后端不可用 -> 需要 API 29，SDK=" + Build.VERSION.SDK_INT);
            return;
        }
        if (isRunning)
            return;

        executorService.execute(() -> {
            try {
                // ReKernel-X publishes no /proc node: it registers a generic-netlink family instead.
                // The legacy text transport below would read a unit that does not exist.
                if (!new File("/proc/rekernel").exists()) {
                    startGenlTransportWithRetry(classLoader, 0);
                    return;
                }
                int netlinkUnit;
                int configNetlinkUnit = GlobalVars.globalSettings.netlinkUnit;
                if (configNetlinkUnit >= NETLINK_UNIT_DEFAULT && configNetlinkUnit <= NETLINK_UNIT_MAX) {
                    netlinkUnit = configNetlinkUnit;
                } else {
                    File dir = new File("/proc/rekernel");
                    if (dir.exists()) {
                        File[] files = dir.listFiles();
                        if (files == null) {
                            Log.e("找不到ReKernel单元");
                            return;
                        }
                        File unitFile = files[0];
                        netlinkUnit = StringUtils.StringToInteger(unitFile.getName());
                    } else netlinkUnit = NETLINK_UNIT_DEFAULT;
                }

                try (NetlinkClient netlinkClient = new NetlinkClient(classLoader, netlinkUnit)) {
                    if (!netlinkClient.getMDescriptor().valid()) {
                        Log.e("无法连接至ReKernel服务器");
                        return;
                    }

                    netlinkClient.bind((SocketAddress) new NetlinkSocketAddress(100).toInstance(classLoader));

                    isRunning = true;

                    Log.i("已连接至ReKernel, " + netlinkUnit + "#100");

                    while (true) {
                        try {
                            ByteBuffer byteBuffer = netlinkClient.recvMessage();
                            handleEventText(new String(byteBuffer.array(), byteBuffer.position(),
                                    byteBuffer.limit(), StandardCharsets.UTF_8));
                        } catch (ErrnoException | InterruptedIOException |
                                 NumberFormatException ignored) {

                        } catch (Exception e) {
                            Log.e("ReKernel", e);
                        }
                    }
                }
            } catch (ErrnoException | IOException e) {
                Log.e("无法连接至ReKernel服务器");
            } catch (Throwable throwable) {
                Log.e("ReKernel", throwable);
            }
        });
    }

    private static final int GENL_RETRY_ATTEMPTS = 20;
    private static final long GENL_RETRY_DELAY_MS = 30_000L;

    /**
     * Subscribes through ReKernel-X's generic-netlink family, retrying for ten minutes.
     *
     * <p>The family only exists once the module's init succeeded. On this device a boot-time insmod
     * has been observed to leave the module loaded without registering it, and a later manual reload
     * fixes it — a single attempt at boot would then keep the backend off for the whole session.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static void startGenlTransportWithRetry(ClassLoader classLoader, int attempt) {
        if (isRunning) {
            return;
        }
        if (GenlRekernel.start(classLoader, GENL_EVENTS)) {
            isRunning = true;
            return;
        }
        if (attempt >= GENL_RETRY_ATTEMPTS) {
            Log.i("未检测到 ReKernel genl family，保留 Hans 后端");
            return;
        }
        if (attempt == 0) {
            Log.i("ReKernel-X 尚未注册 genl family，稍后重试");
        }
        Handlers.rekernel.postDelayed(
                () -> startGenlTransportWithRetry(classLoader, attempt + 1), GENL_RETRY_DELAY_MS);
    }

    /**
     * Dispatches one {@code type=…;} payload.
     *
     * <p>Both transports deliver the same text — the legacy socket sends it raw, ReKernel-X carries
     * it inside a generic-netlink attribute — so the parsing lives here once.
     */
    static void handleEventText(String data) {
        if (data == null || data.isEmpty()) {
            return;
        }
        int start = data.indexOf("type");
        int end = data.lastIndexOf(";");
        if (start < 0 || end <= start) {
            return;
        }
        Map<String, String> params;
        try {
            params = parseParams(data.substring(start, end));
        } catch (RuntimeException malformed) {
            return;
        }
        if (params.containsKey("type") && !received) {
            // One line with the first payload: "connected" alone said nothing about whether the
            // subscription actually delivers, which is exactly what went wrong first time.
            String sample = data.length() > 96 ? data.substring(0, 96) : data;
            Log.i("成功接收到来自ReKernel的消息: " + sample.replace('\n', ' '));
            received = true;
        }
        String type = params.get("type");
        if ("Binder".equals(type)) {
            dispatchBinder(StringUtils.StringToInteger(params.get("oneway")) == 1,
                    StringUtils.StringToInteger(params.get("target")), params.get("bindertype"));
        } else if ("Network".equals(type)) {
            dispatchNetwork(StringUtils.StringToInteger(params.get("target")));
        }
    }

    /** ReKernel-X delivers structured events; the text transport carries the same facts as text. */
    private static final GenlRekernel.Events GENL_EVENTS = new GenlRekernel.Events() {
        @Override
        public void binder(int binderType, boolean oneway, int targetUid, int binderCode) {
            // Async transactions are skipped unless the kernel says the target's binder buffer
            // overflowed; upstream Cirno uses the same rule. The kernel only reports transactions
            // whose target is currently frozen, so no further filtering is needed here.
            dispatchBinder(oneway, targetUid, binderTypeName(binderType));
        }

        @Override
        public void network(int targetUid) {
            dispatchNetwork(targetUid);
        }
    };

    /** Binder event kinds this build emits: 1 transaction, 2 reply, 3 free-buffer burst. */
    static String binderTypeName(int binderType) {
        switch (binderType) {
            case 1:
                return "transaction";
            case 2:
                return "reply";
            case 3:
                return "free_buffer_full";
            default:
                return "unknown";
        }
    }

    static void dispatchBinder(boolean oneway, int targetUid, String bindertype) {
        if (!GlobalConfigs.shouldHandleKernelBinderEvent() || targetUid <= 0) {
            return;
        }
        String kind = bindertype == null ? "" : bindertype;
        if (oneway && !"free_buffer_full".equals(kind)) {
            return;
        }
        List<AppRecord> appRecords = AppService.getByUid(targetUid);
        if (appRecords == null || appRecords.isEmpty()) {
            return;
        }
        for (AppRecord appRecord : appRecords) {
            if (appRecord == null) {
                continue;
            }
            CFreezerService.temporaryUnfreezeForBinderIfNeed(appRecord,
                    "内核Binder(" + (oneway ? "ASYNC" : "SYNC") + "), 类型: " + kind,
                    GlobalConfigs.binderInterval(), !oneway && "transaction".equals(kind));
        }
    }

    static void dispatchNetwork(int targetUid) {
        if (!GlobalConfigs.shouldHandleKernelNetworkEvent() || targetUid <= 0) {
            logNetworkEventDropped(targetUid);
            return;
        }
        NetworkEventUnfreeze.onPacketForUid(targetUid, "ReKernel \u7f51\u7edc\u5305");
    }

    private static volatile long lastNetworkDropLogAt;

    /** One line a minute, so a mis-selected event backend cannot swallow packets invisibly. */
    private static void logNetworkEventDropped(int uid) {
        long now = System.currentTimeMillis();
        if (now - lastNetworkDropLogAt < 60_000L) {
            return;
        }
        lastNetworkDropLogAt = now;
        Log.i("ReKernel-X 网络包被忽略 -> uid=" + uid
                + " 原因=事件后端不是 ReKernel 内核（当前 "
                + GlobalConfigs.eventBackendName() + "）");
    }
}
