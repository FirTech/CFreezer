package nep.timeline.cfreezer.ui.viewModel;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import nep.timeline.cfreezer.R;

public class FrozenTagStyleTest {
    @Test
    public void v2UsesTheIconBackgroundFill() {
        assertEquals(R.color.frozen_tag_v2, FrozenTagStyle.backgroundColorRes("V2"));
    }

    @Test
    public void v1UsesTheTealFill() {
        assertEquals(R.color.frozen_tag_v1, FrozenTagStyle.backgroundColorRes("V1"));
    }

    @Test
    public void sigstopUsesTheAmberFill() {
        assertEquals(R.color.frozen_tag_sigstop, FrozenTagStyle.backgroundColorRes("SIGSTOP"));
    }

    @Test
    public void everyOtherStateUsesTheNeutralFill() {
        String[] otherStates = {
                null, "", "PARTIAL", "MIXED", "FROZEN", "SYSTEM_NOT_FLAGGED_BUT_FROZEN", "V3"
        };

        for (String state : otherStates) {
            assertEquals(state, R.color.frozen_tag_default, FrozenTagStyle.backgroundColorRes(state));
        }
    }
}
