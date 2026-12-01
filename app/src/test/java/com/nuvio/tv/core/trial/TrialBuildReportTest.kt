package com.nuvio.tv.core.trial

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TrialBuildReportTest {
    private val build = TrialBuildReport(107111, "1.0.0-beta.4-trial", 7)
    @Test fun legacyServerKeepsLegacySignedProtocol() {
        assertNull(TrialBuildReport.negotiate(JSONObject(), build))
        assertNull(TrialBuildReport.negotiate(JSONObject().put("build_metadata_version", 2), build))
        assertEquals("challenge\n123456", TrialBuildReport.message("challenge", "redeem", "123456", null))
        assertEquals("challenge\n", TrialBuildReport.message("challenge", "status", "", null))
    }
    @Test fun negotiatedReportBindsEveryFieldToBothSignedActions() {
        assertEquals(build, TrialBuildReport.negotiate(JSONObject().put("build_metadata_version", 1), build))
        assertEquals("challenge\n123456\nbuild:v1:107111:1.0.0-beta.4-trial:7",
            TrialBuildReport.message("challenge", "redeem", "123456", build))
        assertEquals("challenge\n\nbuild:v1:107111:1.0.0-beta.4-trial:7",
            TrialBuildReport.message("challenge", "status", "not-part-of-status-proof", build))
        val body = build.attach(JSONObject())
        assertEquals(2, body.getInt("proof_version"))
        assertEquals(107111, body.getJSONObject("app_build").getInt("version_code"))
        assertEquals(7, body.getJSONObject("app_build").getInt("build_number"))
    }
    @Test fun customDeadlineOptInIsExplicitAndBoundIntoBothSignedActions() {
        val challenge = JSONObject().put("build_metadata_version", 1).put("custom_deadline_version", 1)
        assertTrue(TrialBuildReport.negotiateCustomDeadlines(challenge, build))
        for (action in listOf("status", "redeem")) {
            val old = TrialBuildReport.message("challenge", action, "123456", build)
            val custom = TrialBuildReport.message("challenge", action, "123456", build, true)
            assertEquals(old + "\ncapabilities:v1:custom-deadline-v1", custom)
            assertNotEquals(old, custom)
        }
        val body = build.attach(JSONObject(), true)
        assertEquals(3, body.getInt("proof_version"))
        assertEquals("custom-deadline-v1", body.getJSONArray("trial_capabilities").getString(0))
        assertEquals(1, body.getJSONArray("trial_capabilities").length())
    }
    @Test fun signatureCannotBeReusedWithoutTheCustomOptIn() {
        val keys = java.security.KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val custom = TrialBuildReport.message("challenge", "status", "", build, true)
        val proof = java.security.Signature.getInstance("SHA256withECDSA").apply {
            initSign(keys.private); update(custom.toByteArray(Charsets.UTF_8))
        }.sign()
        fun valid(message: String) = java.security.Signature.getInstance("SHA256withECDSA").run {
            initVerify(keys.public); update(message.toByteArray(Charsets.UTF_8)); verify(proof)
        }
        assertTrue(valid(custom))
        assertFalse(valid(TrialBuildReport.message("challenge", "status", "", build)))
        assertFalse(valid(TrialBuildReport.message("other-challenge", "status", "", build, true)))
        assertFalse(valid(TrialBuildReport.message("challenge", "status", "", build.copy(versionCode = 107119), true)))
    }
    @Test fun missingOrUnsupportedCapabilityPreservesLegacyProtocol() {
        assertFalse(TrialBuildReport.negotiateCustomDeadlines(JSONObject(), build))
        assertFalse(TrialBuildReport.negotiateCustomDeadlines(JSONObject().put("custom_deadline_version", 2), build))
        assertFalse(TrialBuildReport.negotiateCustomDeadlines(JSONObject().put("custom_deadline_version", 1), null))
        assertFalse(TrialBuildReport.negotiateCustomDeadlines(JSONObject().put("custom_deadline_version", 1), build))
        assertFalse(TrialBuildReport.negotiateCustomDeadlines(JSONObject().put("custom_deadline_version", 1).put("build_metadata_version", 2), build))
        assertFalse(build.attach(JSONObject()).has("trial_capabilities"))
        assertEquals(2, build.attach(JSONObject()).getInt("proof_version"))
    }
    @Test(expected = IllegalArgumentException::class)
    fun customProofCannotOmitSignedBuildMetadata() {
        TrialBuildReport.message("challenge", "status", "", null, true)
    }
    @Test fun unnumberedBuildDoesNotGuessTheReleaseNumber() {
        val local = TrialBuildReport(107111, "local-trial")
        assertFalse(local.attach(JSONObject()).getJSONObject("app_build").has("build_number"))
        assertEquals("\nbuild:v1:107111:local-trial:", local.proofSuffix())
    }
}
