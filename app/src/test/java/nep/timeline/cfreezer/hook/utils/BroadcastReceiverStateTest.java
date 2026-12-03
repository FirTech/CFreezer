package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class BroadcastReceiverStateTest {
    @Test
    public void detectsDirectCurrentReceivers() {
        DirectProcessRecord record = new DirectProcessRecord();
        assertFalse(BroadcastReceiverState.hasActiveReceivers(record));

        record.curReceivers.add(new Object());
        assertTrue(BroadcastReceiverState.hasActiveReceivers(record));
    }

    @Test
    public void detectsNestedCurrentReceivers() {
        NestedProcessRecord record = new NestedProcessRecord();
        assertFalse(BroadcastReceiverState.hasActiveReceivers(record));

        record.mReceivers.mCurReceivers.add(new Object());
        assertTrue(BroadcastReceiverState.hasActiveReceivers(record));
    }

    @Test
    public void detectsActiveReceiverAcrossApplicationProcesses() {
        DirectProcessRecord idleProcess = new DirectProcessRecord();
        NestedProcessRecord receivingProcess = new NestedProcessRecord();
        receivingProcess.mReceivers.mCurReceivers.add(new Object());

        assertTrue(BroadcastReceiverState.hasAnyActiveReceivers(Arrays.asList(idleProcess, receivingProcess)));
    }

    @Test
    public void noActiveReceiversAllowsApplicationFreeze() {
        assertFalse(BroadcastReceiverState.hasAnyActiveReceivers(Arrays.asList(
                new DirectProcessRecord(),
                new NestedProcessRecord()
        )));
    }

    @Test
    public void recognizesKnownFieldShapesEvenWhenIdle() {
        assertTrue(BroadcastReceiverState.hasRecognizableReceiverFields(new DirectProcessRecord()));
        assertTrue(BroadcastReceiverState.hasRecognizableReceiverFields(new NestedProcessRecord()));
    }

    @Test
    public void unknownFieldShapeIsNotRecognized() {
        assertFalse(BroadcastReceiverState.hasRecognizableReceiverFields(new RenamedProcessRecord()));
        assertFalse(BroadcastReceiverState.hasRecognizableReceiverFields(new NullHolderProcessRecord()));
        assertFalse(BroadcastReceiverState.hasRecognizableReceiverFields(null));
    }

    @Test
    public void listsReceiverLikeFieldNamesForDiagnosis() {
        List<String> names = BroadcastReceiverState.receiverLikeFieldNames(new RenamedProcessRecord());
        assertTrue(names.contains("mReceiverRecord"));
        assertFalse(names.contains("unrelated"));
    }

    @Test
    public void modernQueueCounterDetectsActiveReceiverWhileSetStaysEmpty() {
        // API 34+ BroadcastProcessQueue only bumps ProcessReceiverRecord.mCurReceiversSize;
        // the mCurReceivers set stays empty (verified on API 36 services.jar).
        ModernProcessRecord record = new ModernProcessRecord();
        assertFalse(BroadcastReceiverState.hasActiveReceivers(record));

        record.mReceivers.mCurReceiversSize = 1;
        assertTrue(BroadcastReceiverState.hasActiveReceivers(record));
    }

    @Test
    public void recognizedFieldPathsNameEverySignal() {
        List<String> paths = BroadcastReceiverState.recognizedReceiverFieldPaths(new ModernProcessRecord());
        assertTrue(paths.contains("mReceivers.mCurReceivers"));
        assertTrue(paths.contains("mReceivers.mCurReceiversSize"));
        assertTrue(BroadcastReceiverState.recognizedReceiverFieldPaths(new RenamedProcessRecord()).isEmpty());
    }

    @Test
    public void processStateControllerFlagDistinguishesIdleActiveAndUnavailable() {
        ControllerProcess record = new ControllerProcess();
        var reader = BroadcastReceiverState.ActivityReader.resolve(ControllerProcess.class);
        assertNotNull(reader);
        assertEquals(0, reader.read(record));
        assertFalse(BroadcastReceiverState.hasActiveReceivers(record));

        record.mReceivers.mIsReceivingBroadcast = true;
        assertEquals(1, reader.read(record));
        assertTrue(BroadcastReceiverState.hasActiveReceivers(record));

        record.mReceivers = null;
        assertEquals(-1, reader.read(record));
    }

    private static final class ControllerProcess {
        private ControllerReceiver mReceivers = new ControllerReceiver();
    }

    private static final class ControllerReceiver {
        private boolean mIsReceivingBroadcast;
    }

    private static final class ModernProcessRecord {
        final ModernReceiverState mReceivers = new ModernReceiverState();
    }

    private static final class ModernReceiverState {
        final java.util.Set<Object> mCurReceivers = new java.util.HashSet<>();
        int mCurReceiversSize = 0;
    }

    private static final class RenamedProcessRecord {
        final List<Object> mReceiverRecord = new ArrayList<>();
        final int unrelated = 0;
    }

    private static final class NullHolderProcessRecord {
        final ReceiverState mReceivers = null;
    }

    private static final class DirectProcessRecord {
        final List<Object> curReceivers = new ArrayList<>();
    }

    private static final class NestedProcessRecord {
        final ReceiverState mReceivers = new ReceiverState();
    }

    private static final class ReceiverState {
        final List<Object> mCurReceivers = new ArrayList<>();
    }
}
