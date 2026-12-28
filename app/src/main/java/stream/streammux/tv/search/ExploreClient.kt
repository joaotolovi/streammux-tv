package stream.streammux.tv.search

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.repository.AddonRepository
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import stream.streammux.tv.StreamMux

/** A cover, and what the page tells of it. */
internal data class Title(
    val id: String, val type: String, val name: String, val year: String = "", val poster: String? = null, val wide: String? = null,
    val logo: String? = null, val minutes: Int = 0, val seasons: Int = 0, val genres: List<String> = emptyList(),
    val synopsis: String = "", val cast: List<String> = emptyList(), val dubbed: Boolean = false, val tmdb: Int = 0,
    /** The rest of its sheet is still to be asked for. */
    val brief: Boolean = false
) {
    val key get() = "$type:$id"
}

/** A genre, a theme, or what a text may become; [kind] says which. */
internal data class Pick(val id: String, val name: String, val kind: String = "", val tags: List<Pick> = emptyList())

internal class TitlePage(val titles: List<Title>, val next: Int)
internal class FoundTitles(val titles: List<Title>, val hints: List<Pick>)

/** What the search page asks StreamMux, under the address of the account's addon. */
@Singleton
internal class ExploreClient @Inject constructor(private val addons: AddonRepository, client: OkHttpClient) {
    private val http = client.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()

    private val account: Flow<String?> = addons.getInstalledAddons()
        .map { installed -> installed.firstOrNull { it.enabled && StreamMux.serves(it.baseUrl) }?.baseUrl?.trimEnd('/') }
        .distinctUntilChanged()

    suspend fun address(): String? = if (!BuildConfig.STREAMMUX) null else withTimeoutOrNull(ACCOUNT_MS) { account.filterNotNull().first() }

    suspend fun menu(locale: Locale): List<Pick> = picks(ask("menu", "ui" to if (locale.toLanguageTag() == "pt-PT") "pt-PT" else locale.language).optJSONArray("genres"))

    suspend fun titles(genre: String, tag: String, kind: String, page: Int): TitlePage =
        ask("titles", "genre" to genre, "tag" to tag, "type" to kind, "page" to page.toString()).let { TitlePage(titles(it.optJSONArray("titles")), it.optInt("next")) }

    suspend fun find(text: String, kind: String): FoundTitles =
        ask("find", "q" to text, "type" to kind).let { FoundTitles(titles(it.optJSONArray("titles")), picks(it.optJSONArray("hints"))) }

    suspend fun sheet(title: Title): Title = titleOf(ask("sheet/${title.type}/${title.id}"))

    private suspend fun ask(what: String, vararg values: Pair<String, String>): JSONObject {
        val base = address() ?: throw IOException("no account")
        val url = "$base/explore/$what".toHttpUrl().newBuilder().apply { values.forEach { (name, value) -> if (value.isNotEmpty()) addQueryParameter(name, value) } }.build()
        return http.newCall(Request.Builder().url(url).build()).answer().use { response ->
            if (!response.isSuccessful) throw IOException("explore $what: ${response.code}")
            withContext(Dispatchers.IO) { JSONObject(response.body?.string().orEmpty()) }
        }
    }

    private suspend fun Call.answer(): Response = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) { if (waiting.isActive) waiting.resumeWith(Result.success(response)) else response.close() }
            override fun onFailure(call: Call, e: IOException) { if (waiting.isActive) waiting.resumeWith(Result.failure(e)) }
        })
    }

    internal companion object {
        const val ACCOUNT_MS = 5_000L

        fun titles(list: JSONArray?): List<Title> = list.objects().map(::titleOf).distinctBy { it.key }

        fun titleOf(o: JSONObject) = Title(
            id = o.getString("id"), type = o.getString("type"), name = o.optString("name"), year = o.optString("year"),
            poster = o.text("poster"), wide = o.text("background"), logo = o.text("logo"), minutes = o.optInt("minutes"), seasons = o.optInt("seasons"),
            genres = o.optJSONArray("genres").strings(), synopsis = o.optString("synopsis"), cast = o.optJSONArray("cast").strings(),
            dubbed = o.optBoolean("dubbed"), tmdb = o.optInt("tmdb"), brief = o.optBoolean("brief")
        )

        fun picks(list: JSONArray?): List<Pick> = list.objects().map { Pick(it.optString("id"), it.getString("name"), it.optString("kind"), picks(it.optJSONArray("tags"))) }

        private fun JSONObject.text(name: String) = optString(name).takeIf(String::isNotBlank)
        private fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).map(::getJSONObject)
        private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map(::getString)
    }
}
