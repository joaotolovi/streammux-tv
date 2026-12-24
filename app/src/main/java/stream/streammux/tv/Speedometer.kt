package stream.streammux.tv

import android.content.Context
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How fast films arrive here: measured when the app opens ([SpeedTest]), kept right by the ones
 * that play, and told to StreamMux with every search, so a film starts in a source this network
 * carries.
 */
internal class Speedometer(private var kept: Double, private val save: (Double) -> Unit) {
    private val sure = ArrayDeque<Double>()
    private val brief = ArrayDeque<Double>()

    fun loaded(bytes: Long, tookMs: Long) {
        if (bytes <= 0 || tookMs <= 0) return
        val mbps = bytes * 8.0 / tookMs / 1_000
        if (tookMs >= LEAST_MS || bytes >= LEAST_BYTES) {
            if (sure.add(mbps, KEPT) >= ENOUGH) keep(sure.usual())
        } else if (brief.add(mbps, KEPT) >= ENOUGH && kept > 0 && brief.usual() > kept) {
            // Too short to tell how fast it is, but it is at least this fast.
            keep(brief.usual())
        }
    }

    /** A film was too heavy: this is what arrived of it. */
    fun stoppedAt(mbps: Double) {
        if (mbps <= 0) return
        sure.clear()
        brief.clear()
        keep(mbps)
    }

    private fun keep(mbps: Double) {
        if (abs(mbps - kept) <= kept * .05) return
        kept = (mbps.coerceAtMost(999.0) * 10).roundToInt() / 10.0
        save(kept)
    }

    private fun ArrayDeque<Double>.add(rate: Double, most: Int): Int {
        addLast(rate)
        if (size > most) removeFirst()
        return size
    }

    /** What most downloads come near to, whatever held some of them back. */
    private fun ArrayDeque<Double>.usual() = sorted()[((size - 1) * .75).toInt()]

    companion object {
        private const val KEPT = 10
        private const val ENOUGH = 3
        /** A shorter download says how it starts, not how fast it goes. */
        private const val LEAST_MS = 1_000L
        private const val LEAST_BYTES = 8_000_000L
        private const val WEEK_MS = 7 * 86_400_000L

        private fun store(context: Context) = context.getSharedPreferences("streammux_device", Context.MODE_PRIVATE)

        /** Mbps for the header, null when nothing was measured lately. */
        fun known(context: Context): String? = store(context).let { store ->
            val age = System.currentTimeMillis() - store.getLong("speed_at", 0L)
            store.getFloat("speed", 0f).takeIf { it > 0f && age in 0..WEEK_MS }?.let { String.format(Locale.ROOT, "%.1f", it) }
        }

        fun save(context: Context, mbps: Double) {
            store(context).edit().putFloat("speed", mbps.coerceAtMost(999.0).toFloat()).putLong("speed_at", System.currentTimeMillis()).apply()
        }

        fun of(context: Context) = Speedometer(known(context)?.toDouble() ?: 0.0) { save(context, it) }
    }
}
