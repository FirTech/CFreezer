package nep.timeline.cfreezer.ui.page;

/** Short display labels. Unknown private identifiers stay available in the original journal. */
final class WakeLogLabels {
    private WakeLogLabels() {}

    static String broadcast(String action) {
        return switch (action) {
            case "com.xiaomi.mipush.MESSAGE_ARRIVED", "com.xiaomi.mipush.RECEIVE_MESSAGE" -> "小米推送";
            case "com.heytap.mcs.action.RECEIVE_MCS_MESSAGE" -> "OPPO 推送";
            case "com.huawei.android.push.intent.RECEIVE" -> "华为推送";
            case "android.appwidget.action.APPWIDGET_ENABLED" -> "桌面组件启用";
            case "android.appwidget.action.APPWIDGET_UPDATE", "android.appwidget.action.APPWIDGET_ENABLE_AND_UPDATE" -> "桌面组件更新";
            case "android.appwidget.action.APPWIDGET_DELETED" -> "桌面组件移除";
            case "com.baidu.techain.x18.ACTION_HEARTBEAT" -> "百度组件心跳";
            case "YYIM_JUMP_CONNECTION_DEAMON_ALARM" -> "连接保活";
            case "android.intent.action.SCREEN_ON" -> "亮屏";
            case "android.intent.action.SCREEN_OFF" -> "息屏";
            case "android.intent.action.USER_PRESENT" -> "解锁";
            case "android.intent.action.BATTERY_CHANGED" -> "电量变化";
            case "android.intent.action.BATTERY_LOW" -> "低电量";
            case "android.intent.action.BATTERY_OKAY" -> "电量恢复";
            case "android.intent.action.ACTION_POWER_CONNECTED" -> "开始充电";
            case "android.intent.action.ACTION_POWER_DISCONNECTED" -> "断开电源";
            case "android.intent.action.TIME_TICK" -> "分钟更新";
            case "android.intent.action.TIME_SET" -> "时间调整";
            case "android.intent.action.TIMEZONE_CHANGED" -> "时区变化";
            case "android.intent.action.DATE_CHANGED" -> "日期变化";
            case "android.intent.action.CLOSE_SYSTEM_DIALOGS" -> "关闭系统弹窗";
            case "android.intent.action.SIM_STATE_CHANGED" -> "SIM 状态变化";
            case "android.intent.action.BOOT_COMPLETED", "android.intent.action.LOCKED_BOOT_COMPLETED" -> "开机完成";
            case "android.intent.action.USER_UNLOCKED" -> "用户已解锁";
            case "android.intent.action.LOCALE_CHANGED" -> "语言地区变化";
            case "android.intent.action.CONFIGURATION_CHANGED" -> "系统配置变化";
            case "android.intent.action.PACKAGE_ADDED" -> "应用安装";
            case "android.intent.action.PACKAGE_REMOVED" -> "应用移除";
            case "android.intent.action.PACKAGE_REPLACED", "android.intent.action.MY_PACKAGE_REPLACED" -> "应用更新";
            case "android.intent.action.PACKAGE_CHANGED" -> "应用组件变化";
            case "android.intent.action.PACKAGE_RESTARTED" -> "应用重启";
            case "android.intent.action.MEDIA_MOUNTED" -> "存储已挂载";
            case "android.intent.action.MEDIA_UNMOUNTED", "android.intent.action.MEDIA_EJECT" -> "存储已卸载";
            case "android.intent.action.HEADSET_PLUG" -> "耳机插拔";
            case "android.intent.action.MEDIA_BUTTON" -> "媒体按键";
            case "android.os.action.DEVICE_IDLE_MODE_CHANGED" -> "打盹状态变化";
            case "android.os.action.POWER_SAVE_MODE_CHANGED" -> "省电模式变化";
            case "android.net.conn.CONNECTIVITY_CHANGE" -> "网络变化";
            case "android.net.wifi.SCAN_RESULTS" -> "无线网络扫描";
            case "android.net.wifi.WIFI_STATE_CHANGED" -> "无线网络开关";
            case "android.net.wifi.STATE_CHANGE" -> "无线网络连接";
            case "android.net.wifi.RSSI_CHANGED" -> "无线信号变化";
            case "android.bluetooth.adapter.action.STATE_CHANGED" -> "蓝牙状态变化";
            case "android.bluetooth.adapter.action.CONNECTION_STATE_CHANGED" -> "蓝牙连接变化";
            case "com.google.android.c2dm.intent.RECEIVE" -> "谷歌推送";
            case "com.baidu.techain.push.action.PUSH_EVENT" -> "百度推送事件";
            case "com.tencent.mm.ACTION.note_tracemsg_lock" -> "聊天记录加锁";
            case "com.tencent.mm.ACTION.note_tracemsg_unlock" -> "聊天记录解锁";
            case "com.tencent.mm.Emoji_Update" -> "表情更新";
            case "action_app_in_out" -> "前后台切换";
            case "action_app_process_start", "com.tencent.process.starting" -> "进程启动";
            case "com.tencent.process.exit" -> "进程退出";
            case "com.tencent.process.stopping" -> "进程停止中";
            case "com.tencent.process.memory.count" -> "进程内存统计";
            case "com.tencent.plugin.state.change" -> "插件状态变化";
            case "com.tencent.mobileqq.ecommerce.broadcast.hr.notify" -> "电商通知";
            case "com.tencent.mobileqq.msf.startmsf" -> "消息服务启动";
            case "com.tencent.mobileqq.msf.bd.netchange" -> "消息网络变化";
            case "mqq.intent.action.QQ_FOREGROUND" -> "QQ 进入前台";
            case "mqq.intent.action.QQ_BACKGROUND" -> "QQ 进入后台";
            case "com.tencent.mobileqq.broadcast.qq" -> "QQ 内部广播";
            case "com.tencent.mobileqq_SimpleEventBusReceiver_DISPATCH_SIMPLE_BUS_EVENT" -> "内部事件派发";
            case "upesn_esn_com.yongyou.youpu_.notice_unread_count_change" -> "未读数更新";
            case "upesn_esn_com.yongyou.youpu_com.yongyou.youpu.provider.Roster" -> "联系人列表事件";
            case "upesn_esn_com.yongyou.youpu_IMJUMP_AUTHED" -> "即时通信认证";
            case "upesn_esn_com.yongyou.youpu_.user_onlin_edeliver" -> "用户在线事件";
            case "upesn_esn_com.yongyou.youpu_IMJUMP_MULTI_CLIENT_LIST_UPDATE" -> "登录设备列表更新";
            case "upesn_esn_com.yongyou.youpu_com.yongyou.youpu.provider.recentChats" -> "最近会话事件";
            case "upesn_esn_com.yongyou.youpu_.secretary_list_update" -> "秘书列表更新";
            case "com.meituan.android.hades.action.hap_create" -> "组件创建";
            case "com.meituan.android.hades.action.pin.dex_delivery" -> "代码组件下发";
            case "com.sankuai.meituan.DYNOPARTS_MONITOR_CONFIG_CHANGED" -> "组件监控配置变化";
            default -> {
                if (action.startsWith("ALARM_ACTION(") && action.endsWith(")")) yield "定时回调";
                if (action.startsWith("com.tencent.mobileqq:MSF_")) yield "消息服务事件";
                yield "类型未知";
            }
        };
    }

