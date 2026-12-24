package stream.streammux.tv.trailer

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.trailer.InAppYouTubeExtractor
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.player.LetterboxDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.StringReader
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val TAG = "TrailerSearch"

/** The videos of a page of YouTube results, in its order. */
internal fun clipsOf(page: String, most: Int = 10): List<Clip> {
    val start = page.indexOf("ytInitialData = ").takeIf { it >= 0 }?.plus("ytInitialData = ".length) ?: return emptyList()
    val clips = mutableListOf<Clip>()
    // Read as it goes: the whole page as a tree is a lot for a television.
    val reader = JsonReader(StringReader(page).apply { skip(start.toLong()) }).apply { isLenient = true }
    var depth = 0
    do {
        when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> { reader.beginObject(); depth++ }
            JsonToken.END_OBJECT -> { reader.endObject(); depth-- }
            JsonToken.BEGIN_ARRAY -> { reader.beginArray(); depth++ }
            JsonToken.END_ARRAY -> { reader.endArray(); depth-- }
            JsonToken.NAME -> if (reader.nextName() == "videoRenderer") {
                (JsonParser.parseReader(reader) as? JsonObject)?.let(::clipOf)?.let(clips::add)
            }
            JsonToken.END_DOCUMENT -> depth = 0
            else -> reader.skipValue()
        }
    } while (depth > 0 && clips.size < most)
    return clips
}

private val inYears = Regex("(\\d+) (?:anos?|years?|años?|ans?|Jahr\\w*|ann[io])\\b")

private fun clipOf(video: JsonObject): Clip? {
    fun text(name: String): String {
        val field = video.get(name) as? JsonObject ?: return ""
        return field.get("simpleText")?.asString
            ?: field.getAsJsonArray("runs")?.joinToString("") { it.asJsonObject.get("text")?.asString.orEmpty() }.orEmpty()
    }
    val length = text("lengthText").split(':').map { it.trim().toIntOrNull() ?: return null }
    return Clip(
        id = video.get("videoId")?.asString ?: return null,
        title = text("title"),
        seconds = length.fold(0) { sum, part -> sum * 60 + part },
        fourK = video.getAsJsonArray("badges")?.any { "\"4K\"" in it.toString() } == true,
        verified = video.has("ownerBadges"),
        channel = text("ownerText"),
        // "há 9 anos"; what is newer comes in months, weeks or days.
        published = text("publishedTimeText").takeIf { it.isNotEmpty() }
            ?.let { java.time.LocalDate.now().year - (inYears.find(it)?.groupValues?.get(1)?.toInt() ?: 0) }
    )
}

/** What a title is called: for the user, best first, and [elsewhere], where English comes first. [rivals] are the years of others called the same. */
internal class Names(val own: List<String>, val elsewhere: List<String>, val rivals: List<Int> = emptyList())

/** Looks for a trailer in the user's language where most of them are. */
@Singleton
class TrailerSearch @Inject constructor(@ApplicationContext private val context: Context) {
    internal val session = object : InAppYouTubeExtractor.SessionStore {
        private val kept by lazy { context.getSharedPreferences("trailers_session", Context.MODE_PRIVATE) }
        override var session: String?
            get() = kept.getString("session", null)
            set(value) = kept.edit().putString("session", value).apply()
    }

    private val found by lazy { context.getSharedPreferences("trailers_found", Context.MODE_PRIVATE) }

