package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NetworkManagementServiceTest {
    @Test
    public void createsUidRangeParcelWithIntConstructorWhenAvailable() throws Exception {
        Object parcel = NetworkManagementService.newUidRangeParcel(ConstructorUidRangeParcel.class, 10045);

        ConstructorUidRangeParcel typed = (ConstructorUidRangeParcel) parcel;
        assertEquals(10045, typed.start);
        assertEquals(10045, typed.stop);
        assertTrue(typed.constructorUsed);
    }

    @Test
    public void createsUidRangeParcelWithFieldsWhenConstructorIsMissing() throws Exception {
        Object parcel = NetworkManagementService.newUidRangeParcel(FieldUidRangeParcel.class, 10045);

        FieldUidRangeParcel typed = (FieldUidRangeParcel) parcel;
        assertEquals(10045, typed.start);
        assertEquals(10045, typed.stop);
    }

    @Test
    public void unsupportedOperationDisablesSocketDestroyEvenWhenWrapped() {
        Throwable wrapped = new RuntimeException(new UnsupportedOperationException());

        assertTrue(NetworkManagementService.isPermanentUnsupported(wrapped));
        assertEquals("UnsupportedOperationException", NetworkManagementService.throwableSummary(wrapped));
    }

    public static final class ConstructorUidRangeParcel {
        public int start;
        public int stop;
        public boolean constructorUsed;

        public ConstructorUidRangeParcel(int start, int stop) {
            this.start = start;
            this.stop = stop;
            this.constructorUsed = true;
        }
    }

    public static final class FieldUidRangeParcel {
        public int start;
        public int stop;

        public FieldUidRangeParcel() {
        }
    }
}
