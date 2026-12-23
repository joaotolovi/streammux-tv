package stream.streammux.tv.live

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import stream.streammux.tv.StreamMux

/**
 * The account's channels. The last answer is kept on the TV, so the tab opens on it at once
 * and the fresh one takes its place.
 */
@Singleton
class LiveTvRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val addons: AddonRepository,
    private val http: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = context.getSharedPreferences("streammux_live", Context.MODE_PRIVATE)
    private val kept = File(context.cacheDir, "streammux_live.json")
    private val asking = Mutex()

    @Volatile private var account: String? = null
    @Volatile private var askedAt = 0L

    private val _lineup = MutableStateFlow<LiveLineup?>(null)
    /** Null until the first answer. */
    val lineup: StateFlow<LiveLineup?> = _lineup

    private val _timetable = MutableStateFlow<Map<Int, List<LiveShow>>>(emptyMap())
    val timetable: StateFlow<Map<Int, List<LiveShow>>> = _timetable
    private val covered = HashMap<Int, Long>()

    private val _favorites = MutableStateFlow(ids("favorites"))
    val favorites: StateFlow<List<Int>> = _favorites
    private val _recent = MutableStateFlow(ids("recent"))
    val recent: StateFlow<List<Int>> = _recent

    init {
        if (BuildConfig.STREAMMUX) scope.launch {
            addons.getInstalledAddons()
                .map { installed -> installed.firstOrNull { it.enabled && StreamMux.serves(it.baseUrl) }?.baseUrl?.trimEnd('/') }
                .distinctUntilChanged()
                .collect(::follow)
        }
    }

    private suspend fun follow(address: String?) {
        account = address
        synchronized(covered) { covered.clear() }
        _timetable.value = emptyMap()
        askedAt = 0
        // The channels kept on the TV are of the account that asked for them.
        val mine = address != null && store.getInt("account", 0) == address.hashCode()
        _lineup.value = if (mine) runCatching { LiveLineup.read(kept.readText()) }.getOrNull() else null
        if (address != null) refresh()
    }

    /** Asks again when the answer is older than [olderThanMs]. False when StreamMux could not be reached. */
    suspend fun refresh(olderThanMs: Long = 0): Boolean = asking.withLock {
        val address = account ?: return false
        if (askedAt > 0 && System.currentTimeMillis() - askedAt < olderThanMs) return true
        val text = ask("$address/tv.json") ?: return false
        val fresh = runCatching { LiveLineup.read(text) }.getOrNull() ?: return false
        if (address != account) return false
        _lineup.value = fresh
        askedAt = System.currentTimeMillis()
        runCatching { kept.writeText(text); store.edit().putInt("account", address.hashCode()).apply() }
        true
    }

    /** Brings the timetable of [channels] up to [until] (Unix seconds), asking only for what is missing. */
    suspend fun loadGuide(channels: List<Int>, from: Long, until: Long) {
        val address = account ?: return
        val missing = synchronized(covered) { channels.filter { (covered[it] ?: 0) < until }.onEach { covered[it] = until } }
        missing.chunked(GUIDE_CHANNELS).forEach { part ->
            val url = "$address/tv/guide.json".toHttpUrl().newBuilder().addQueryParameter("ids", part.joinToString(","))
                .addQueryParameter("from", from.toString()).addQueryParameter("to", until.toString()).build().toString()
            val answer = try {
                ask(url)?.let { runCatching { LiveLineup.readGuide(it) }.getOrNull() }
            } catch (left: CancellationException) {
                synchronized(covered) { part.forEach(covered::remove) }
                throw left
            }
            if (address != account) return
            if (answer == null) { synchronized(covered) { part.forEach(covered::remove) }; return@forEach }
            _timetable.update { known -> known + answer.shows.mapNotNull { (id, shows) -> id.toIntOrNull()?.let { it to shows } } }
        }
    }

    /** True when the channel is a favorite from now on. */
    fun toggleFavorite(id: Int): Boolean {
        val added = id !in _favorites.value
        _favorites.value = if (added) _favorites.value + id else _favorites.value - id
        keep("favorites", _favorites.value)
        return added
    }

    fun watched(id: Int) {
        _recent.value = (listOf(id) + (_recent.value - id)).take(RECENT)
        keep("recent", _recent.value)
    }

    private suspend fun ask(url: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK).build()
        runCatching { http.newCall(request).execute().use { if (it.isSuccessful) it.body?.string() else null } }.getOrNull()
    }

    private fun ids(name: String) = store.getString(name, "").orEmpty().split(',').mapNotNull(String::toIntOrNull)
    private fun keep(name: String, ids: List<Int>) = store.edit().putString(name, ids.joinToString(",")).apply()

    private companion object {
        const val GUIDE_CHANNELS = 40
        const val RECENT = 12
    }
}
