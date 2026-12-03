package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nep.timeline.cfreezer.configs.settings.GlobalSettings;

/**
 * The binder-thaw event channel on OPLUS builds is the {@code hans} daemon: the kernel delivers
 * binder/network/signal events over netlink and system_server's {@code OplusHansManager} hands
 * them to this module's hook. When that daemon is stopped the kernel logs
 * {@code hans_report: genlmsg_unicast failed! err = -111} for every event and the whole
 * binder-thaw path is silently dead -- verified on the test device 2026-10-14 (1000+ failures,
 * zero {@code 原因=Binder} thaws, channel immediately healthy after starting the daemon).
 *
 * <p>The repair is gated on the same conditions the hook itself is gated on, so a user who
 * never selected the Hans backend is untouched.
 */
public class HansDaemonRepairPolicyTest {
    private static GlobalSettings hansBackendSettings() {
        GlobalSettings settings = new GlobalSettings();
        settings.advancedFreezeBackend = 103; // HANS
        settings.proMode = true;
        settings.liteMode = false;
        settings.fullyAutomatic = false;
        return settings;
    }

    @Test
    public void repairsAStoppedDaemonWhileTheHansBackendIsActive() {
        assertTrue(AdvancedRuntimePolicy.shouldRepairHansDaemon(hansBackendSettings(), "stopped"));
    }

    @Test
    public void leavesARunningDaemonAlone() {
        assertFalse(AdvancedRuntimePolicy.shouldRepairHansDaemon(hansBackendSettings(), "running"));
    }

    @Test
    public void neverRepairsWithoutTheHansBackend() {
        GlobalSettings auto = new GlobalSettings();
        auto.proMode = true;
        assertFalse("backend AUTO must not touch a vendor service",
                AdvancedRuntimePolicy.shouldRepairHansDaemon(auto, "stopped"));

        GlobalSettings millet = new GlobalSettings();
        millet.advancedFreezeBackend = 102; // MILLET
        millet.proMode = true;
        assertFalse("a different vendor backend must not start the hans daemon",
                AdvancedRuntimePolicy.shouldRepairHansDaemon(millet, "stopped"));
    }

    @Test
    public void honoursTheProfessionalModeGate() {
        GlobalSettings lite = hansBackendSettings();
        lite.liteMode = true;
        assertFalse("lite mode disables the advanced backends, so the daemon must stay untouched",
                AdvancedRuntimePolicy.shouldRepairHansDaemon(lite, "stopped"));

        GlobalSettings automatic = hansBackendSettings();
        automatic.fullyAutomatic = true;
        assertFalse(AdvancedRuntimePolicy.shouldRepairHansDaemon(automatic, "stopped"));

        GlobalSettings notProfessional = hansBackendSettings();
        notProfessional.proMode = false;
        assertFalse(AdvancedRuntimePolicy.shouldRepairHansDaemon(notProfessional, "stopped"));
    }

    @Test
    public void anUnreadableStateIsNotAReasonToStartServices() {
        assertFalse(AdvancedRuntimePolicy.shouldRepairHansDaemon(hansBackendSettings(), null));
        assertFalse(AdvancedRuntimePolicy.shouldRepairHansDaemon(null, "stopped"));
    }

    @Test
    public void aNeverStartedServiceReportsEmptyAndMustBeRepaired() {
        // getprop returns "" for a service that was never started; observed on the test device
        // after a cold boot where the daemon was missing entirely.
        assertTrue(AdvancedRuntimePolicy.shouldRepairHansDaemon(hansBackendSettings(), ""));
        assertTrue(AdvancedRuntimePolicy.shouldRepairHansDaemon(hansBackendSettings(), "  "));
    }

    @Test
    public void commandsReadAndStartTheStoppedService() {
        assertTrue(AdvancedRuntimePolicy.hansDaemonStateCommand().contains("init.svc.hans"));
        String start = AdvancedRuntimePolicy.hansDaemonStartCommand();
        assertTrue("the property trigger start must be driven",
                start.contains("setprop sys.hans.enable true"));
        assertTrue("the explicit start covers a stopped service with an already-true property",
                start.contains("setprop ctl.start hans"));
    }
}
