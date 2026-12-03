package nep.timeline.cfreezer.hook.entity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import android.os.IBinder;
import android.os.RemoteException;

import com.google.gson.Gson;

import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public class LocationListenerRegistryTest {
    private static final Gson GSON = new Gson();

    @Test
    public void registerTracksBinderAndLinksOnce() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        FakeBinder fakeBinder = new FakeBinder();

        assertTrue(registry.register(fakeBinder.binder(), () -> { }));

        assertTrue(registry.listeners().contains(fakeBinder.binder()));
        assertEquals(1, fakeBinder.linkCount());
        assertEquals(0, fakeBinder.unlinkCount());
    }

    @Test
    public void binderDeathRemovesListenerAndNotifiesOnce() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        FakeBinder fakeBinder = new FakeBinder();
        AtomicInteger deaths = new AtomicInteger();
        assertTrue(registry.register(fakeBinder.binder(), deaths::incrementAndGet));
        IBinder.DeathRecipient recipient = fakeBinder.linkedRecipient();

        recipient.binderDied();
        recipient.binderDied();

        assertTrue(registry.listeners().isEmpty());
        assertEquals(1, deaths.get());
    }

    @Test
    public void unregisterUnlinksAndLateDeathDoesNotNotify() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        FakeBinder fakeBinder = new FakeBinder();
        AtomicInteger deaths = new AtomicInteger();
        assertTrue(registry.register(fakeBinder.binder(), deaths::incrementAndGet));
        IBinder.DeathRecipient recipient = fakeBinder.linkedRecipient();

        assertTrue(registry.unregister(fakeBinder.binder()));
        recipient.binderDied();

        assertTrue(registry.listeners().isEmpty());
        assertEquals(1, fakeBinder.unlinkCount());
        assertEquals(0, deaths.get());
    }

    @Test
    public void failedLinkRollsBackAllLocalState() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        FakeBinder fakeBinder = new FakeBinder();
        fakeBinder.failNextLink();
        AtomicInteger deaths = new AtomicInteger();

        assertFalse(registry.register(fakeBinder.binder(), deaths::incrementAndGet));

        assertTrue(registry.listeners().isEmpty());
        assertEquals(1, fakeBinder.linkCount());
        assertEquals(0, deaths.get());
    }

    @Test
    public void clearUnlinksEveryBinderAndEmptiesView() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        FakeBinder first = new FakeBinder();
        FakeBinder second = new FakeBinder();
        assertTrue(registry.register(first.binder(), () -> { }));
        assertTrue(registry.register(second.binder(), () -> { }));

        registry.clear();

        assertTrue(registry.listeners().isEmpty());
        assertEquals(1, first.unlinkCount());
        assertEquals(1, second.unlinkCount());
    }

    @Test
    public void duplicateRegisterDoesNotCreateAnotherDeathRecipient() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        FakeBinder fakeBinder = new FakeBinder();
        AtomicInteger firstDeaths = new AtomicInteger();
        AtomicInteger duplicateDeaths = new AtomicInteger();

        assertTrue(registry.register(fakeBinder.binder(), firstDeaths::incrementAndGet));
        assertFalse(registry.register(fakeBinder.binder(), duplicateDeaths::incrementAndGet));
        fakeBinder.linkedRecipient().binderDied();

        assertEquals(1, fakeBinder.linkCount());
        assertEquals(1, firstDeaths.get());
        assertEquals(0, duplicateDeaths.get());
    }

    @Test
    public void nullBinderIsRejectedWithoutCallback() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        AtomicInteger deaths = new AtomicInteger();

        assertFalse(registry.register(null, deaths::incrementAndGet));

        assertTrue(registry.listeners().isEmpty());
        assertEquals(0, deaths.get());
    }

    @Test(expected = UnsupportedOperationException.class)
    public void listenerViewCannotBeMutatedExternally() {
        LocationListenerRegistry registry = new LocationListenerRegistry();
        Set<IBinder> listeners = registry.listeners();

        listeners.add(new FakeBinder().binder());
    }

    @Test
    public void appRecordResetClearsOldRegistryBeforeReplacingState() {
        AppRecord appRecord = GSON.fromJson(
                "{\"packageName\":\"com.example.location\",\"userId\":0}",
                AppRecord.class
        );
        AppState oldState = new AppState(appRecord);
        appRecord.setAppState(oldState);
        appRecord.setFrozen(true);
        FakeBinder fakeBinder = new FakeBinder();
        assertTrue(oldState.registerLocationListener(fakeBinder.binder(), () -> { }));

        appRecord.reset();

        assertNotSame(oldState, appRecord.getAppState());
        assertTrue(oldState.getLocationListeners().isEmpty());
        assertEquals(1, fakeBinder.unlinkCount());
        // A reset is "the processes are gone", not "the freeze is gone": the uid cgroup outlives
        // them, so dropping the claim here is what produced orphan freezes. Forgetting is separate.
        assertTrue(appRecord.isFrozen());
        appRecord.forgetFrozen();
        assertFalse(appRecord.isFrozen());
    }

    private static final class FakeBinder implements InvocationHandler {
        private final IBinder binder = (IBinder) Proxy.newProxyInstance(
                LocationListenerRegistryTest.class.getClassLoader(),
                new Class<?>[] { IBinder.class },
                this
        );
        private IBinder.DeathRecipient recipient;
        private int linkCount;
        private int unlinkCount;
        private boolean failNextLink;

        IBinder binder() {
            return binder;
        }

        IBinder.DeathRecipient linkedRecipient() {
            return recipient;
        }

        int linkCount() {
            return linkCount;
        }

        int unlinkCount() {
            return unlinkCount;
        }

        void failNextLink() {
            failNextLink = true;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            return switch (method.getName()) {
                case "linkToDeath" -> {
                    linkCount++;
                    if (failNextLink) {
                        failNextLink = false;
                        throw new RemoteException("simulated dead binder");
                    }
                    recipient = (IBinder.DeathRecipient) args[0];
                    yield null;
                }
                case "unlinkToDeath" -> {
                    unlinkCount++;
                    boolean matched = recipient == args[0];
                    if (matched)
                        recipient = null;
                    yield matched;
                }
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> "FakeBinder";
                case "isBinderAlive", "pingBinder" -> true;
                case "getInterfaceDescriptor" -> "test";
                default -> defaultValue(method.getReturnType());
            };
        }

        private static Object defaultValue(Class<?> type) {
            if (!type.isPrimitive())
                return null;
            if (type == boolean.class)
                return false;
            if (type == byte.class)
                return (byte) 0;
            if (type == short.class)
                return (short) 0;
            if (type == int.class)
                return 0;
            if (type == long.class)
                return 0L;
            if (type == float.class)
                return 0F;
            if (type == double.class)
                return 0D;
            if (type == char.class)
                return '\0';
            return null;
        }
    }
}
