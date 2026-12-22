package stream.streammux.tv

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.SystemClock
import android.view.Display
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.auth.currentDeviceClientMetadata
import com.nuvio.tv.ui.screens.player.AudioCapabilityReport
import java.util.UUID
import okhttp3.HttpUrl
import okhttp3.Request

/** Tells StreamMux, and only StreamMux, which TV asks and what it was measured to play. */
object DeviceHeaders {
    private const val REFRESH_MS = 60_000L

    @Volatile private var installation: String? = null
    @Volatile private var measured: Pair<Long, String>? = null

    fun Request.Builder.withDevice(context: Context, url: HttpUrl): Request.Builder {
        if (!StreamMux.serves(url)) return this
        return header("X-StreamMux-Device", installationId(context))
            .header("X-StreamMux-Device-Name", headerText(currentDeviceClientMetadata(context).deviceName))
            .header("X-StreamMux-Plays", plays(context))
    }

    @Synchronized
    private fun installationId(context: Context): String = installation ?: run {
        val store = context.getSharedPreferences("streammux_device", Context.MODE_PRIVATE)
        val id = store.getString("id", null)
            ?: UUID.randomUUID().toString().also { store.edit().putString("id", it).commit() }
        id.also { installation = it }
    }

    /** Read again after a minute: a receiver may be switched on, or the box moved to another TV. */
    private fun plays(context: Context): String {
        val now = SystemClock.elapsedRealtime()
        measured?.takeIf { now - it.first < REFRESH_MS }?.let { return it.second }
        return describe(measure(context)).also { measured = now to it }
    }

    internal fun describe(abilities: Map<String, Boolean?>): String =
        abilities.mapNotNull { (name, plays) -> plays?.let { "$name=${if (it) 1 else 0}" } }.joinToString(",")

    /** Header values carry ASCII only. */
    internal fun headerText(value: String): String = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
        .filter { it in ' '..'~' }.trim().take(80).ifBlank { "Android TV" }

    /** Null means "could not be read"; StreamMux then keeps what it already knows about this TV. */
    @Suppress("DEPRECATION")
    private fun measure(context: Context): Map<String, Boolean?> {
        val display = runCatching {
            context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        }.getOrNull()
        val hdr = runCatching { display?.hdrCapabilities?.supportedHdrTypes }.getOrNull()
        val widest = runCatching { display?.supportedModes?.maxOf { it.physicalWidth } }.getOrNull()
        val decoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        }.getOrNull()
        val hevc = decoders?.decodes("video/hevc", 1920, 1080)
        val audio = AudioCapabilityReport.probeDirectSupport()
        return linkedMapOf(
            "4k" to widest?.let { it >= 3840 && decoders?.decodes("video/hevc", 3840, 2160) == true },
            "hdr" to hdr?.let { Display.HdrCapabilities.HDR_TYPE_HDR10 in it },
            "dv" to hdr?.let {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in it &&
                    decoders?.any { d -> d.supports("video/dolby-vision") } == true
            },
            "hevc" to hevc,
            "av1" to decoders?.decodes("video/av01", 1920, 1080),
            "dd" to audio?.ac3,
            "ddp" to audio?.eac3,
            "truehd" to audio?.trueHd,
            "dts" to audio?.dts
        )
    }

    private fun MediaCodecInfo.supports(type: String) = supportedTypes.any { it.equals(type, ignoreCase = true) }

    /** Software decoders do not count: they cannot keep up with a film on a TV box. */
    private fun List<MediaCodecInfo>.decodes(type: String, width: Int, height: Int): Boolean = any { info ->
        val software = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isSoftwareOnly
            else info.name.startsWith("OMX.google.") || info.name.startsWith("c2.android.")
        !software && info.supports(type) && runCatching {
            info.getCapabilitiesForType(type).videoCapabilities?.isSizeSupported(width, height) == true
        }.getOrDefault(false)
    }
}
