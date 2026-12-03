package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * The Doze whitelist card reads {@code cmd deviceidle whitelist}, whose lines carry a prefix, a
 * package name and a UID separated by commas. Only the package name is something a user can act on,
 * so the parser must extract exactly those and never mistake a UID for an application.
 *
 * <p>Whether the command could be read at all is a different question from whether the whitelist is
 * empty: a failed run is unavailable, a successful run with no output is an empty whitelist.
 *
 * <p>The parser is reached by reflection so a missing implementation fails as a test instead of as a
 * compilation error, which keeps the red step observable.
 */
public class DozeWhitelistParserTest {
    @Test
    public void neverOffersAnAlarmClockForBulkRemoval() {
        DozeWhitelistParser.Reading reading = DozeWhitelistParser.fromCommand(true,
                List.of("user,com.android.deskclock,10284", "user,com.example.manual,10285"));

        assertEquals(List.of("com.example.manual"), reading.bulkRemovalTargets(List.of()));
    }
    private static Object invoke(String name, Class<?>[] types, Object... args) {
        try {
            return Class.forName("nep.timeline.cfreezer.ui.page.DozeWhitelistParser")
                    .getMethod(name, types).invoke(null, args);
        } catch (ReflectiveOperationException missing) {
            throw new AssertionError("Doze whitelist parser not implemented", missing);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> extract(List<String> lines) {
        return (List<String>) invoke("extract", new Class<?>[]{List.class}, (Object) lines);
    }

    private static Object fromCommand(boolean success, List<String> lines) {
        return invoke("fromCommand", new Class<?>[]{boolean.class, List.class}, success, lines);
    }

    @SuppressWarnings("unchecked")
    private static List<String> commandPackages(boolean success, List<String> lines) throws Exception {
        Object result = fromCommand(success, lines);
        return (List<String>) result.getClass().getField("packages").get(result);
    }

    private static boolean commandAvailable(boolean success, List<String> lines) throws Exception {
        Object result = fromCommand(success, lines);
        return (boolean) result.getClass().getField("available").get(result);
    }

    private static boolean valid(String candidate) {
        return (boolean) invoke("isValidPackageName", new Class<?>[]{String.class}, candidate);
    }

    @Test public void dropsSystemExcidlePrefixAndKeepsThePackage() {
        assertEquals(List.of("com.android.providers.calendar"),
                extract(List.of("system-excidle,com.android.providers.calendar,10201")));
    }

    @Test public void discardsUidsAndUnknownPrefixes() {
        List<String> packages = extract(List.of("system,com.example.chat,10056"));
        assertEquals(List.of("com.example.chat"), packages);
        assertFalse(packages.contains("10056"));
        assertFalse(packages.contains("system"));
        // A line that is only a UID or a prefix names no application at all.
        assertTrue(extract(List.of("10201", "system-excidle", "user")).isEmpty());
    }

    @Test public void oneLineCanCarrySeveralEntries() {
        assertEquals(List.of("com.example.chat", "com.example.video", "com.example.music"),
                extract(List.of(
                        "system,com.example.chat,10056,user,com.example.video,10101",
                        "com.example.music,10202")));
    }

    @Test public void duplicatesCollapseInFirstSeenOrder() {
        assertEquals(List.of("com.example.chat", "com.example.video"),
                extract(List.of(
                        "com.example.chat,10056",
                        "system,com.example.video,10101,com.example.chat,10056")));
    }

    @Test public void bulkRemovalKeepsSystemEntriesAndNetworkWakeAppsAcrossUsers() {
        DozeWhitelistParser.Reading reading = DozeWhitelistParser.fromCommand(true, List.of(
                "system,com.example.platform,10056",
                "system-excidle,com.example.vendor,10101,user,com.example.chat,10102",
                "user,com.example.video,10103",
                "user,com.example.music,10104",
                "user,com.example.notes,10105",
                "user,com.example.video,10103",
                "user,com.example.invalid,unknown"));

        assertEquals(List.of("com.example.video", "com.example.notes"),
                reading.bulkRemovalTargets(List.of("com.example.chat#0", "com.example.music#10")));
        assertTrue(reading.packages.containsAll(List.of("com.example.platform", "com.example.chat")));
        assertEquals(List.of("com.example.chat", "com.example.video", "com.example.music", "com.example.notes"),
                reading.bulkRemovalTargets(null));
        assertTrue(DozeWhitelistParser.fromCommand(false, List.of("user,com.example.video,10103"))
                .bulkRemovalTargets(List.of()).isEmpty());
    }

    @Test public void failedCommandIsUnreadableButEmptyOutputIsAnEmptyWhitelist() throws Exception {
        assertFalse(commandAvailable(false, List.of("com.example.chat,10056")));
        assertTrue(commandPackages(false, List.of("com.example.chat,10056")).isEmpty());

        // "could not read" and "nothing is whitelisted" must stay different states.
        assertTrue(commandAvailable(true, List.of()));
        assertTrue(commandPackages(true, List.of()).isEmpty());
        assertTrue(commandAvailable(true, null));
        assertTrue(commandPackages(true, null).isEmpty());
    }

    @Test public void aPackageWithBothSystemAndUserEntriesIsNotARemovalTarget() {
        DozeWhitelistParser.Reading reading = DozeWhitelistParser.fromCommand(true, List.of(
                "system-excidle,com.example.platform,10056",
                "user,com.example.platform,10056",
                "user,com.example.manual,10100"));
        assertEquals(List.of("com.example.manual"), reading.bulkRemovalTargets(List.of()));
    }

    @Test public void onlyPackageShapedTokensAreAccepted() {
        assertTrue(valid("com.example.chat"));
        assertTrue(valid("com.example.app_2.pro"));
        assertTrue(valid("a.bc"));
        // The add field trims before validating so a trailing space is not a rejection reason.
        assertTrue(valid(" com.example.chat "));
        assertFalse(valid(null));
        assertFalse(valid(""));
        assertFalse(valid("   "));
        assertFalse(valid("com"));
        assertFalse(valid("10201"));
        assertFalse(valid("system-excidle"));
        assertFalse(valid(".com.example"));
        assertFalse(valid("com.example."));
        assertFalse(valid("com..example"));
        assertFalse(valid("com.example chat"));
        assertFalse(valid("com/example"));
        // Validation is what stands between typed text and a root shell command, so a token that
        // would append another command must never be accepted.
        assertFalse(valid("com.example.chat;rm -rf /"));
        assertFalse(valid("com.example.chat -x"));
    }
}
