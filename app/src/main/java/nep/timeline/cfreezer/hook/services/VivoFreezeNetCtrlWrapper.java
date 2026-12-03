package nep.timeline.cfreezer.hook.services;

/**
 * 持有 vivo 框架构造出的 FreezeNetCtrl2 实例（由 VivoFreezeNetCtrlHook 捕获）。
 *
 * <p>当前是**只写**的持有者：Cirno 里读它的消费者（AppConfigs / CFreezerService 的 vivo 分支）
 * 与 Cirno 原版的 startTrackerUid / stopTrackerUid / setUidFreezeState 三个反射驱动方法
 * 都尚未移植。等那些消费者移植进来时，在此补读取访问器即可，不需要新建类。
 */
public class VivoFreezeNetCtrlWrapper {
    private static volatile Object freezeNetCtrl = null;

    public static void setInstance(Object instance) {
        freezeNetCtrl = instance;
    }
}
