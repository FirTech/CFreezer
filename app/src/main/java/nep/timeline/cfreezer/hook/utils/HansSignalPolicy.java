package nep.timeline.cfreezer.hook.utils;

/**
 * OPPO Hans 内核信号事件的判据（{@code OplusHansManager.unfreezeForKernel} 的 type=3 分支）。
 *
 * <p>抽成纯函数是为了能单测 —— hook 本体依赖 Xposed 与 system_server，JVM 单元测试加载不了。
 */
public final class HansSignalPolicy {
    private HansSignalPolicy() {
    }

    /** SIGKILL / SIGTERM / SIGABRT / SIGQUIT —— 过滤集合与 Cirno 一致。 */
    public static boolean isHandledKillSignal(int code) {
        return code == 9 || code == 15 || code == 6 || code == 3;
    }
}
