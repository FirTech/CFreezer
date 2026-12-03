package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HansSignalPolicyTest {
    /** Cirno 在 HansKernel 的 SIGNAL_TYPE(3) 分支里只处理这四个致命信号。 */
    @Test
    public void handlesTheFourKillSignalsCirnoFiltersOn() {
        assertTrue(HansSignalPolicy.isHandledKillSignal(9));  // SIGKILL
        assertTrue(HansSignalPolicy.isHandledKillSignal(15)); // SIGTERM
        assertTrue(HansSignalPolicy.isHandledKillSignal(6));  // SIGABRT
        assertTrue(HansSignalPolicy.isHandledKillSignal(3));  // SIGQUIT
    }

    /** 其余信号不能动进程记录，否则会误删仍在运行的进程。 */
    @Test
    public void ignoresSignalsThatDoNotKillTheProcess() {
        assertFalse(HansSignalPolicy.isHandledKillSignal(0));
        assertFalse(HansSignalPolicy.isHandledKillSignal(1));  // SIGHUP
        assertFalse(HansSignalPolicy.isHandledKillSignal(2));  // SIGINT
        assertFalse(HansSignalPolicy.isHandledKillSignal(18)); // SIGCONT
        assertFalse(HansSignalPolicy.isHandledKillSignal(19)); // SIGSTOP
        assertFalse(HansSignalPolicy.isHandledKillSignal(-1));
    }
}
