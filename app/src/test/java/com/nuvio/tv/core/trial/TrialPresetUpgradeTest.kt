package com.nuvio.tv.core.trial

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import com.nuvio.tv.data.local.*
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.core.network.NetworkResult
import io.mockk.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TrialPresetUpgradeTest {
    private class Setup(val enableSubtitle: Boolean = false, val enableProviders: Boolean = false) {
        val context = mockk<Context>(relaxed = true)
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        val markers = mutableMapOf<String, Boolean>()
        val profiles = mockk<ProfileDataStore>(relaxed = true)
        val collections = mockk<CollectionsDataStore>(relaxed = true)
        val addons = mockk<AddonRepository>(relaxed = true)
        val addonPrefs = mockk<AddonPreferences>(relaxed = true)
        val playerSettings = mockk<PlayerSettingsDataStore>(relaxed = true)
        val installed = mutableListOf("https://metadata.example/config", "https://1080.example/config")
        val names = mutableMapOf<String, String>()
        val preset by lazy {
            TrialPreset(context, profiles, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                collections, addons, mockk(relaxed = true), mockk(relaxed = true), addonPrefs,
                mockk(relaxed = true), mockk(relaxed = true), playerSettings)
        }
        init {
            val assets = mockk<AssetManager>()
            every { context.assets } returns assets
            every { assets.open("trial-preset.json") } answers {
                """{"streamProvidersRevision":"2026-12-01","streamProviders":[{"displayName":"1080p","addonUrl":"https://1080.example/config/manifest.json"},{"displayName":"4K","addonUrl":"https://4k.example/config/manifest.json"}]}""".byteInputStream()
            }
            coEvery { addonPrefs.installedAddonUrlsForProfile(1) } answers { installed.toList() }
            coEvery { addons.fetchAddon(any()) } returns NetworkResult.Success(mockk<Addon>(relaxed = true))
            coEvery { addonPrefs.addAddonForProfile(any(), 1) } answers { installed.add(firstArg()); true }
            coEvery { addonPrefs.setUserSetName(any(), any(), 1) } answers { names[firstArg()] = secondArg(); Unit }
            every { context.getSharedPreferences(any(), any()) } returns prefs
            every { prefs.getBoolean(any(), any()) } answers {
                val key = firstArg<String>()
                markers[key] ?: when (key) {
                    "forced_subtitles_only_v1_applied" -> !enableSubtitle
                    "stream_providers_4k_20261201_applied" -> !enableProviders
                    else -> true
                }
            }
            every { prefs.edit() } returns editor
            every { editor.putBoolean(any(), any()) } answers { markers[firstArg()] = secondArg(); editor }
            every { editor.commit() } returns true
        }
    }

    @Test fun subtitleUpgradeIsOneTimeAndDoesNotTouchProfilesOrHistory() = runBlocking {
        val s = Setup(enableSubtitle = true)
        s.preset.prepare()
        s.playerSettings.setUseForcedSubtitles(false)
        s.preset.prepare()
        coVerify(exactly = 1) { s.playerSettings.applyTrialForcedSubtitleDefaults(1) }
        verify { s.profiles wasNot Called; s.collections wasNot Called; s.addons wasNot Called }
    }

    @Test fun existingInstallAdds4kWithoutReplacing1080OrMetadataAndDoesNotReplay() = runBlocking {
        val s = Setup(enableProviders = true)
        s.preset.prepare()
        s.preset.prepare()
        assertEquals(listOf("https://metadata.example/config", "https://1080.example/config", "https://4k.example/config"), s.installed)
        assertEquals("1080p", s.names["https://1080.example/config"])
        assertEquals("4K", s.names["https://4k.example/config"])
        coVerify(exactly = 1) { s.addonPrefs.addAddonForProfile("https://4k.example/config", 1) }
        verify { s.profiles wasNot Called; s.collections wasNot Called; s.playerSettings wasNot Called }
    }

    @Test fun unavailable4kDoesNotResetOrBlockTheEstablishedTrial() = runBlocking {
        val s = Setup(enableProviders = true)
        coEvery { s.addons.fetchAddon(any()) } returns NetworkResult.Error("offline")
        s.preset.prepare()
        assertEquals(2, s.installed.size)
        assertFalse(s.markers["stream_providers_4k_20261201_applied"] == true)
        coEvery { s.addons.fetchAddon(any()) } returns NetworkResult.Success(mockk<Addon>(relaxed = true))
        s.preset.prepare()
        assertEquals(3, s.installed.size)
        assertTrue(s.markers["stream_providers_4k_20261201_applied"] == true)
    }

    @Test fun completedMigrationDoesNotReinstallAProviderTheUserLaterRemoves() = runBlocking {
        val s = Setup(enableProviders = true)
        s.preset.prepare()
        s.installed.remove("https://4k.example/config")
        s.preset.prepare()
        assertFalse(s.installed.contains("https://4k.example/config"))
        coVerify(exactly = 1) { s.addonPrefs.addAddonForProfile("https://4k.example/config", 1) }
    }
}
