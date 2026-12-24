package stream.streammux.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerPresenceTest {
    private val film = "https://api.example/mux/abc/playlist.m3u8?r=1"
    private fun List<PlayerPresence.Word>.said() = map { it.link.substringAfter("mux/").substringBefore("/") + " " + (it.says ?: "closed") }

    @Test
    fun `StreamMux hears of a play beside its own link`() {
        assertEquals("https://api.example/mux/abc/ping?r=1&s=x&state=paused&decides=1", PlayerPresence.pingOf(film, "x", Says.PAUSED).toString())
        assertEquals("https://api.example/mux/abc/close?r=1&s=x", PlayerPresence.closeOf(film, "x").toString())
        assertNull(PlayerPresence.addressOf("https://api.example/direct/abc/film.mkv", "ping"))
        assertNull(PlayerPresence.addressOf("magnet:?xt=urn:btih:abc", "ping"))
    }

    @Test
    fun `a change is said at once and the rest every ten seconds`() {
        val talk = PlayerPresence.Talk()
        assertEquals(listOf("abc PLAYING"), talk.next(film to Says.PLAYING, 1_000).said())
        assertEquals(emptyList<String>(), talk.next(film to Says.PLAYING, 1_500).said())
        assertEquals(listOf("abc PAUSED"), talk.next(film to Says.PAUSED, 2_000).said())
        assertEquals(emptyList<String>(), talk.next(film to Says.PAUSED, 11_500).said())
        assertEquals(listOf("abc PAUSED"), talk.next(film to Says.PAUSED, 12_000).said())
    }

    @Test
    fun `another link or none closes the one that played`() {
        val talk = PlayerPresence.Talk()
        talk.next(film to Says.PLAYING, 0)
        val next = "https://api.example/mux/def/playlist.m3u8"
        assertEquals(listOf("abc closed", "def PLAYING"), talk.next(next to Says.PLAYING, 500).said())
        assertEquals(listOf("def closed"), talk.next(null, 1_000).said())
        assertEquals(emptyList<String>(), talk.next(null, 60_000).said())
    }
}
