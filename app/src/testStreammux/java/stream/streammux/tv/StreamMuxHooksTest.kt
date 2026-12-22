package stream.streammux.tv

import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.deeplink.DeepLinkParser
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.resolveExperienceMode
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.ExperienceMode
import com.nuvio.tv.ui.screens.settings.SettingsCategory
import com.nuvio.tv.ui.screens.settings.visibleSettingsCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fails when an upstream update drops one of our hooks. */
class StreamMuxHooksTest {
    @Test
    fun `settings show no sources or services`() {
        val shown = visibleSettingsCategories(isPrimaryProfile = true, isEssentialMode = true, isDebugBuild = true, reportsAvailable = true)
        assertEquals(
            listOf(
                SettingsCategory.SEARCH, SettingsCategory.ACCOUNT, SettingsCategory.PROFILES, SettingsCategory.APPEARANCE,
                SettingsCategory.LAYOUT, SettingsCategory.PLAYBACK, SettingsCategory.ABOUT
            ), shown
        )
    }

    @Test
    fun `everyone gets the simple settings`() = assertEquals(ExperienceMode.ESSENTIAL, resolveExperienceMode(null, false))

    @Test
    fun `the page searches, waits for the whole answer and plays its first stream`() {
        val forced = StreamMux.playback(PlayerSettings(streamAutoPlayMode = StreamAutoPlayMode.MANUAL, speculativeStreamSearchEnabled = false))
        assertEquals(StreamAutoPlayMode.FIRST_STREAM, forced.streamAutoPlayMode)
        assertTrue(forced.speculativeStreamSearchEnabled)
        assertNull(forced.eagerReadyCapMs())
    }

    @Test
    fun `browsing home asks for no stream`() {
        assertTrue(StreamMux.skipsSearch("cw") && StreamMux.skipsSearch("cw_focus"))
        assertFalse(StreamMux.skipsSearch("details_hero") || StreamMux.skipsSearch("binge_lookahead"))
    }

    @Test
    fun `no add-on, plugin or support page of upstream`() {
        assertNull(DeepLinkParser.parse("stremio://addon.example.com/manifest.json"))
        assertNull(DeepLinkParser.parse("nuvio://addon.example.com/manifest.json"))
        assertFalse(AppFeaturePolicy.pluginsEnabled || AppFeaturePolicy.supportNuvioEnabled)
    }

    @Test
    fun `the player says it is StreamMux TV`() {
        val factory = com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT
        val fallback = com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking.FALLBACK_USER_AGENT
        assertEquals(StreamMux.PLAYER_AGENT, factory)
        assertEquals(StreamMux.PLAYER_AGENT, fallback)
        assertTrue(factory.startsWith("StreamMuxTV/"))
    }

    @Test
    fun `the glass looks sit on StreamMux's black`() = assertEquals(
        androidx.compose.ui.graphics.Color(0xFF050506),
        com.nuvio.tv.ui.v2.appearance.v2Palette(StreamMuxPalette, com.nuvio.tv.domain.model.V2AppearancePreferences()).background
    )

    @Test
    fun `the player waits three minutes for StreamMux and only for it`() {
        val url = com.nuvio.tv.BuildConfig.STREAMMUX_API_URL.trimEnd('/') + "/u/x/play/1/master.m3u8"
        val slow = com.nuvio.tv.ui.screens.player.SlowStartServer
        assertTrue(slow.matches(url))
        assertFalse(slow.matches("https://cdn.example.com/film.mkv"))
        val step = com.nuvio.tv.ui.screens.player.StartupWatchdogDecision.next(
            elapsedMs = 180_000L, intervalMs = 20_000L,
            ceilingMs = com.nuvio.tv.ui.screens.player.StartupWatchdogDecision.ceilingMs(slowStart = true, torrent = false),
            slowStart = true, bufferedAheadMs = 0L, lastBufferedAheadMs = 0L, ready = false, playing = false,
            positionMs = 0L, lastPositionMs = 0L, videoRestarted = false, tracksRead = false,
            hasVideoTrack = false, videoSelected = false
        )
        assertEquals(com.nuvio.tv.ui.screens.player.StartupWatchdogDecision.Step.WaitForData, step)
        assertTrue(slow.FIRST_DATA_WAIT_MS >= 180_000L)
    }

    @Test
    fun `starts in the StreamMux colors`() = assertEquals(
        AppTheme.VIOLET, com.nuvio.tv.domain.model.resolveAppTheme(null, com.nuvio.tv.domain.model.CosmeticEntitlements())
    )

    @Test
    fun `headers carry only what was read, in plain letters`() {
        assertEquals("4k=1,dv=0", DeviceHeaders.describe(linkedMapOf("4k" to true, "hdr" to null, "dv" to false)))
        assertEquals("TV da Joana", DeviceHeaders.headerText("TV da Joaná\n"))
        assertEquals("Android TV", DeviceHeaders.headerText("テレビ"))
    }
}
