package stream.streammux.tv

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.ServerCapabilities
import com.nuvio.tv.domain.model.ServerConfiguration
import com.nuvio.tv.ui.screens.settings.SettingsCategory
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What StreamMux TV changes in Nuvio Arc. Upstream files call in here with one line each,
 * always behind [BuildConfig.STREAMMUX], so the other flavors behave as upstream wrote them.
 */
object StreamMux {
    /** How the player introduces itself; StreamMux files what it learns about players under it. */
    val PLAYER_AGENT = "StreamMuxTV/${BuildConfig.VERSION_NAME} (Android TV)"

    /**
     * StreamMux opens and compares the title's sources before the first byte: most starts take
     * seconds, a hard title up to three minutes. The player waits that long for it.
     */
    const val START_WAIT_MS = 200_000L

    private val site: String? = BuildConfig.STREAMMUX_LINK_URL.substringBeforeLast('/').takeIf { BuildConfig.STREAMMUX }

    /** Where new versions are announced, in GitHub's format and in the TV's language. */
    val updates: String? get() = site?.let { "$it/updates/${java.util.Locale.getDefault().language.ifBlank { "en" }}/" }

    /** The only place an update is downloaded from. */
    val downloads: String? = site?.let { "$it/download/" }

    private val address: HttpUrl? by lazy { BuildConfig.STREAMMUX_API_URL.toHttpUrlOrNull() }

    /** Whether [url] is StreamMux's own, by host and port. False in every other flavor. */
    fun serves(url: HttpUrl): Boolean =
        BuildConfig.STREAMMUX && address?.let { it.host == url.host && it.port == url.port } == true

    fun serves(url: String): Boolean = BuildConfig.STREAMMUX && url.trim().toHttpUrlOrNull()?.let(::serves) == true

    /** The account server: StreamMux itself speaks the app's sync protocol. */
    fun server() = ServerConfiguration(
        backendUrl = BuildConfig.STREAMMUX_API_URL.trimEnd('/'),
        publishableKey = "streammux-tv",
        capabilities = ServerCapabilities(emailPasswordAuth = true, tvLogin = true, watchParty = false),
        isCustom = false,
        fallbackBackendUrl = null,
        tvLoginWebBaseUrl = BuildConfig.STREAMMUX_LINK_URL,
        deviceLoginWebBaseUrl = BuildConfig.STREAMMUX_LINK_URL,
        avatarPublicBaseUrl = BuildConfig.STREAMMUX_API_URL.trimEnd('/') + "/storage/v1/object/public/avatars"
    )

    /**
     * StreamMux already chose the best stream when it answers: search on the title's page,
     * wait for the whole answer and play its first stream.
     */
    fun playback(settings: PlayerSettings): PlayerSettings = if (!BuildConfig.STREAMMUX) settings else settings.copy(
        streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
        speculativeStreamSearchEnabled = true,
        streamAutoPlayTimeoutSeconds = PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED
    )

    /**
     * Browsing Home asks for nothing: each question makes StreamMux search every source of the
     * account. The title's page asks, and so does the episode that follows the one playing.
     */
    fun skipsSearch(source: String): Boolean = BuildConfig.STREAMMUX && (source == "cw" || source == "cw_focus")

    private val settingsPages = setOf(
        SettingsCategory.SEARCH, SettingsCategory.ACCOUNT, SettingsCategory.PROFILES, SettingsCategory.APPEARANCE,
        SettingsCategory.LAYOUT, SettingsCategory.PLAYBACK, SettingsCategory.ABOUT
    )

    /** Sources, add-ons and services are set up in the StreamMux account, not on the TV. */
    internal fun showsSettings(category: SettingsCategory): Boolean = !BuildConfig.STREAMMUX || category in settingsPages
}
