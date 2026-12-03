package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class BroadcastArgsResolverTest {
    @Test
    public void senderUidIsThreeSlotsBeforeResolvedUserIdOnAndroid12() {
        Object[] args = new Object[22];
        args[16] = 2000;
        args[19] = 0;

        assertEquals(2000, BroadcastArgsResolver.senderUid(args, 32));
    }

    @Test
    public void senderUidIsThreeSlotsBeforeResolvedUserIdOnAndroid13() {
        Object[] args = new Object[23];
        args[17] = 1000;
        args[20] = 0;

        assertEquals(1000, BroadcastArgsResolver.senderUid(args, 33));
    }

    @Test
    public void senderUidIsThreeSlotsBeforeResolvedUserIdOnAndroid14AndLater() {
        Object[] args = new Object[24];
        args[18] = 1000;
        args[21] = 0;

        assertEquals(1000, BroadcastArgsResolver.senderUid(args, 34));
        assertEquals(1000, BroadcastArgsResolver.senderUid(args, 35));
    }

    @Test
    public void missingSenderUidReturnsMinusOne() {
        assertEquals(-1, BroadcastArgsResolver.senderUid(new Object[3], 32));
    }

    /** AOSP 的 broadcastIntentLocked：caller, callerPackage, callerUid, intent, ... → Intent 恒在第 3 位。
     * 真实首参是 hidden 的 IApplicationThread，形状测试用 Object 占位即可。 */
    @Test
    public void intentIndexFindsIntentInTheAospShape() {
        Class<?>[] types = {Object.class, String.class, int.class,
                android.content.Intent.class, String.class};
        assertEquals(3, BroadcastArgsResolver.intentIndex(types));
    }

    @Test
    public void intentIndexReturnsMinusOneWhenNoIntentIsDeclared() {
        assertEquals(-1, BroadcastArgsResolver.intentIndex(new Class<?>[] {String.class, int.class}));
    }

    @Test
    public void intentIndexTakesTheFirstIntentWhenSeveralAreDeclared() {
        assertEquals(0, BroadcastArgsResolver.intentIndex(
                new Class<?>[] {android.content.Intent.class, int.class, android.content.Intent.class}));
    }

    @Test
    public void intentIndexSurvivesNullInput() {
        assertEquals(-1, BroadcastArgsResolver.intentIndex(null));
    }
}
