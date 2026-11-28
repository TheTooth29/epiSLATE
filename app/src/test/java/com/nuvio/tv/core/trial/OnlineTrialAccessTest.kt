package com.nuvio.tv.core.trial

import android.content.Context
import android.content.SharedPreferences
import io.mockk.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OnlineTrialAccessTest {
    private var redeemed = false
    private var elapsed = 100L
    private var available = true
    private var status = "active"
    private val start = 1_000_000L
    private var duration = TrialPolicy.DURATION_MS
    private var serverNow = start
    private var customNegotiated = false
    private var customMarker: String? = null
    private var replyOverride: ((JSONObject) -> Unit)? = null
    private val context = mockk<Context>()
    private val prefs = mockk<SharedPreferences>()
    init {
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { prefs.getBoolean("redeemed", false) } answers { redeemed }
        val editor = mockk<SharedPreferences.Editor>()
        every { prefs.edit() } returns editor
        every { editor.putBoolean("redeemed", true) } answers { redeemed = true; editor }
        every { editor.commit() } returns true
    }
    private fun access() = OnlineTrialAccess(context, { elapsed }) { _, _ ->
        if (!available) throw java.io.IOException()
        TrialServerReply(JSONObject().put("activated_at", start / 1000)
            .put("expires_at", (start + duration) / 1000)
            .put("server_time", serverNow / 1000).put("status", status).apply {
                customMarker?.let { put("deadline_policy", it) }
                replyOverride?.invoke(this)
            }, customNegotiated)
    }
    @Test fun startsOnlyAfterOnlineRedemptionAndRequiresRevalidationAfterRestart() {
        val access = access()
        assertEquals(TrialStatus.NEEDS_CODE, access.snapshot().status)
        assertEquals(RedemptionResult.ACTIVATED, access.redeem("123456"))
        assertEquals(TrialPolicy.DURATION_MS, access.snapshot().remainingMs)
        elapsed += 10_000
        assertEquals(TrialPolicy.DURATION_MS - 10_000, access.snapshot().remainingMs)
        assertEquals(TrialStatus.CONNECTION_REQUIRED, access().snapshot().status)
    }
    @Test fun legacyServerDeadlineIsNotExtendedOnUpgrade() {
        duration = TrialPolicy.LEGACY_DURATION_MS
        val access = access()
        assertEquals(RedemptionResult.ACTIVATED, access.redeem("123456"))
        assertEquals(start + duration, access.snapshot().expiresAt)
        elapsed += 10_000
        assertEquals(duration - 10_000, access.snapshot().remainingMs)
    }
    @Test fun authenticatedExtensionRecoversExpiredTrialAndAfterRestart() {
        duration = TrialPolicy.LEGACY_DURATION_MS
        val oldSession = access()
        assertEquals(RedemptionResult.ACTIVATED, oldSession.redeem("123456"))
        serverNow = start + duration
        elapsed += 51_000
        oldSession.refresh()
        assertEquals(TrialStatus.EXPIRED, oldSession.snapshot().status)
        duration = TrialPolicy.DURATION_MS
        elapsed += 51_000
        oldSession.refresh()
        assertEquals(TrialStatus.ACTIVE, oldSession.snapshot().status)
        assertEquals(start + duration, oldSession.snapshot().expiresAt)
        val updatedSession = access()
        assertEquals(TrialStatus.CONNECTION_REQUIRED, updatedSession.snapshot().status)
        updatedSession.refresh()
        assertEquals(TrialStatus.ACTIVE, updatedSession.snapshot().status)
        assertEquals(start + duration, updatedSession.snapshot().expiresAt)
        assertTrue(redeemed)
    }
    @Test fun customDeadlineRestoresExpiredInstallationAndSurvivesRestartWithoutNewCodeOrWrites() {
        duration = TrialPolicy.LEGACY_DURATION_MS
        val access = access()
        assertEquals(RedemptionResult.ACTIVATED, access.redeem("123456"))
        serverNow = start + duration
        elapsed += 51_000
        access.refresh()
        assertEquals(TrialStatus.EXPIRED, access.snapshot().status)
        duration = 9L * 24 * 60 * 60 * 1000 + 3_600_000
        customNegotiated = true; customMarker = "custom-v1"
        clearMocks(prefs, answers = false)
        elapsed += 51_000
        access.refresh()
        assertEquals(TrialStatus.ACTIVE, access.snapshot().status)
        assertEquals(start + duration, access.snapshot().expiresAt)
        assertEquals(duration - TrialPolicy.LEGACY_DURATION_MS, access.snapshot().remainingMs)
        val restarted = access()
        restarted.refresh()
        assertEquals(TrialStatus.ACTIVE, restarted.snapshot().status)
        assertEquals(start + duration, restarted.snapshot().expiresAt)
        assertTrue(redeemed)
        verify(exactly = 0) { prefs.edit() }
    }
    @Test fun customDeadlineRequiresBothCurrentNegotiationAndExactServerMarker() {
        duration = 9L * 24 * 60 * 60 * 1000
        for ((negotiated, marker) in listOf(false to "custom-v1", true to null, true to "custom-v2")) {
            redeemed = false; customNegotiated = negotiated; customMarker = marker
            val access = access()
            assertEquals(RedemptionResult.NETWORK_ERROR, access.redeem("123456"))
            assertEquals(TrialStatus.NEEDS_CODE, access.snapshot().status)
            assertFalse(redeemed)
        }
    }
    @Test fun customOptInCannotLeakAcrossSubsequentLegacyRequests() {
        duration = 9L * 24 * 60 * 60 * 1000
        customNegotiated = true; customMarker = "custom-v1"
        val access = access(); access.redeem("123456")
        customNegotiated = false
        elapsed += 51_000; access.refresh()
        assertEquals(TrialStatus.CONNECTION_REQUIRED, access.snapshot().status)
        duration = TrialPolicy.DURATION_MS; customMarker = null
        elapsed += 51_000; access.refresh()
        assertEquals(TrialStatus.ACTIVE, access.snapshot().status)
    }
    @Test fun malformedCustomTimestampsNeverUnlockOrWriteActivation() {
        duration = 9L * 24 * 60 * 60 * 1000
        customNegotiated = true; customMarker = "custom-v1"
        for ((field, value) in listOf(
            "expires_at" to Long.MAX_VALUE, "expires_at" to -1L,
            "expires_at" to start / 1000, "expires_at" to start / 1000 - 1,
            "expires_at" to "123456789", "expires_at" to 1234.5,
            "activated_at" to 0L, "activated_at" to Long.MAX_VALUE,
            "server_time" to start / 1000 - 1, "server_time" to Long.MAX_VALUE,
            "server_time" to "1000", "status" to "unknown"
        )) {
            redeemed = false
            replyOverride = { it.put(field, value) }
            val access = access()
            assertEquals("$field=$value", RedemptionResult.NETWORK_ERROR, access.redeem("123456"))
            assertFalse(redeemed)
        }
    }
    @Test fun customDeadlineNeverOverridesRevocationOrActualExpiration() {
        duration = 9L * 24 * 60 * 60 * 1000
        customNegotiated = true; customMarker = "custom-v1"
        val access = access(); access.redeem("123456")
        elapsed += 51_000; status = "revoked"; access.refresh()
        assertEquals(TrialStatus.EXPIRED, access.snapshot().status)
        elapsed += 51_000; status = "active"; serverNow = start + duration; access.refresh()
        assertEquals(TrialStatus.EXPIRED, access.snapshot().status)
        assertEquals(0L, access.snapshot().remainingMs)
    }
    @Test fun unavailableNetworkBlocksNewSessionsWithoutReportingExpiration() {
        val access = access(); access.redeem("123456")
        elapsed += 61_000; available = false; access.refresh()
        assertEquals(TrialStatus.CONNECTION_REQUIRED, access.snapshot().status)
    }
    @Test fun serverRevocationDisablesAccess() {
        val access = access(); access.redeem("123456")
        elapsed += 51_000; status = "revoked"; access.refresh()
        assertEquals(TrialStatus.EXPIRED, access.snapshot().status)
    }
    @Test fun malformedCodeDoesNotCallServerOrStartTrial() {
        available = false
        assertEquals(RedemptionResult.INVALID_CODE, access().redeem("123"))
        assertFalse(redeemed)
    }
    @Test fun revokedInvitationHasDistinctResultWithoutStartingTrial() {
        val access = OnlineTrialAccess(context, { elapsed }) { _, _ ->
            throw OnlineTrialAccess.TrialRequestFailure.fromResponse(403, "{\"error\":\"invitation_revoked\"}")
        }
        assertEquals(RedemptionResult.REVOKED_CODE, access.redeem("123456"))
        assertFalse(redeemed)
        assertEquals(TrialStatus.NEEDS_CODE, access.snapshot().status)
    }
    @Test fun legacyMalformedAndUnrelatedErrorsKeepTheirOriginalClassification() {
        val cases = listOf(
            Triple(403, "{\"error\":\"activation_not_available\"}", RedemptionResult.INVALID_CODE),
            Triple(403, "not JSON", RedemptionResult.INVALID_CODE),
            Triple(403, null, RedemptionResult.INVALID_CODE),
            Triple(400, "{\"error\":\"invitation_revoked\"}", RedemptionResult.INVALID_CODE),
            Triple(429, "{\"error\":\"invitation_revoked\"}", RedemptionResult.RATE_LIMITED),
            Triple(503, "{\"error\":\"invitation_revoked\"}", RedemptionResult.NETWORK_ERROR)
        )
        for ((status, body, expected) in cases) {
            val access = OnlineTrialAccess(context, { elapsed }) { _, _ ->
                throw OnlineTrialAccess.TrialRequestFailure.fromResponse(status, body)
            }
            assertEquals(expected, access.redeem("123456"))
            assertFalse(redeemed)
        }
    }
}
