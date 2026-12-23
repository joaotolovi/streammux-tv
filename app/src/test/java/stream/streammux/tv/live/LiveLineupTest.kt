package stream.streammux.tv.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveLineupTest {
    private val lineup = LiveLineup.read(
        """{"playable":true,"folders":["Abertos","Esportes"],"play":"https://x/tv/t/{id}/index.m3u8","later":1,"channels":[
        {"id":7,"name":"Globo","folder":0,"quality":"FHD","shows":[{"start":100,"stop":200,"title":"Sessão da Tarde"},{"start":200,"stop":300,"title":"Futebol"}]},
        {"id":3,"name":"SBT","folder":0},{"id":9,"name":"TV Futebol","folder":1}]}"""
    )

    private fun ids(section: LiveSection, search: String = "", now: Long = 150, favorites: List<Int> = emptyList()) =
        lineup.channelsOf(section, favorites, emptyList(), search, now).map { it.id }

    @Test fun `folders keep the server's order`() {
        assertEquals(listOf(7, 3), ids(LiveSection.Folder(0)))
        assertEquals("https://x/tv/t/7/index.m3u8", lineup.link(lineup.channels[0]))
    }

    @Test fun `search finds names before what is on now`() {
        assertEquals(listOf(7), ids(LiveSection.Search, "sessao tarde"))
        assertEquals(listOf(9), ids(LiveSection.Search, "futebol", now = 150))
        assertEquals(listOf(9, 7), ids(LiveSection.Search, "futebol", now = 250))
        assertEquals(emptyList<Int>(), ids(LiveSection.Search, "  "))
    }

    @Test fun `favorites that left the lineup are skipped`() {
        assertEquals(listOf(9, 7), ids(LiveSection.Favorites, favorites = listOf(9, 55, 7)))
        assertEquals(false, LiveSection.Favorites in lineup.sections(listOf(55), emptyList()))
    }

    @Test fun `without a plan there is no link`() {
        assertNull(lineup.copy(playable = false).link(lineup.channels[0]))
    }

    @Test fun `a show with no length has no progress`() {
        assertEquals(0f, LiveShow(5, 5, "x").progress(5), 0f)
        assertEquals(.5f, LiveShow(100, 200, "x").progress(150), 0f)
    }
}
