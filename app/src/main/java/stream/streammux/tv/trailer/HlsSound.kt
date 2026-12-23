package stream.streammux.tv.trailer

/** The sounds of a video YouTube only gives in parts: one list per language, each a row of small files. */
internal object HlsSound {
    class Track(val url: String, val language: String?, val group: String, val default: Boolean)

    fun isHls(url: String) = "/manifest/hls" in url || url.substringBefore('?').endsWith(".m3u8")

    /** Without those a machine speaks. */
    fun tracks(master: String): List<Track> = master.lineSequence()
        .filter { it.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in it && "dubbed-auto" !in it }
        .mapNotNull { line ->
            fun field(name: String) = Regex("[:,]$name=(?:\"([^\"]*)\"|([^,]*))").find(line)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            Track(field("URI") ?: return@mapNotNull null, field("LANGUAGE"), field("GROUP-ID").orEmpty(), field("DEFAULT") == "YES")
        }.toList()

    /** The language of the dub the user would hear, or null when there is none. */
    fun dub(master: String, tongue: Tongue?): String? = tongue?.let {
        tracks(master).mapNotNull { it.language }.filter { language -> language.substringBefore('-').equals(tongue.code, ignoreCase = true) }
            .minByOrNull { language -> if (language.endsWith(tongue.region, ignoreCase = true)) 0 else 1 }
    }

    /** The whole sound in [language], or the one that plays by itself. [load] brings what is at an address. */
    fun load(master: String, language: String?, most: Int, load: (String) -> ByteArray?): ByteArray? {
        val tracks = tracks(load(master)?.decodeToString() ?: return null)
        // The groups differ only in quality, and the last one is the best.
        val best = tracks.filter { it.group == tracks.maxOf(Track::group) }
        val track = best.firstOrNull { language != null && it.language == language } ?: best.firstOrNull { it.default } ?: best.firstOrNull() ?: return null
        val parts = load(track.url)?.decodeToString()?.lineSequence()?.filter { it.startsWith("http") }?.toList().orEmpty()
        val whole = java.io.ByteArrayOutputStream()
        for (part in parts) {
            val bytes = load(part) ?: return null
            val from = tagLength(bytes)
            whole.write(bytes, from, bytes.size - from)
            if (whole.size() > most) return null
        }
        return whole.toByteArray().takeIf { it.isNotEmpty() }
    }

    /** Every part begins with a time stamp in an ID3 tag, which a decoder would trip over in the middle of a sound. */
    private fun tagLength(part: ByteArray): Int {
        if (part.size < 10 || part[0] != 'I'.code.toByte() || part[1] != 'D'.code.toByte() || part[2] != '3'.code.toByte()) return 0
        return (10 + (part[6].toInt() shl 21 or (part[7].toInt() shl 14) or (part[8].toInt() shl 7) or part[9].toInt())).coerceAtMost(part.size)
    }
}
