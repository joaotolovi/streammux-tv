package stream.streammux.tv

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import com.nuvio.tv.ui.screens.player.AspectMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelTest {
    @Test
    fun `another speed or a stretched picture goes the ordinary way`() {
        assertTrue(Tunnel.fits(1f, AspectMode.ORIGINAL))
        assertFalse(Tunnel.fits(1.25f, AspectMode.ORIGINAL))
        assertFalse(Tunnel.fits(1f, AspectMode.CINEMA_ZOOM))
    }

    @Test
    fun `only errors of the TV start the film again`() {
        assertTrue(Tunnel.mayCause(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertTrue(Tunnel.mayCause(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertTrue(Tunnel.mayCause(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertTrue(Tunnel.mayCause(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
        assertFalse(Tunnel.mayCause(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertFalse(Tunnel.mayCause(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED))
    }

    @Test
    fun `the TV hears the film's rate unless the app changes the screen itself`() {
        assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS, Tunnel.rateHint(appChangesRate = false))
        assertEquals(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF, Tunnel.rateHint(appChangesRate = true))
    }
}
