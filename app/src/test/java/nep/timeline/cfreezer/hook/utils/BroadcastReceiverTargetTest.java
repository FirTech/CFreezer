package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * API 35 BroadcastSkipPolicy.shouldSkipMessage(BroadcastRecord, Object) dispatches on
 * `instance-of BroadcastFilter` and otherwise casts the receiver to ResolveInfo. A manifest
 * receiver is therefore a ResolveInfo carrying only activityInfo.applicationInfo — the
 * receiverList shape the hook used to require does not exist there at all. Without the second
 * shape every manifest broadcast to a frozen process is still dispatched, times out, and ends as
 * a "bg anr" kill (observed: dev.tombstone.intentprobe, 4 broadcast-timeout ANRs).
 */
public class BroadcastReceiverTargetTest {
    @Test
    public void resolvesRegisteredReceiverAppThroughReceiverList() {
        FakeBroadcastFilter filter = new FakeBroadcastFilter();

        assertEquals(filter.receiverList.app, BroadcastReceiverTarget.registeredReceiverApp(filter));
    }

    @Test
    public void resolvesManifestReceiverIdentityThroughActivityInfo() {
        FakeResolveInfo resolveInfo = new FakeResolveInfo();

        BroadcastReceiverTarget.Identity identity =
                BroadcastReceiverTarget.manifestReceiverIdentity(resolveInfo);

        assertNotNull(identity);
        assertEquals("dev.tombstone.intentprobe", identity.packageName);
        assertEquals(10020, identity.uid);
    }

    @Test
    public void resolveInfoIsNotMistakenForARegisteredReceiver() {
        assertNull(BroadcastReceiverTarget.registeredReceiverApp(new FakeResolveInfo()));
    }

    @Test
    public void broadcastFilterIsNotMistakenForAManifestReceiver() {
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(new FakeBroadcastFilter()));
    }

    @Test
    public void missingApplicationInfoYieldsNoIdentity() {
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(new NullApplicationInfoResolveInfo()));
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(new NullActivityInfoResolveInfo()));
    }

    @Test
    public void unknownReceiverShapesAreRejectedWithoutThrowing() {
        assertNull(BroadcastReceiverTarget.registeredReceiverApp(null));
        assertNull(BroadcastReceiverTarget.registeredReceiverApp(new Object()));
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(null));
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(new Object()));
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(new ReceiverListWithoutApp()));
    }

    @Test
    public void missingPackageNameOrUidYieldsNoIdentity() {
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(new NamelessResolveInfo()));
        assertNull(BroadcastReceiverTarget.manifestReceiverIdentity(new ZeroUidResolveInfo()));
    }

    private static final class FakeBroadcastFilter {
        final FakeReceiverList receiverList = new FakeReceiverList();
    }

    private static final class FakeReceiverList {
        final Object app = new Object();
    }

    private static final class FakeResolveInfo {
        final FakeActivityInfo activityInfo = new FakeActivityInfo();
    }

    private static final class FakeActivityInfo {
        final FakeApplicationInfo applicationInfo = new FakeApplicationInfo();
    }

    private static final class FakeApplicationInfo {
        final String packageName = "dev.tombstone.intentprobe";
        final int uid = 10020;
    }

    private static final class NullActivityInfoResolveInfo {
        final FakeActivityInfo activityInfo = null;
    }

    private static final class NullApplicationInfoResolveInfo {
        final FakeActivityInfo activityInfo = new FakeActivityInfo();

        private static final class FakeActivityInfo {
            final Object applicationInfo = null;
        }
    }

    private static final class NamelessResolveInfo {
        final NamelessActivityInfo activityInfo = new NamelessActivityInfo();

        private static final class NamelessActivityInfo {
            final NamelessApplicationInfo applicationInfo = new NamelessApplicationInfo();
        }

        private static final class NamelessApplicationInfo {
            final String packageName = null;
            final int uid = 10123;
        }
    }

    private static final class ZeroUidResolveInfo {
        final ZeroUidActivityInfo activityInfo = new ZeroUidActivityInfo();

        private static final class ZeroUidActivityInfo {
            final ZeroUidApplicationInfo applicationInfo = new ZeroUidApplicationInfo();
        }

        private static final class ZeroUidApplicationInfo {
            final String packageName = "dev.tombstone.intentprobe";
            final int uid = 0;
        }
    }

    private static final class ReceiverListWithoutApp {
        final List<Object> receiverList = new ArrayList<>();
    }
}
