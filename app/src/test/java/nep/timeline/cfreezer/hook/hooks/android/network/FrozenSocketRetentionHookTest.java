package nep.timeline.cfreezer.hook.hooks.android.network;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertSame;

public class FrozenSocketRetentionHookTest {
    @Test
    public void clearsOnlyProtectedFrozenUidsInTheSocketHandler() {
        int[] uids = {10001, 10002, 10003};
        int[] states = {1, 1, 2};

        assertArrayEquals(new int[]{2, 1, 2},
                FrozenSocketRetentionHook.socketStates(uids, states, uid -> uid != 10002));
        assertArrayEquals(new int[]{1, 1, 2}, states);
    }

    @Test
    public void unchangedStatesArePassedThrough() {
        int[] states = {1, 2};

        assertSame(states, FrozenSocketRetentionHook.socketStates(
                new int[]{10001, 10002}, states, uid -> uid == 10002));
        assertSame(states, FrozenSocketRetentionHook.socketStates(
                new int[]{10001}, states, uid -> true));
    }
}
