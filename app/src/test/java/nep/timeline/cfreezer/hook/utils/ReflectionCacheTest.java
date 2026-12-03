package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.Test;

/**
 * The exemption probes (overlay UI, foreground service, active broadcast receivers) run on every
 * freeze attempt and every state-change notification. Each miss used to walk the class
 * hierarchy through {@code getDeclaredMethod}/{@code getDeclaredField} on every call; the
 * shapes are fixed per platform build, so the first resolution and the first miss are cached.
 * These tests pin the semantics the probes rely on: hierarchy walk, identity stability, and
 * cached misses.
 */
public class ReflectionCacheTest {
    @Test
    public void findsMethodWalkingTheSuperclassHierarchy() {
        Method method = ReflectionCache.findMethod(Child.class, "inherited");
        assertNotNull(method);
        assertSame(method, ReflectionCache.findMethod(Child.class, "inherited"));
    }

    @Test
    public void findsFieldOnTheClassItself() {
        Field field = ReflectionCache.findField(Child.class, "own");
        assertNotNull(field);
        assertSame(field, ReflectionCache.findField(Child.class, "own"));
    }

    @Test
    public void missingNamesAreCachedAsMisses() {
        assertNull(ReflectionCache.findMethod(Child.class, "definitelyMissingMethod"));
        assertNull(ReflectionCache.findMethod(Child.class, "definitelyMissingMethod"));
        assertNull(ReflectionCache.findField(Child.class, "definitelyMissingField"));
        assertNull(ReflectionCache.findField(Child.class, "definitelyMissingField"));
    }

    @Test
    public void nullInputsAreSafe() {
        assertNull(ReflectionCache.findMethod(null, "x"));
        assertNull(ReflectionCache.findMethod(Child.class, null));
        assertNull(ReflectionCache.findField(null, "x"));
        assertNull(ReflectionCache.findField(Child.class, null));
    }

    @SuppressWarnings("unused")
    private static class Parent {
        private void inherited() {
        }
    }

    @SuppressWarnings("unused")
    private static class Child extends Parent {
        private boolean own;
    }
}
