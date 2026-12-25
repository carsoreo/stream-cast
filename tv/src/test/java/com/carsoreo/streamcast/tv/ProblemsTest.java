package com.carsoreo.streamcast.tv;

import androidx.media3.common.PlaybackException;

import com.carsoreo.streamcast.link.Recovery.Problem;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ProblemsTest {

    @Test
    public void sorted() {
        assertEquals(Problem.REFUSED, Problems.of(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 410));
        assertEquals(Problem.NETWORK, Problems.of(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 503));
        assertEquals(Problem.NETWORK, Problems.of(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, 0));
        assertEquals(Problem.BEHIND_LIVE, Problems.of(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW, 0));
        assertEquals(Problem.NOT_VIDEO, Problems.of(PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, 0));
        assertEquals(Problem.NOT_VIDEO, Problems.of(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, 0));
        assertEquals(Problem.DECODER, Problems.of(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, 0));
        assertEquals(Problem.FORMAT, Problems.of(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, 0));
        assertEquals(Problem.PROTECTED, Problems.of(PlaybackException.ERROR_CODE_DRM_UNSPECIFIED, 0));
        assertEquals(Problem.OTHER, Problems.of(PlaybackException.ERROR_CODE_UNSPECIFIED, 0));
    }
}
