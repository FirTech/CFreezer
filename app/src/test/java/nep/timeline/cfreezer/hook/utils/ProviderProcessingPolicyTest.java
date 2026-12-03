package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ProviderProcessingPolicyTest {
    @Test
    public void handlesGeneralProviderModes() {
        assertFalse(ProviderProcessingPolicy.shouldBlock(0, false));
        assertTrue(ProviderProcessingPolicy.shouldBlock(1, false));
        assertTrue(ProviderProcessingPolicy.shouldUnfreeze(2, false));
        assertFalse(ProviderProcessingPolicy.shouldUnfreeze(1, false));
    }

    @Test
    public void documentOnlyModesRequireDocumentProvider() {
        assertFalse(ProviderProcessingPolicy.shouldBlock(3, false));
        assertTrue(ProviderProcessingPolicy.shouldBlock(3, true));
        assertFalse(ProviderProcessingPolicy.shouldUnfreeze(4, false));
        assertTrue(ProviderProcessingPolicy.shouldUnfreeze(4, true));
    }

    @Test
    public void detectsDocumentProvidersFromExplicitNames() {
        assertTrue(ProviderProcessingPolicy.isDocumentProvider("com.example.documents", null));
        assertTrue(ProviderProcessingPolicy.isDocumentProvider("com.example.files", "com.example.MyDocumentsProvider"));
        assertFalse(ProviderProcessingPolicy.isDocumentProvider("com.example.files", "com.example.FileProvider"));
    }

    @Test
    public void providerBlockingRequiresFrozenState() {
        assertFalse(ProviderProcessingPolicy.shouldBlockFrozenProvider(1, false, false));
        assertTrue(ProviderProcessingPolicy.shouldBlockFrozenProvider(1, false, true));
    }

    @Test
    public void miSoundHealthRuleMatchesOnlyTheObservedCallerOwnerAndAuthority() {
        assertTrue(ProviderProcessingPolicy.isMiSoundHealthQuery(
                "com.miui.misound", "com.mi.health", "com.mi.health.provider.main"));
        assertFalse(ProviderProcessingPolicy.isMiSoundHealthQuery(
                "com.milink.service", "com.mi.health", "com.mi.health.provider.main"));
        assertFalse(ProviderProcessingPolicy.isMiSoundHealthQuery(
                "com.miui.misound", "com.example.player", "com.mi.health.provider.main"));
        assertFalse(ProviderProcessingPolicy.isMiSoundHealthQuery(
                "com.miui.misound", "com.mi.health", "com.mi.health.imagepickerprovider"));
    }
}
