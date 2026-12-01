package com.nuvio.tv.ui.screens.player

import android.text.TextUtils
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.SubtitleStyleSettings
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@androidx.media3.common.util.UnstableApi
class TrialForcedSubtitlePlayerTest {
    @Before fun androidStubs() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        every { TextUtils.equals(any(), any()) } answers { firstArg<CharSequence?>()?.toString() == secondArg<CharSequence?>()?.toString() }
    }
    @After fun cleanup() = unmockkAll()

    private fun controller(engine: InternalPlayerEngine, forcedSelected: Boolean): PlayerRuntimeController {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        val state = MutableStateFlow(PlayerUiState(
            subtitleStyle = SubtitleStyleSettings(preferredLanguage = "none", useForcedSubtitles = true),
            subtitleTracks = listOf(
                TrackInfo(index = 0, name = "English full", language = "en"),
                TrackInfo(index = 1, name = "English forced", language = "en", isForced = true)),
            selectedSubtitleTrackIndex = if (forcedSelected) 1 else 0))
        every { controller._uiState } returns state
        every { controller.currentInternalPlayerEngine } returns engine
        every { controller.isUserExplicitSubtitleSelection } returns false
        return controller
    }

    @Test fun forcedSelectionNeverFallsBackToFullTracks() {
        val c = controller(InternalPlayerEngine.EXOPLAYER, false)
        val audio = TrackInfo(index = 0, name = "English", language = "en")
        val full = TrackInfo(index = 0, name = "English full", language = "en")
        val forced = TrackInfo(index = 1, name = "English forced", language = "en", isForced = true)
        assertEquals(1, c.findBestInternalSubtitleTrackIndex(listOf(full, forced), listOf("en"), forcedOnly = true, selectedAudioTrack = audio))
        assertEquals(-1, c.findBestInternalSubtitleTrackIndex(listOf(full), listOf("en"), forcedOnly = true, selectedAudioTrack = audio))
    }

    @Test fun forcedSelectionRequiresTheSelectedAudioLanguage() {
        val c = controller(InternalPlayerEngine.MVP_PLAYER, false)
        val audio = TrackInfo(index = 0, name = "French", language = "fr")
        val english = TrackInfo(index = 0, name = "English forced", language = "en", isForced = true)
        val french = TrackInfo(index = 1, name = "French forced", language = "fr", isForced = true)
        assertEquals(1, c.findBestInternalSubtitleTrackIndex(listOf(english, french), listOf("fr"), forcedOnly = true, selectedAudioTrack = audio))
        assertEquals(-1, c.findBestInternalSubtitleTrackIndex(listOf(english), listOf("fr"), forcedOnly = true, selectedAudioTrack = audio))
    }

    @Test fun exoKeepsASelectedForcedTrackWhenOrdinarySubtitlesAreOff() {
        val c = controller(InternalPlayerEngine.EXOPLAYER, true)
        val exo = mockk<ExoPlayer>(relaxed = true)
        var params = TrackSelectionParameters.Builder().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
        every { c._exoPlayer } returns exo
        every { exo.trackSelectionParameters } answers { params }
        every { exo.trackSelectionParameters = any() } answers { params = firstArg(); Unit }
        c.applySubtitlePreferences("none", null)
        assertFalse(params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
        assertEquals(1, c._uiState.value.selectedSubtitleTrackIndex)
    }

    @Test fun exoSuppressesOrdinaryTracksWhenNoForcedTrackWasSelected() {
        val c = controller(InternalPlayerEngine.EXOPLAYER, false)
        val exo = mockk<ExoPlayer>(relaxed = true)
        var params = TrackSelectionParameters.Builder().build()
        every { c._exoPlayer } returns exo
        every { exo.trackSelectionParameters } answers { params }
        every { exo.trackSelectionParameters = any() } answers { params = firstArg(); Unit }
        c.applySubtitlePreferences("none", null)
        assertTrue(params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
    }

    @Test fun mpvDoesNotClearTheSidOrVisibilityOfASelectedForcedTrack() {
        val c = controller(InternalPlayerEngine.MVP_PLAYER, true)
        val mpv = mockk<NuvioMpvSurfaceView>(relaxed = true)
        every { c.mpvView } returns mpv
        c.applySubtitlePreferences("none", null)
        verify(exactly = 0) { mpv.applySubtitleLanguagePreferences(any(), any()) }
        verify(exactly = 0) { mpv.disableSubtitles() }
        assertEquals(1, c._uiState.value.selectedSubtitleTrackIndex)
    }

    @Test fun mpvDisablesFullTracksWhenNoForcedTrackWasSelected() {
        val c = controller(InternalPlayerEngine.MVP_PLAYER, false)
        val mpv = mockk<NuvioMpvSurfaceView>(relaxed = true)
        every { c.mpvView } returns mpv
        c.applySubtitlePreferences("none", null)
        verify { mpv.disableSubtitles() }
        assertEquals(-1, c._uiState.value.selectedSubtitleTrackIndex)
    }

    @Test fun manualSubtitleChoiceIsNeverOverriddenByTheTrialDefault() {
        val c = controller(InternalPlayerEngine.EXOPLAYER, false)
        every { c.isUserExplicitSubtitleSelection } returns true
        val exo = mockk<ExoPlayer>(relaxed = true)
        every { c._exoPlayer } returns exo
        c.applySubtitlePreferences("none", null)
        verify(exactly = 0) { exo.trackSelectionParameters = any() }
    }
}
