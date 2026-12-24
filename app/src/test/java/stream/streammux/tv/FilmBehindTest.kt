package stream.streammux.tv

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FilmBehindTest {
    @Test
    fun `only the player of the film itself is held, and once`() {
        val gate = FilmGate(30_000L)
        FilmGate.leave("https://a/film", gate)
        assertSame(gate, FilmGate.take("https://a/film"))
        assertNull(FilmGate.take("https://a/film"))
        FilmGate.leave("https://a/film", gate)
        assertNull(FilmGate.take("https://a/other"))
        assertNull(FilmGate.take("https://a/film"))
    }
}
