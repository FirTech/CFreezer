package nep.timeline.cfreezer.hook.entity;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.IBinder;

import java.lang.reflect.Proxy;

import org.junit.Test;

public class AppStateOverlayTest {
    private static IBinder token(String name) {
        return (IBinder) Proxy.newProxyInstance(
                AppStateOverlayTest.class.getClassLoader(),
                new Class<?>[] { IBinder.class },
                (proxy, method, args) -> {
                    if ("toString".equals(method.getName())) {
                        return name;
                    }
                    if ("hashCode".equals(method.getName())) {
                        return System.identityHashCode(proxy);
                    }
                    if ("equals".equals(method.getName())) {
                        return proxy == args[0];
                    }
                    return null;
                });
    }

    @Test
    public void aHiddenWindowIsNotAnOverlay() {
        AppState state = new AppState(null);
        assertFalse(state.addWindowToken(token("w1"), false, false));
        assertFalse(state.isOverlay());
    }

    @Test
    public void overlayNeedsBothAppVisibilityAndAppOpVisibility() {
        AppState state = new AppState(null);
        IBinder window = token("w1");
        state.addWindowToken(window, false, false);

        assertFalse("app visibility alone is not enough", state.setWindowAppVisibility(window, true));
        assertFalse(state.isOverlay());

        assertTrue("both gates met", state.setWindowAppOpVisibility(window, true));
        assertTrue(state.isOverlay());

        assertTrue(state.setWindowAppVisibility(window, false));
        assertFalse(state.isOverlay());
    }

    @Test
    public void removingTheWindowClearsTheOverlay() {
        AppState state = new AppState(null);
        IBinder window = token("w1");
        assertFalse(state.addWindowToken(window, true, false));
        assertTrue(state.setWindowAppOpVisibility(window, true));
        assertTrue(state.isOverlay());

        assertTrue(state.removeWindowToken(window));
        assertFalse(state.isOverlay());
    }

    @Test
    public void aSecondWindowKeepsTheOverlayAlive() {
        AppState state = new AppState(null);
        IBinder first = token("w1");
        IBinder second = token("w2");
        state.addWindowToken(first, true, false);
        state.addWindowToken(second, true, false);
        state.setWindowAppOpVisibility(first, true);
        state.setWindowAppOpVisibility(second, true);
        assertTrue(state.isOverlay());

        state.removeWindowToken(first);
        assertTrue("the other window is still visible", state.isOverlay());

        state.removeWindowToken(second);
        assertFalse(state.isOverlay());
    }

    @Test
    public void visibilityForAnUnknownTokenIsIgnored() {
        AppState state = new AppState(null);
        assertFalse(state.setWindowAppVisibility(token("ghost"), true));
        assertFalse(state.isOverlay());
    }
}