    @Volatile
    private var quietUntil = 0L

    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).dns(IPv4FirstDns()).callTimeout(12, TimeUnit.SECONDS).build()
    }

    /**
     * Trailers in the user's language, best first, at most [MOST]. [names] gives what it is called, and
     * [listed] what TMDB has for it. Without [ask] nothing new is asked of YouTube, which only bears so many searches.
     */
    internal suspend fun find(
        title: String,
        year: Int?,
        series: Boolean,
        tongue: Tongue,
        fourK: Boolean,
        ask: Boolean,
        names: suspend () -> Names,
        listed: suspend () -> List<Clip>
    ): List<Pick> = withContext(Dispatchers.IO) {
        val key = keyOf(tongue, title, year, series, fourK)
        remembered(key)?.let { return@withContext it }

        val names = names()
        val own = (names.own + title.takeIf { it !in names.elsewhere }).filterNotNull().distinct().ifEmpty { listOf(title) }
        val foreign = (names.elsewhere + own.mapNotNull(TrailerChoice::subtitle)).distinct() - own.toSet()
        val local = own.first()
        val about = listOfNotNull(local, year).joinToString(" ")
        fun pick(clips: List<Clip>) = TrailerChoice.order(clips, own, year, series, tongue, fourK, foreign, names.rivals)
        val asked = coroutineScope {
            listOfNotNull(
                async { if (ask) ask("$about ${tongue.ask}", tongue) else null },
                if (fourK) async { if (ask) ask("$about ${tongue.ask}", tongue, onlyFourK = true) else null } else null,
                async { listed() }
            ).awaitAll()
        }
        var clips = asked.filterNotNull().flatten()
        var picks = pick(clips)
        var answered = asked.none { it == null }
        // Some go by their original name here too.
        val other = foreign.firstOrNull()
        if (ask && answered && other != null && picks.none { it.voice <= Voice.HOME }) {
            val more = ask("$other ${tongue.ask}", tongue)
            answered = more != null
            clips = clips + more.orEmpty()
            picks = pick(clips)
        }
        Log.i(TAG, "$about: ${clips.size} videos, ${picks.groupingBy { it.voice }.eachCount()}")
        // Of each voice, or many bad dubs would leave no room for a good subtitled one.
        picks.groupBy { it.voice }.flatMap { (_, same) -> same.take(MOST) }.also { if (answered) remember(key, it) }
    }

    /** Trailers in the original language, best first. [names] are the titles they may go by. */
    internal suspend fun findOriginals(
        title: String,
        year: Int?,
        series: Boolean,
        fourK: Boolean,
        ask: Boolean,
        names: suspend () -> Names,
        listed: suspend () -> List<Clip>
    ): List<Pick> = withContext(Dispatchers.IO) {
        val tongue = Tongue.Original
        val key = keyOf(tongue, title, year, series, fourK)
        remembered(key)?.let { return@withContext it }
        val called = names()
        val known = called.elsewhere.ifEmpty { listOf(title) }
        val about = listOfNotNull(known.first(), year).joinToString(" ")
        val asked = coroutineScope {
            listOf(async { if (ask) ask("$about ${tongue.ask}", tongue, onlyFourK = fourK) else null }, async { listed() }).awaitAll()
        }
        val picks = TrailerChoice.originals(asked.filterNotNull().flatten(), known, year, series, fourK, called.rivals)
        Log.i(TAG, "$about: ${picks.size} originals, ${picks.count { it.clip.fourK }} in 4K")
        picks.take(MOST_ORIGINALS).also { if (asked.none { it == null }) remember(key, it) }
    }

    private val zooms = java.util.concurrent.ConcurrentHashMap<String, Float>()

    /** By how much the picture of a video has to grow to leave its black bars out of the screen, told from three pictures YouTube keeps of it. */
    internal suspend fun zoomOf(id: String): Float? = zooms[id] ?: withContext(Dispatchers.IO) {
        val bars = coroutineScope { (1..3).map { async { barOf("https://i.ytimg.com/vi/$id/mq$it.jpg") } }.awaitAll() }
        LetterboxDetector.barOfAll(bars)?.let(LetterboxDetector::zoomFor)?.also { zooms[id] = it }
    }

    private fun barOf(address: String): Float? = try {
        val request = Request.Builder().url(address).header("User-Agent", "StreamMux-TV/${BuildConfig.VERSION_NAME}").build()
        val bytes = client.newBuilder().callTimeout(3, TimeUnit.SECONDS).build().newCall(request).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
        bytes?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { picture ->
            val pixels = IntArray(picture.width * picture.height)
            picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
            LetterboxDetector.detectBar(pixels, picture.width, picture.height, padding = 0.004f).also { picture.recycle() }
        }
    } catch (e: java.io.IOException) {
        null
    }

    /** By how many milliseconds the picture of [picture] runs behind the sound of [dub]; null when they are not the same cut. */
    internal suspend fun shift(dub: Heard, picture: Heard): Int? = withContext(Dispatchers.Default) {
        val key = "cut|${dub.clip.id}|${picture.clip.id}"
        found.getString(key, null)?.let { return@withContext it.toIntOrNull() }
        val began = System.currentTimeMillis()
        var arrived = began
        val swells = try {
            coroutineScope {
                listOf(dub, picture).map { one ->
                    async {
                        withContext(Dispatchers.IO) {
                            if (HlsSound.isHls(one.sound)) HlsSound.load(one.sound, one.source.audioLanguage, MOST_SOUND, ::download) else download(one.sound)
                        }?.let { arrived = System.currentTimeMillis(); Sound.swells(it) }
                    }
                }.awaitAll()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sounds not compared: ${e.message}")
            return@withContext null
        }
        val (a, b) = swells
        if (a == null || b == null) return@withContext null
        val shift = SameCut.shift(a, b)
        Log.i(TAG, "Sounds of ${dub.clip.id} and ${picture.clip.id}: ${shift?.let { "same cut, $it ms" } ?: "not the same"} (${arrived - began} ms to come, ${System.currentTimeMillis() - arrived} ms to hear)")
        found.edit().putString(key, shift?.toString() ?: "no").apply()
        shift
    }

    /** In parts: asked for a whole one, YouTube sends it no faster than it plays. */
    private fun download(url: String): ByteArray? {
        val whole = java.io.ByteArrayOutputStream()
        while (whole.size() < MOST_SOUND) {
            val request = Request.Builder().url(url)
                .header("User-Agent", "StreamMux-TV/${BuildConfig.VERSION_NAME}")
                .apply { if ("/videoplayback?" in url) header("Range", "bytes=${whole.size()}-${whole.size() + PART - 1}") }
                .build()
            val part = client.newCall(request).execute().use { if (it.isSuccessful) it.body?.bytes() else null } ?: return null
            whole.write(part)
            if (request.header("Range") == null || part.size < PART) return whole.toByteArray()
        }
        return null
    }

    private fun keyOf(tongue: Tongue, title: String, year: Int?, series: Boolean, fourK: Boolean) =
        listOf("6", tongue.code, tongue.region, tongue.ask.length, title, year, series, fourK, BuildConfig.TMDB_API_KEY.isNotBlank()).joinToString("|")

    /** Null when YouTube did not answer, which says nothing about the title. */
    private fun ask(words: String, tongue: Tongue, onlyFourK: Boolean = false): List<Clip>? {
        if (System.currentTimeMillis() < quietUntil) return null
        val url = "https://www.youtube.com/results".toHttpUrl().newBuilder()
            .addQueryParameter("search_query", words)
            .addQueryParameter("hl", tongue.code)
            .addQueryParameter("gl", tongue.region)
            .apply { if (onlyFourK) addQueryParameter("sp", "EgJwAQ==") }
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "StreamMux-TV/${BuildConfig.VERSION_NAME}")
            .header("Accept-Language", "${tongue.code}-${tongue.region}")
            .build()
        return try {
            client.newCall(request).execute().use { answer ->
                // Asked too much: it says so, or sends to a page for people. It is left alone for a while.
                if (answer.code == 429 || answer.isRedirect) quietUntil = System.currentTimeMillis() + QUIET_MS
                if (!answer.isSuccessful) return null
                val page = answer.body?.string().orEmpty()
                if ("ytInitialData" !in page) null else clipsOf(page)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Search failed: ${e.message}")
            null
        }
    }

    private fun remembered(key: String): List<Pick>? {
        val saved = found.getString(key, null)?.split(';') ?: return null
        val picks = saved.drop(1).mapNotNull { one ->
            val (id, voice, seconds, fourK) = one.split(',').takeIf { it.size == 4 } ?: return@mapNotNull null
            val clip = Clip(id, "", seconds.toIntOrNull() ?: 0, fourK == "1")
            Pick(clip, Voice.entries.firstOrNull { it.name == voice } ?: return@mapNotNull null, 1, false)
        }
        val age = System.currentTimeMillis() - (saved[0].toLongOrNull() ?: 0L)
        // A dub often comes out after the first trailer.
        val good = if (picks.any { it.voice == Voice.DUBBED }) 14 * DAY_MS else DAY_MS
        return picks.takeIf { age in 0..good }
    }

    private fun remember(key: String, picks: List<Pick>) {
        found.edit().apply {
            if (found.all.size >= KEPT) clear()
            putString(key, (listOf("${System.currentTimeMillis()}") + picks.map { "${it.clip.id},${it.voice.name},${it.clip.seconds},${if (it.clip.fourK) 1 else 0}" }).joinToString(";"))
        }.apply()
    }

    private companion object {
        const val MOST = 4
        const val MOST_ORIGINALS = 8
        const val MOST_SOUND = 8 * 1024 * 1024
        const val PART = 1024 * 1024
        const val KEPT = 500
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val QUIET_MS = 20 * 60 * 1000L
    }
}
