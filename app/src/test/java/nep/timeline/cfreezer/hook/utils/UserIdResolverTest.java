package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class UserIdResolverTest {
    @Test
    public void explicitUserIdIsKept() {
        assertEquals(10, UserIdResolver.resolve(10, 0));
    }

    @Test
    public void negativeSystemUserIdUsesCurrentUser() {
        assertEquals(0, UserIdResolver.resolve(-1, 0));
        assertEquals(10, UserIdResolver.resolve(-2, 10));
        assertEquals(11, UserIdResolver.resolve(-3, 11));
    }
}
