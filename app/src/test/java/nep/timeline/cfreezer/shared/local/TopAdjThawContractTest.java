package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The platform's OOM adjuster is the only callback that runs for every procstate change, including
 * the ones no activity event reports: a task brought forward from recents, a cold-start attach, a
 * notification launch. P3 turns that callback into the reactive thaw, so a freeze we applied by
 * mistake is undone within milliseconds instead of waiting for the 30-second verification pass.
 *
 * <p>The chain is three single-line wirings that are easy to lose: the hook must call the check
 * before its own early return, the message must exist, and the handler must route it to the thaw.
 */
public class TopAdjThawContractTest {
    private static final String HOOK =
            "app/src/main/java/nep/timeline/cfreezer/hook/hooks/android/oom/OomAdjustmentHook.java";
    private static final String HANDLER =
            "app/src/main/java/nep/timeline/cfreezer/hook/threads/CFreezerHandler.java";
    private static final String MESSAGE_HANDLER =
            "app/src/main/java/nep/timeline/cfreezer/hook/threads/CFreezerMessageHandler.java";
    private static final String SERVICE =
            "app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java";

    @Test
    public void theOomHookChecksPromotionsBeforeItsOwnEarlyReturn() throws IOException {
        String source = normalize(readSource(HOOK));

        int check = source.indexOf("thawIfPromotedToTop(param.args)");
        int earlyReturn = check < 0 ? -1 : source.indexOf("shouldComputeOom()", check);
        assertTrue("the promotion check must be wired into the after-hook", check >= 0);
        assertTrue("it must run even when the optional OOM feature is off (the default)",
                earlyReturn > check);
        assertTrue("the set lookup must come first so the hot path stays cheap",
                source.contains("if(!FrozenUidIndex.isEmpty()){"));
        assertTrue("the check must be gated on the screen being on", source.contains("ScreenOffForegroundPolicy.isScreenOn()"));
    }

    @Test
    public void thePromotionIsPostedToTheFreezerQueueInsteadOfThawingInline() throws IOException {
        String hook = normalize(readSource(HOOK));
        String handler = normalize(readSource(HANDLER));
        String messageHandler = normalize(readSource(MESSAGE_HANDLER));

        assertTrue("the hook must post, never touch a cgroup",
                hook.contains("CFreezerHandler.sendTopAdjThawMessage(uid)"));
        assertTrue("the promotion must be allowed to settle before it is acted on",
                handler.contains("sendMessageDelayed("));
        assertTrue("the message must exist", handler.contains("MSG_TOP_ADJ_THAW=8"));
        assertTrue("the handler must route it to the thaw",
                messageHandler.contains("thawUidIfFrozen("));
    }

    @Test
    public void theThawOnlyTouchesRecordsThatAreFrozenInEitherSource() throws IOException {
        String body = methodBody(normalize(readSource(SERVICE)),
                "publicstaticvoidthawUidIfFrozen(intuid){");

        assertTrue("records of the promoted uid are resolved on the freezer thread",
                body.contains("AppService.getByUid(uid)"));
        // The ledger forgets a freeze as soon as the last tracked process dies while the uid cgroup
        // stays frozen; gating on the ledger alone skipped exactly the record that needed the thaw.
        assertTrue("a record that neither the ledger nor the kernel holds frozen must be left alone",
                body.contains("!isFrozenNow(appRecord)"));
        assertTrue("the ledger must not be the only source for this gate",
                !body.contains("!appRecord.isFrozen()"));
        assertTrue("the thaw must be the normal path so the ledger and counters stay honest",
                body.contains("thaw(appRecord,UnfreezeTicket.KernelThawSource.TOP_ADJ_CORRECTION)"));
        assertTrue("the promotion must be re-checked after it settles, or a task-switch sample "
                        + "leaves the application unfrozen for hours",
                body.contains("!isForegroundNow(appRecord)"));
        assertTrue("the thaw must arrange the next freeze evaluation itself: no resumed event "
                        + "follows this path, so nothing else would ever ask again",
                body.contains("CFreezerHandler.sendFreezeMessage("));
    }

    private static String methodBody(String source, String normalizedSignature) {
        int start = source.indexOf(normalizedSignature);
        assertTrue("method not found: " + normalizedSignature, start >= 0);
        int open = start + normalizedSignature.length() - 1;
        int close = matchingBrace(source, open);
        assertTrue("method body not delimited: " + normalizedSignature, close > open);
        return source.substring(open + 1, close);
    }

    private static int matchingBrace(String source, int open) {
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String normalize(String source) {
        return source.replaceAll("//[^\\n]*", "")
                .replace(" ", "")
                .replace("\n", "")
                .replace("\r", "")
                .replace("\t", "");
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
