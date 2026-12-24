package stream.streammux.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Measures this network when the app opens and when the network changes, before any film. */
@Singleton
class SpeedTest @Inject constructor(
    @ApplicationContext private val context: Context,
    private val addons: AddonRepository,
    client: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private var started = false
    private var running = false
    private var measuredOn: Network? = null
    private var measuredAt = 0L

    /** The app came to the screen. */
    @Synchronized
    fun look() {
        if (!BuildConfig.STREAMMUX) return
        if (started) return measure(measuredOn)
        started = true
        if (Speedometer.known(context) == null) first = CountDownLatch(1)
        runCatching {
            // Called at once with the network in use, then with every other one.
            context.getSystemService(ConnectivityManager::class.java)
                .registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = measure(network)
                })
        }.onFailure { first?.countDown() }
    }

    @Synchronized
    private fun measure(network: Network?) {
        val fresh = measuredAt > 0 && network == measuredOn && SystemClock.elapsedRealtime() - measuredAt < FRESH_MS
        if (running || fresh) return
        running = true
        scope.launch {
            var mbps = 0.0
            try {
                // The app is still drawing its first screen: a busy TV would look like a slow network.
                delay(if (first == null) SETTLED_MS else FIRST_MS)
                val address = addons.getInstalledAddons()
                    .map { installed -> installed.firstOrNull { it.enabled && StreamMux.serves(it.baseUrl) }?.baseUrl?.trimEnd('/') }
                    .first { it != null }
                // A film on the screen needs the network, and measures it by itself.
                if (!PlayerPresence.watching && !FilmBehind.watching) mbps = download(address!!)
                if (mbps > 0) Speedometer.save(context, mbps)
            } catch (_: Exception) {
                // Not measured now: films measure it, and the next opening tries again.
            } finally {
                done(network, mbps > 0)
            }
        }
    }

    @Synchronized
    private fun done(network: Network?, measured: Boolean) {
        running = false
        measuredOn = network
        measuredAt = if (measured) SystemClock.elapsedRealtime() else 0L
        first?.countDown()
    }

    private fun download(address: String): Double {
        val ask = Request.Builder().url("$address/speed-test").post(ByteArray(0).toRequestBody()).build()
        val ticket = http.newCall(ask).execute().use { if (it.isSuccessful) JSONObject(it.body!!.string()) else return 0.0 }
        val url = ticket.getString("url")
        if (!StreamMux.serves(url)) return 0.0
        val call = http.newCall(Request.Builder().url(url).header("Authorization", "Bearer ${ticket.getString("ticket")}").build())
        return call.execute().use { answer ->
            if (!answer.isSuccessful) return 0.0
            rateOf(answer.body!!.byteStream()).also { call.cancel() }
        }
    }

    companion object {
        private const val FRESH_MS = 30 * 60_000L
        private const val FIRST_MS = 1_500L
        private const val SETTLED_MS = 6_000L
        /** The connection takes this long to reach its speed. */
        private const val RAMP_MS = 500L
        private const val TEST_MS = 2_500L
        private const val LONGEST_WAIT_MS = 8_000L

        /** Open while nothing was ever measured on this TV and the first test is not over. */
        @Volatile private var first: CountDownLatch? = null

        /** The first search ever waits for the first test. Never on the main thread. */
        fun awaitFirst() {
            first?.await(LONGEST_WAIT_MS, TimeUnit.MILLISECONDS)
        }

        /** Mbps [from] arrives at once it is at speed; 0 when it says nothing. */
        internal fun rateOf(from: InputStream, clockMs: () -> Long = SystemClock::elapsedRealtime): Double {
            val block = ByteArray(64 * 1024)
            var first = -1L
            var since = 0L
            var bytes = 0L
            var now = 0L
            while (true) {
                val read = from.read(block)
                if (read < 0) break
                now = clockMs()
                when {
                    first < 0 -> { first = now; since = now }
                    since == first && now - first >= RAMP_MS -> { since = now; bytes = 0 }
                    else -> bytes += read
                }
                if (now - first >= TEST_MS) break
            }
            return if (now > since) bytes * 8.0 / (now - since) / 1_000 else 0.0
        }
    }
}
