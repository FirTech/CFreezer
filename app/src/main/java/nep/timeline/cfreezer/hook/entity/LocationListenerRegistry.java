package nep.timeline.cfreezer.hook.entity;

import android.os.IBinder;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class LocationListenerRegistry {
    private final Object lock = new Object();
    private final Set<IBinder> listeners = ConcurrentHashMap.newKeySet();
    private final Set<IBinder> listenerView = Collections.unmodifiableSet(listeners);
    private final Map<IBinder, Registration> registrations = new HashMap<>();

    public boolean register(IBinder binder, Runnable onDeath) {
        if (binder == null || onDeath == null)
            return false;

        Registration registration = new Registration(binder, onDeath);
        synchronized (lock) {
            if (registrations.containsKey(binder))
                return false;
            registrations.put(binder, registration);
            listeners.add(binder);
        }

        try {
            binder.linkToDeath(registration, 0);
        } catch (RemoteException | RuntimeException ignored) {
            removeIfCurrent(registration);
            return false;
        }

        synchronized (lock) {
            if (registrations.get(binder) == registration)
                return true;
        }
        safeUnlink(registration);
        return false;
    }

    public boolean unregister(IBinder binder) {
        if (binder == null)
            return false;

        Registration registration;
        synchronized (lock) {
            registration = registrations.remove(binder);
            if (registration == null)
                return false;
            listeners.remove(binder);
        }
        safeUnlink(registration);
        return true;
    }

    public void clear() {
        List<Registration> staleRegistrations;
        synchronized (lock) {
            if (registrations.isEmpty()) {
                listeners.clear();
                return;
            }
            staleRegistrations = new ArrayList<>(registrations.values());
            registrations.clear();
            listeners.clear();
        }
        for (Registration registration : staleRegistrations)
            safeUnlink(registration);
    }

    public Set<IBinder> listeners() {
        return listenerView;
    }

    private boolean removeIfCurrent(Registration registration) {
        synchronized (lock) {
            if (!registrations.remove(registration.binder, registration))
                return false;
            listeners.remove(registration.binder);
            return true;
        }
    }

    private static void safeUnlink(Registration registration) {
        try {
            registration.binder.unlinkToDeath(registration, 0);
        } catch (RuntimeException ignored) {
        }
    }

    private final class Registration implements IBinder.DeathRecipient {
        private final IBinder binder;
        private final Runnable onDeath;

        private Registration(IBinder binder, Runnable onDeath) {
            this.binder = binder;
            this.onDeath = onDeath;
        }

        @Override
        public void binderDied() {
            if (removeIfCurrent(this))
                onDeath.run();
        }
    }
}
