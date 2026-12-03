package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The dashboard used to decide "工作中" from the presence of a Data binder. The manager registers
 * its own local binders ({@code LocalBinderRegistry}), so that check was always true — with the
 * module deactivated in LSPosed the card still claimed the core was running, while the Xposed row
 * next to it said 未激活.
 *
 * <p>The wiring needs a live app process, so it is pinned here by source inspection, in the same
 * style as the other UI contracts.
 */
public class CoreActivationWiringTest {
    @Test
    public void theStatusCardFollowsTheHookNotTheBinder() throws IOException {
        String infoPage = normalize(read("app/src/main/java/nep/timeline/cfreezer/ui/page/InfoPage.kt"));

        assertTrue("the status card must be driven by the activation flag",
                infoPage.contains("working=coreActive"));
        assertFalse("a local binder must never mean the core is working",
                infoPage.contains("working=dataBinder!=null"));
        assertTrue("the not-active banner must follow the same flag",
                infoPage.contains("if(coreActive==false){item(key=\"notActive\""));
        assertTrue("activation must be re-evaluated while the page is open",
                infoPage.contains("CoreActivation.isActive(appContext)"));
    }

    @Test
    public void theDozeCardAdmitsWhenItsNumbersAreStale() throws IOException {
        String cards = normalize(read("app/src/main/java/nep/timeline/cfreezer/ui/page/HomeDashboardCards.kt"));

        assertTrue("the Doze card must mark a snapshot it cannot refresh",
                cards.contains("valcoreStopped=coreActive==false"));
        assertTrue("the warning depends on the core state",
                cards.contains("if(coreStopped){CardEmptyHint("));
        assertTrue("and say so", cards.contains("R.string.dashboard_core_stopped"));
    }

    private static String normalize(String source) {
        return source.replaceAll("//[^\\n]*", "")
                .replace(" ", "")
                .replace("\n", "")
                .replace("\r", "")
                .replace("\t", "");
    }

    private static String read(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(relativePath);
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
