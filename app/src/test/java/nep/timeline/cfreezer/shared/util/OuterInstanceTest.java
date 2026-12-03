package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class OuterInstanceTest {
    @Test
    public void resolvesTheEnclosingInstanceOfAnInnerClass() {
        Host host = new Host();
        Host.Inner inner = host.new Inner();

        assertSame(host, OuterInstance.of(inner));
    }

    @Test
    public void returnsNullForAStaticNestedClass() {
        assertNull(OuterInstance.of(new Host.Nested()));
    }

    @Test
    public void returnsNullForNull() {
        assertNull(OuterInstance.of(null));
    }

    @Test
    public void findsFieldsOnSuperclasses() {
        assertNotNull(OuterInstance.declaredField(Child.class, "inherited"));
        assertNull(OuterInstance.declaredField(Child.class, "missing"));
        assertNull(OuterInstance.declaredField(null, "inherited"));
    }

    private static final class Host {
        private String state = "state";

        private final class Inner {
            private String state() {
                return state;
            }
        }

        private static final class Nested {
        }
    }

    private static class Parent {
        @SuppressWarnings("unused")
        private int inherited;
    }

    private static final class Child extends Parent {
    }
}