    static String service(String component, String callback) {
        int separator = component.indexOf('/');
        if (separator >= 0 && separator + 1 < component.length()) {
            String cls = component.substring(separator + 1);
            component = cls.startsWith(".") ? component.substring(0, separator) + cls : cls;
        }
        String description = switch (component) {
            case "com.baidu.swan.apps.process.messaging.service.SwanAppMessengerService" -> "小程序消息";
            case "com.baidu.sofire.MyService" -> "SoFire 插件调度";
            case "com.meituan.android.hades.boot.PinMonitorService" -> "组件监控";
            case "com.meituan.android.common.statistics.ipc.LeaderService" -> "统计协调";
            case "com.yonyou.sns.im.core.YYIMService" -> "即时通信";
            case "com.tencent.mobileqq.msf.service.MSFAliveJobService" -> "后台保活";
            case "com.tencent.mobileqq.msf.service.MsfService" -> "消息服务";
            case "androidx.work.impl.background.systemjob.SystemJobService" -> "计划任务";
            case "com.qq.e.comm.DownloadService" -> "下载服务";
            case "com.deepseekharness.app.backup.AutomaticBackupService" -> "自动备份";
            case "com.google.android.gms.measurement.AppMeasurementJobService" -> "统计上报";
            case "com.xingin.pushproxy.GeTuiIntentService" -> "个推消息";
            default -> component.startsWith("org.telegram.") && component.endsWith(".NotificationsService")
                    ? "通知服务" : "";
        };
        String phase = switch (callback) {
            case "create" -> "创建";
            case "destroy" -> "销毁";
            case "bind" -> "绑定";
            case "unbind", "bring_down_unbind" -> "解绑";
            case "rebind" -> "重绑";
            case "start" -> "启动";
            case "exec", "execute" -> "执行";
            case "stop" -> "停止";
            case "restart" -> "重启";
            default -> "";
        };
        String label = description.isEmpty() ? "服务回调" : "服务 " + description;
        return label + phase;
    }

    static String ams(String source, String code) {
        return switch (source) {
            case "NONE" -> "未细分原因";
            case "ACTIVITY" -> "界面状态变化";
            case "UI_VISIBILITY" -> "界面可见性";
            case "START_RECEIVER" -> "启动广播接收器";
            case "FINISH_RECEIVER" -> "广播处理结束";
            case "START_SERVICE" -> "启动服务";
            case "BIND_SERVICE" -> "绑定服务";
            case "UNBIND_SERVICE" -> "解绑服务";
            case "STOP_SERVICE" -> "停止服务";
            case "EXECUTING_SERVICE" -> "执行服务";
            case "GET_PROVIDER" -> "访问提供者";
            case "REMOVE_PROVIDER" -> "移除提供者";
            case "ALLOWLIST" -> "白名单变化";
            case "PROCESS_BEGIN" -> "进程启动";
            case "PROCESS_END" -> "进程退出";
            case "TRIM_MEMORY" -> "内存修剪";
            case "PING" -> "进程探活";
            case "FILE_LOCKS" -> "文件锁";
            case "FILE_LOCK_CHECK_FAILURE" -> "文件锁检查失败";
            case "BINDER_TXNS" -> "Binder 调用";
            case "FEATURE_FLAGS" -> "功能开关变化";
            case "SHORT_FGS_TIMEOUT" -> "短时前台服务超时";
            case "SYSTEM_INIT" -> "系统初始化";
            case "BACKUP" -> "应用备份";
            case "SHELL" -> "Shell 命令";
            case "REMOVE_TASK" -> "移除任务";
            case "UID_IDLE" -> "UID 空闲";
            case "RESTRICTION_CHANGE" -> "后台限制变化";
            case "COMPONENT_DISABLED" -> "组件已停用";
            case "OOM_ADJ_FOLLOW_UP" -> "优先级后续复查";
            case "OOM_ADJ_RECONFIGURATION" -> "优先级配置变化";
            default -> code.isEmpty() || "-1".equals(code) ? "原因未知" : "原因码 " + code;
        };
    }
}
