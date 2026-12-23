package stream.streammux.tv.look

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

/** What lies between the picture of a detail page and its words. */
internal enum class DetailLook {
    /** A straight shade, and a blur that grows towards the foot. */
    SOFT,
    /** The shade alone. */
    SHADE,
    /** The blur alone. */
    BLUR
}

/** How much of the shade or of the blur there is; [blur] is the most of it, in points of a page 1920 wide. */
internal enum class Strength(val blur: Float) { LIGHT(10f), MEDIUM(18f), STRONG(32f), MOST(48f) }

/** How the person who holds the remote likes the pictures shaded. */
internal object Looks {
    private const val HOME = "straight"
    private const val DETAIL = "detail"
    private const val SHADE = "shade_strength"
    private const val BLUR = "blur_strength"
    private var home: MutableState<Boolean>? = null
    private var detail: MutableState<DetailLook>? = null
    private var shade: MutableState<Strength>? = null
    private var blur: MutableState<Strength>? = null
    private fun kept(context: Context) = context.applicationContext.getSharedPreferences("home_shade", Context.MODE_PRIVATE)

    /** Whether the home has the straight shade alone, or also puts its picture out of focus behind the words. */
    @Synchronized
    fun straightHome(context: Context): MutableState<Boolean> =
        home ?: mutableStateOf(kept(context).getBoolean(HOME, false)).also { home = it }

    @Synchronized
    fun detail(context: Context): MutableState<DetailLook> = detail ?: mutableStateOf(
        kept(context).getString(DETAIL, null)?.let { name -> DetailLook.entries.find { it.name == name } } ?: DetailLook.SOFT
    ).also { detail = it }

    @Synchronized
    fun shade(context: Context): MutableState<Strength> = shade ?: strength(context, SHADE).also { shade = it }

    @Synchronized
    fun blur(context: Context): MutableState<Strength> = blur ?: strength(context, BLUR).also { blur = it }

    private fun strength(context: Context, key: String) =
        mutableStateOf(Strength.entries.find { it.name == kept(context).getString(key, null) } ?: Strength.MEDIUM)

    fun nextShade(context: Context) = next(context, SHADE, shade(context))
    fun nextBlur(context: Context) = next(context, BLUR, blur(context))

    private fun next(context: Context, key: String, state: MutableState<Strength>) {
        state.value = Strength.entries[(state.value.ordinal + 1) % Strength.entries.size]
        kept(context).edit().putString(key, state.value.name).apply()
    }

    fun turnHome(context: Context) {
        val state = straightHome(context)
        state.value = !state.value
        kept(context).edit().putBoolean(HOME, state.value).apply()
    }

    fun nextDetail(context: Context) {
        val state = detail(context)
        state.value = DetailLook.entries[(state.value.ordinal + 1) % DetailLook.entries.size]
        kept(context).edit().putString(DETAIL, state.value.name).apply()
    }
}

/** The pictures the home lately showed, by title: the page of one opens with its picture already up. */
object Pictures {
    private val known = object : LinkedHashMap<String, String>(32, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > 24
    }

    @Synchronized
    fun know(id: String, url: String?) { if (!url.isNullOrBlank()) known[id] = url }

    @Synchronized
    fun of(id: String): String? = known[id]
}
