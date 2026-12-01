package com.nuvio.tv.core.trial

import org.junit.Assert.*
import org.junit.Test

class TrialSubtitlePolicyTest {
    @Test fun ordinaryOffAndForcedOnIsAnIndependentTrialMode() {
        assertTrue(TrialSubtitlePolicy.forcedOnlyWhenOff(true, "none", true))
        assertTrue(TrialSubtitlePolicy.forcedOnlyWhenOff(true, "NONE", true))
        assertFalse(TrialSubtitlePolicy.forcedOnlyWhenOff(true, "none", false))
        assertFalse(TrialSubtitlePolicy.forcedOnlyWhenOff(false, "none", true))
    }
    @Test fun explicitLanguageSelectionRetainsItsExistingSelectionRules() {
        assertFalse(TrialSubtitlePolicy.forcedOnlyWhenOff(true, "en", true))
        assertFalse(TrialSubtitlePolicy.forcedOnlyWhenOff(true, "fr", true))
    }
    @Test fun fullOrMissingTracksCannotBePreservedAsForced() {
        assertFalse(TrialSubtitlePolicy.keepSelectedForced(true, "none", true, false))
        assertTrue(TrialSubtitlePolicy.keepSelectedForced(true, "none", true, true))
        assertFalse(TrialSubtitlePolicy.keepSelectedForced(true, "none", false, true))
        assertFalse(TrialSubtitlePolicy.keepSelectedForced(false, "none", true, true))
    }
    @Test fun allTrialProvidersReceiveNeutralNamesAndRetainCacheIndicator() {
        assertEquals("⚡ epiSLATE | 1", TrialStreamLabel.format("⚡ Midnight 1080p", 1))
        assertEquals("⚡ epiSLATE | 2", TrialStreamLabel.format("⚡ ElfHosted 4K", 2))
        assertEquals("epiSLATE | 1", TrialStreamLabel.format("Provider full name", 1))
    }
    @Test fun eachFilteredGroupCanStartItsOwnVisibleNumbering() {
        for (provider in listOf("1080p", "4K")) {
            assertEquals(listOf("⚡ epiSLATE | 1", "⚡ epiSLATE | 2"),
                (1..2).map { TrialStreamLabel.format("⚡ $provider", it) })
        }
    }
}
