package stream.streammux.tv

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.deeplink.DeepLinkParser
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.Stream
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
        val shown = visibleSettingsCategories(isPrimaryProfile = true, isEssentialMode = true, isDebugBuild = true, isWatchPartyAvailable = true)
        assertEquals(
            listOf(
                SettingsCategory.ACCOUNT, SettingsCategory.PROFILES, SettingsCategory.APPEARANCE,
                SettingsCategory.PLAYBACK, SettingsCategory.ABOUT
            ), shown
        )
    }

    @Test
    fun `play waits for the whole answer and takes its first stream`() {
        val forced = StreamMux.playback(PlayerSettings(streamAutoPlayMode = StreamAutoPlayMode.MANUAL, streamAutoPlayTimeoutSeconds = 3))
        assertEquals(StreamAutoPlayMode.FIRST_STREAM, forced.streamAutoPlayMode)
        assertEquals(PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED, forced.streamAutoPlayTimeoutSeconds)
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
    fun `the player waits three minutes for StreamMux and only for it`() {
        val waits = mutableMapOf<String, Int>()
        val client = com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking.createHttpClient().newBuilder().addInterceptor { chain ->
            waits[chain.request().url.host] = chain.readTimeoutMillis()
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .body(okhttp3.ResponseBody.create(null, "")).build()
        }.build()
        val ours = StreamMux.server().backendUrl + "/u/x/play/1/master.m3u8"
        for (url in listOf(ours, "https://cdn.example.com/film.mkv")) client.newCall(okhttp3.Request.Builder().url(url).build()).execute().close()
        assertEquals(StreamMux.START_WAIT_MS.toInt(), waits.entries.first().value)
        assertTrue(waits.getValue("cdn.example.com") <= 15_000)
        val mpv = com.nuvio.tv.ui.screens.player.MpvStartupWatchdogPolicy.limitsFor(ours, usenetSession = false)
        assertFalse(mpv == com.nuvio.tv.ui.screens.player.MpvStartupWatchdogPolicy.limitsFor("https://cdn.example.com/film.mkv", usenetSession = false))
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

    @Test
    fun `without a plan the search says so and offers nothing`() {
        val ours = BuildConfig.STREAMMUX_API_URL.trimEnd('/')
        val refusal = listOf(offer(externalUrl = "$ours/account?upgrade=1"))
        val film = listOf(offer(url = "$ours/mux/1/playlist.m3u8"))

        assertEquals(refusal, PlanState.hear("https://example.com/stream/movie/tt1.json", refusal) {})
        assertNull(PlanState.missing.value)

        assertTrue(PlanState.hear("$ours/stremio/a/b/stream/movie/tt1.json", refusal) {}.isEmpty())
        assertEquals(false, PlanState.missing.value?.managed)
        PlanState.hear("$ours/managed/a/b/stream/movie/tt1.json", refusal) {}
        assertEquals(true, PlanState.missing.value?.managed)

        assertEquals(film, PlanState.hear("$ours/stremio/a/b/stream/movie/tt1.json", film) {})
        assertNull(PlanState.missing.value)
    }

    private fun offer(url: String? = null, externalUrl: String? = null) = Stream(
        name = null, title = null, description = null, url = url, ytId = null, infoHash = null, fileIdx = null,
        externalUrl = externalUrl, behaviorHints = null, addonName = "StreamMux", addonLogo = null
    )
}
