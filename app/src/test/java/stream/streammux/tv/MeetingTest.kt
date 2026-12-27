package stream.streammux.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import stream.streammux.tv.Meeting.Next

class MeetingTest {
    private val lag = Meeting.LAG_MS

    @Test
    fun `the film waits for its scene and takes over on it`() {
        assertEquals(Next.Wait, Meeting.next(scene = 50_000, at = 60_000, upTo = 90_000, lag = lag, seeks = 0))
        assertEquals(Next.Now, Meeting.next(scene = 60_000 - lag, at = 60_000, upTo = 90_000, lag = lag, seeks = 0))
        assertEquals(Next.Now, Meeting.next(scene = 60_000 - lag + 100, at = 60_000, upTo = 90_000, lag = lag, seeks = 0))
    }

    @Test
    fun `it never takes over with too little of it here`() {
        assertEquals(Next.Wait, Meeting.next(scene = 60_000 - lag, at = 60_000, upTo = 63_000, lag = lag, seeks = 0))
    }

    @Test
    fun `passed by, it goes to a scene a little ahead that it already holds`() {
        assertEquals(Next.Wait, Meeting.next(scene = 70_000, at = 60_000, upTo = 72_000, lag = lag, seeks = 0))
        val seek = Meeting.next(scene = 70_000, at = 60_000, upTo = 90_000, lag = lag, seeks = 0) as Next.Seek
        assertTrue(seek.toMs - lag in 70_100..71_000)
        assertEquals(Next.Now, Meeting.next(scene = seek.toMs - lag, at = seek.toMs, upTo = 90_000, lag = lag, seeks = 1))
    }

    @Test
    fun `it does not chase the scene for ever`() {
        assertEquals(Next.Now, Meeting.next(scene = 70_000, at = 60_000, upTo = 90_000, lag = lag, seeks = 4))
    }

    @Test
    fun `only a TV with memory to spare holds more of a film`() {
        assertEquals(230L, bufferMb(512))
        assertEquals(256L, bufferMb(1024))
        assertNull(bufferMb(256))
        assertNull(bufferMb(192))
    }
}
