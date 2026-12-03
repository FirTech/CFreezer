package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ForegroundServiceStateTest {
    @Test
    public void unavailableForegroundServiceFlagIsDistinctFromFalse() {
        org.junit.Assert.assertNull(ForegroundServiceState.probe(new Object()));
        org.junit.Assert.assertNull(ForegroundServiceState.probe(null));
    }

    @Test
    public void detectsForegroundServiceFromProcessServiceRecordMethod() {
        assertTrue(ForegroundServiceState.hasForegroundServices(new ProcessWithServiceRecord(true)));
        assertFalse(ForegroundServiceState.hasForegroundServices(new ProcessWithServiceRecord(false)));
    }

    @Test
    public void detectsForegroundServiceFromBooleanFields() {
        assertTrue(ForegroundServiceState.hasForegroundServices(new ProcessWithBooleanField(true)));
        assertFalse(ForegroundServiceState.hasForegroundServices(new ProcessWithBooleanField(false)));
    }

    @Test
    public void missingStateDoesNotCrash() {
        assertFalse(ForegroundServiceState.hasForegroundServices(null));
        assertFalse(ForegroundServiceState.hasForegroundServices(new Object()));
    }

    private static final class ProcessWithServiceRecord {
        @SuppressWarnings("unused")
        private final Services mServices;

        private ProcessWithServiceRecord(boolean foreground) {
            this.mServices = new Services(foreground);
        }
    }

    private static final class Services {
        private final boolean foreground;

        private Services(boolean foreground) {
            this.foreground = foreground;
        }

        @SuppressWarnings("unused")
        private boolean hasForegroundServices() {
            return foreground;
        }
    }

    private static final class ProcessWithBooleanField {
        @SuppressWarnings("unused")
        private final boolean mHasForegroundServices;

        private ProcessWithBooleanField(boolean foreground) {
            this.mHasForegroundServices = foreground;
        }
    }
}
