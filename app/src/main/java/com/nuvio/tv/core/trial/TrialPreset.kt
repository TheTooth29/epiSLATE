package com.nuvio.tv.core.trial

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import androidx.tv.material3.Button
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.local.*
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.streams.StreamBadgeRules
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import com.nuvio.tv.core.sync.homeCatalogKey
import com.nuvio.tv.core.sync.homeCollectionKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrialPreset @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profiles: ProfileDataStore,
    private val layout: LayoutPreferenceDataStore,
    private val experience: ExperienceModeDataStore,
    private val onboarding: AppOnboardingDataStore,
    private val collections: CollectionsDataStore,
    private val addons: AddonRepository,
    private val tmdbSettings: TmdbSettingsDataStore,
    private val streamBadges: StreamBadgeSettingsDataStore,
    private val addonPreferences: AddonPreferences,
    private val liveTvPreferences: com.nuvio.tv.livetv.data.LiveTvPreferences,
    private val trailerSettings: TrailerSettingsDataStore,
    private val playerSettings: PlayerSettingsDataStore
) {
    suspend fun prepare() = withContext(Dispatchers.IO) {
        if (!BuildConfig.TRIAL_ENABLED) return@withContext
        val marker = context.getSharedPreferences("epislate_trial_preset", Context.MODE_PRIVATE)
        // Independent one-time migration: upgrades must not re-import collections,
        // reset the selected layout/profile, or touch watched/progress stores.
        if (!marker.getBoolean("tmdb_enrichment_v1_applied", false)) {
            tmdbSettings.setEnabled(true)
            check(marker.edit().putBoolean("tmdb_enrichment_v1_applied", true).commit())
        }
        if (!marker.getBoolean("stream_badges_v1_applied", false)) {
            val rules = context.assets.open("trial-badge-rules.json").bufferedReader().use {
                Json.decodeFromString<StreamBadgeRules>(it.readText()).normalized()
            }
            require(rules.hasImport && rules.enabledFilterCount > 0)
            // Explicit primary Trial profile avoids active-profile startup races.
            streamBadges.setStreamBadgeRules(rules, profileId = 1)
            check(marker.edit().putBoolean("stream_badges_v1_applied", true).commit())
        }
        if (!marker.getBoolean("addon_logo_hidden_v1_applied", false)) {
            // Apply once to the primary Trial profile without resetting its history or choices.
            streamBadges.setShowAddonLogo(false, profileId = 1)
            check(marker.edit().putBoolean("addon_logo_hidden_v1_applied", true).commit())
        }
        if (!marker.getBoolean("browsing_defaults_v1_applied", false)) {
            layout.setCatalogTypeSuffixEnabled(false)
            layout.setFocusedPosterBackdropExpandEnabled(false)
            check(marker.edit().putBoolean("browsing_defaults_v1_applied", true).commit())
        }
        if (!marker.getBoolean("auto_trailer_off_v1_applied", false)) {
            trailerSettings.setEnabled(false, profileId = 1)
            check(marker.edit().putBoolean("auto_trailer_off_v1_applied", true).commit())
        }
        if (!marker.getBoolean("sidebar_defaults_v1_applied", false)) {
            liveTvPreferences.updateSettings { it.copy(showInSidebar = false) }
            liveTvPreferences.editSportsSettings { raw ->
                // Change only this preference; preserve all other stored Sports values.
                (if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw))
                    .put("showInSidebar", false).toString()
            }
            check(marker.edit().putBoolean("sidebar_defaults_v1_applied", true).commit())
        }
        if (!marker.getBoolean("forced_subtitles_only_v1_applied", false)) {
            playerSettings.applyTrialForcedSubtitleDefaults(profileId = 1)
            check(marker.edit().putBoolean("forced_subtitles_only_v1_applied", true).commit())
        }
        if (marker.getBoolean("v1_applied", false)) {
            applyDiscoverCatalogSources(marker)
            applyNewReleasesCatalogSources(marker)
            applyNewReleasesMovieOrder(marker)
            applyAddonDisplayName(marker)
            applyStreamProviders(marker)
            return@withContext
        }
        val preset = context.assets.open("trial-preset.json").bufferedReader().use { JSONObject(it.readText()) }
        val urls = preset.getJSONArray("addonUrls")
        for (i in 0 until urls.length()) {
            val url = urls.getString(i).removeSuffix("/manifest.json")
            require(addons.fetchAddon(url) is NetworkResult.Success) { "Preset addon unavailable" }
            addons.addAddon(url)
        }
        // Primary profile is initialized directly; no cloud login or shared watched data.
        profiles.upsertProfile(UserProfile(id = 1, name = "Trial", avatarColorHex = "#1E88E5"))
        profiles.setActiveProfile(1)
        profiles.setRememberLastProfileEnabled(false)
        val imported = collections.importFromJson(preset.getJSONArray("collections").toString())
        require(imported.isNotEmpty())
        collections.setCollections(imported)
        layout.setLayout(HomeLayout.MODERN)
        layout.setSidebarCollapsedByDefault(true)
        layout.setHomeCatalogOrderKeys(imported.map { homeCollectionKey(it.id) })
        val hidden = preset.getJSONArray("hiddenHomeCatalogs")
        layout.setDisabledHomeCatalogKeys((0 until hidden.length()).map { i ->
            val item = hidden.getJSONObject(i)
            homeCatalogKey("aio-metadata", item.getString("type"), item.getString("id"))
        })
        experience.setMode(ExperienceMode.ADVANCED)
        experience.setAddonSetupSkipped(true)
        onboarding.setHasSeenAuthQrOnFirstLaunch(true)
        check(marker.edit().putBoolean("v1_applied", true).commit())
        applyDiscoverCatalogSources(marker)
        applyNewReleasesCatalogSources(marker)
        applyNewReleasesMovieOrder(marker)
        applyAddonDisplayName(marker)
        applyStreamProviders(marker)
    }

    private suspend fun applyNewReleasesCatalogSources(marker: android.content.SharedPreferences) {
        val migration = "new_releases_catalogs_20261130_applied"
        if (marker.getBoolean(migration, false)) return
        val preset = context.assets.open("trial-preset.json").bufferedReader().use { JSONObject(it.readText()) }
        if (preset.optString("newReleasesCatalogsRevision") != "2026-11-30") return
        val folderId = "folder-bc-734b38fd11b8"
        val replacement = collections.importFromJson(preset.getJSONArray("collections").toString())
            .first { it.id == TrialContentPolicy.DISCOVER }.folders.first { it.id == folderId }
        val sources = replacement.sources.map { it as? AddonCatalogCollectionSource }
        require(sources.map { it?.type to it?.catalogId } == listOf(
            "movie" to "mdblist.246408",
            "series" to "mdblist.246409",
            "series" to "mdblist.246416"
        )) { "Trial New Releases preset must contain its three approved catalogs in order" }
        // Replace only this folder's sources in the existing primary profile. Do not
        // re-import the homepage, recreate the profile, or reset watched/progress data.
        collections.updateFolderSources(TrialContentPolicy.DISCOVER, mapOf(folderId to replacement), profileId = 1)
        layout.addDisabledHomeCatalogKeys(sources.map { source ->
            requireNotNull(source)
            homeCatalogKey(source.addonId, source.type, source.catalogId)
        }, profileId = 1)
        check(marker.edit().putBoolean(migration, true).commit())
    }

    private suspend fun applyNewReleasesMovieOrder(marker: android.content.SharedPreferences) {
        val migration = "new_releases_movies_first_v1_applied"
        if (marker.getBoolean(migration, false)) return
        collections.moveMovieCatalogsFirst(TrialContentPolicy.DISCOVER, "folder-bc-734b38fd11b8", profileId = 1)
        check(marker.edit().putBoolean(migration, true).commit())
    }

    private suspend fun applyDiscoverCatalogSources(marker: android.content.SharedPreferences) {
        val migration = "discover_catalogs_20261122_applied"
        if (marker.getBoolean(migration, false)) return
        val preset = context.assets.open("trial-preset.json").bufferedReader().use { JSONObject(it.readText()) }
        if (preset.optString("discoverCatalogsRevision") != "2026-11-22") return
        val ids = setOf("folder-bc-734b38fd11b8", "folder-b790c003")
        val updated = collections.importFromJson(preset.getJSONArray("collections").toString())
            .first { it.id == TrialContentPolicy.DISCOVER }.folders.filter { it.id in ids }.associateBy { it.id }
        require(updated.keys == ids && updated.values.all { it.sources.isNotEmpty() })
        collections.updateFolderSources(TrialContentPolicy.DISCOVER, updated, profileId = 1)
        check(marker.edit().putBoolean(migration, true).commit())
    }

    private suspend fun applyStreamProviders(marker: android.content.SharedPreferences) {
        val migration = "stream_providers_4k_20261201_applied"
        if (marker.getBoolean(migration, false)) return
        val preset = context.assets.open("trial-preset.json").bufferedReader().use { JSONObject(it.readText()) }
        require(preset.optString("streamProvidersRevision") == "2026-12-01") { "Trial stream preset revision missing" }
        val providers = preset.getJSONArray("streamProviders")
        require(providers.length() == 2)
        val labels = (0 until providers.length()).map { providers.getJSONObject(it).getString("displayName") }
        require(labels == listOf("1080p", "4K")) { "Trial stream groups must be 1080p and 4K" }
        for (i in 0 until providers.length()) {
            val provider = providers.getJSONObject(i)
            val url = provider.getString("addonUrl").removeSuffix("/manifest.json")
            require(url.startsWith("https://"))
            if (url !in addonPreferences.installedAddonUrlsForProfile(1)) {
                // Keep an established Trial usable if the new provider is temporarily offline.
                // Leave the marker pending so a later startup retries the additive install.
                if (addons.fetchAddon(url) !is NetworkResult.Success) return
                addonPreferences.addAddonForProfile(url, profileId = 1)
            }
            addonPreferences.setUserSetName(url, labels[i], profileId = 1)
        }
        streamBadges.setShowAddonLogo(false, profileId = 1)
        check(marker.edit().putBoolean(migration, true).commit())
    }

    private suspend fun applyAddonDisplayName(marker: android.content.SharedPreferences) {
        if (marker.getBoolean("addon_name_1080p_v1_applied", false)) return
        val urls = addonPreferences.installedAddonUrlsForProfile(1).filter { url ->
            runCatching { java.net.URI(url).host?.contains("aiostreams", ignoreCase = true) == true }
                .getOrDefault(false)
        }
        if (urls.isEmpty()) return // Retry once setup has installed the Trial addon.
        urls.forEach { addonPreferences.setUserSetName(it, "1080p", profileId = 1) }
        check(marker.edit().putBoolean("addon_name_1080p_v1_applied", true).commit())
    }
}

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
fun TrialPresetGate(preset: TrialPreset, content: @Composable () -> Unit) {
    if (!BuildConfig.TRIAL_ENABLED) { content(); return }
    var attempt by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        failed = false
        try { preset.prepare(); ready = true }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    if (ready) content() else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Text(if (failed) "Unable to load the trial setup.  Check your internet connection." else "Preparing your epiSLATE trial…")
        if (failed) { Spacer(Modifier.height(20.dp)); Button(onClick = { attempt++ }) { Text("Retry") } }
    }
}

object TrialContentPolicy {
    const val DISCOVER = "collection-bc-9d385ff48f9d4204-2"
    private val locked = setOf("b466d553-3d52-4957-8f81-571aeb9cc295", "folder-bc-32ca7bd381b2")
    fun locked(collectionId: String, folderId: String) = BuildConfig.TRIAL_ENABLED && collectionId == DISCOVER && folderId in locked
}

object TrialAdminRequest {
    val revision = kotlinx.coroutines.flow.MutableStateFlow(0)
}
