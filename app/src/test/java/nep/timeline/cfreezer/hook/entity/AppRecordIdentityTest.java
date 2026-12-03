package nep.timeline.cfreezer.hook.entity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class AppRecordIdentityTest {
    private static final Gson GSON = new Gson();

    @Test
    public void equalApplicationRecordsHaveTheSameHashIdentity() {
        AppRecord first = appRecord("com.example.same", 10);
        AppRecord second = appRecord("com.example.same", 10);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());

        Set<AppRecord> identities = new HashSet<>();
        identities.add(first);
        assertTrue(identities.contains(second));
    }

    private static AppRecord appRecord(String packageName, int userId) {
        return GSON.fromJson(
                "{\"packageName\":\"" + packageName + "\",\"userId\":" + userId + "}",
                AppRecord.class
        );
    }
}
