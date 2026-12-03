package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class TaskRemovalPolicyTest {
    @Test
    public void resolvesPackageFromRealActivity() {
        TaskWithRealActivity task = new TaskWithRealActivity();

        assertEquals("com.example.app", TaskRemovalPolicy.packageNameFromTask(task));
    }

    @Test
    public void resolvesPackageFromIntentComponent() {
        TaskWithIntent task = new TaskWithIntent();

        assertEquals("com.example.intent", TaskRemovalPolicy.packageNameFromTask(task));
    }

    @Test
    public void missingPackageDoesNotCrash() {
        assertNull(TaskRemovalPolicy.packageNameFromTask(null));
        assertNull(TaskRemovalPolicy.packageNameFromTask(new Object()));
    }

    private static final class TaskWithRealActivity {
        @SuppressWarnings("unused")
        private final TestComponent realActivity = new TestComponent("com.example.app");
    }

    private static final class TaskWithIntent {
        @SuppressWarnings("unused")
        private final TestIntent intent = new TestIntent(new TestComponent("com.example.intent"));
    }

    private static final class TestIntent {
        private final TestComponent component;

        private TestIntent(TestComponent component) {
            this.component = component;
        }

        @SuppressWarnings("unused")
        private TestComponent getComponent() {
            return component;
        }
    }

    private static final class TestComponent {
        private final String packageName;

        private TestComponent(String packageName) {
            this.packageName = packageName;
        }

        @SuppressWarnings("unused")
        private String getPackageName() {
            return packageName;
        }
    }
}
