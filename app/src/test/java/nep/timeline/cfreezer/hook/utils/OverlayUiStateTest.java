package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OverlayUiStateTest {
    @Test
    public void detectsOverlayUiFromProcessMethod() {
        assertTrue(OverlayUiState.hasOverlayUi(new ProcessWithOverlayMethod(true)));
        assertFalse(OverlayUiState.hasOverlayUi(new ProcessWithOverlayMethod(false)));
    }

    @Test
    public void detectsOverlayUiFromProcessStateRecord() {
        assertTrue(OverlayUiState.hasOverlayUi(new ProcessWithState(true)));
        assertFalse(OverlayUiState.hasOverlayUi(new ProcessWithState(false)));
    }

    @Test
    public void detectsOverlayUiFromWindowProcessController() {
        assertTrue(OverlayUiState.hasOverlayUi(new ProcessWithWindowProcessController(true)));
        assertFalse(OverlayUiState.hasOverlayUi(new ProcessWithWindowProcessController(false)));
    }

    @Test
    public void missingStateDoesNotCrash() {
        assertFalse(OverlayUiState.hasOverlayUi(null));
        assertFalse(OverlayUiState.hasOverlayUi(new Object()));
    }

    private static final class ProcessWithOverlayMethod {
        private final boolean overlay;

        private ProcessWithOverlayMethod(boolean overlay) {
            this.overlay = overlay;
        }

        @SuppressWarnings("unused")
        private boolean hasOverlayUi() {
            return overlay;
        }
    }

    private static final class ProcessWithState {
        @SuppressWarnings("unused")
        private final State mState;

        private ProcessWithState(boolean overlay) {
            this.mState = new State(overlay);
        }
    }

    private static final class State {
        @SuppressWarnings("unused")
        private final boolean mHasOverlayUi;

        private State(boolean overlay) {
            this.mHasOverlayUi = overlay;
        }
    }

    private static final class ProcessWithWindowProcessController {
        @SuppressWarnings("unused")
        private final WindowProcessController mWindowProcessController;

        private ProcessWithWindowProcessController(boolean overlay) {
            this.mWindowProcessController = new WindowProcessController(overlay);
        }
    }

    private static final class WindowProcessController {
        private final boolean overlay;

        private WindowProcessController(boolean overlay) {
            this.overlay = overlay;
        }

        @SuppressWarnings("unused")
        private boolean hasOverlayUi() {
            return overlay;
        }
    }
}
