package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * The ActivityManager process record renamed its application-thread field across releases:
 * {@code thread} (Android 11 and older) became {@code mThread} on Android 12, and Android 14
 * added {@code mOnewayThread}. Reading the legacy name directly made the pre-freeze trim a
 * silent no-op on the test device (the field lookup threw and the caller swallowed it), which
 * is why this resolver exists and is pinned here.
 */
public class ProcessThreadResolverTest {
    @Test
    public void resolvesModernThreadField() {
        Object thread = new Object();
        List<Object> candidates = ProcessThreadResolver.resolveCandidates(new ModernRecord(thread));

        assertEquals(1, candidates.size());
        assertSame(thread, candidates.get(0));
    }

    @Test
    public void resolvesLegacyThreadField() {
        Object thread = new Object();
        List<Object> candidates = ProcessThreadResolver.resolveCandidates(new LegacyRecord(thread));

        assertEquals(1, candidates.size());
        assertSame(thread, candidates.get(0));
    }

    @Test
    public void prefersModernFieldAndFallsBackToTheOther() {
        Object modern = new Object();
        Object oneway = new Object();
        List<Object> candidates = ProcessThreadResolver.resolveCandidates(
                new ModernWithOneway(modern, oneway));

        assertEquals(2, candidates.size());
        assertSame("mThread is the call preference on its generation", modern, candidates.get(0));
        assertSame(oneway, candidates.get(1));
    }

    @Test
    public void missingAndNullSourcesYieldNoCandidates() {
        assertTrue(ProcessThreadResolver.resolveCandidates(null).isEmpty());
        assertTrue(ProcessThreadResolver.resolveCandidates(new Object()).isEmpty());
        assertTrue(ProcessThreadResolver.resolveCandidates(new ModernRecord(null)).isEmpty());
    }

    private static final class ModernRecord {
        @SuppressWarnings("unused")
        private final Object mThread;

        private ModernRecord(Object thread) {
            this.mThread = thread;
        }
    }

    private static final class LegacyRecord {
        @SuppressWarnings("unused")
        private final Object thread;

        private LegacyRecord(Object thread) {
            this.thread = thread;
        }
    }

    private static final class ModernWithOneway {
        @SuppressWarnings("unused")
        private final Object mThread;
        @SuppressWarnings("unused")
        private final Object mOnewayThread;

        private ModernWithOneway(Object thread, Object onewayThread) {
            this.mThread = thread;
            this.mOnewayThread = onewayThread;
        }
    }
}
