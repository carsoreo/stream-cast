package com.carsoreo.streamcast.tv;

import androidx.media3.common.PlaybackException;

import com.carsoreo.streamcast.link.Recovery;
import com.carsoreo.streamcast.link.Recovery.Problem;

/** Sorts the player's errors. */
final class Problems {

    private Problems() {
    }

    /** @param status of the answer that caused it, 0 when there was none */
    static Problem of(int code, int status) {
        if (code == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return Problem.BEHIND_LIVE;
        if (status >= 400) return Recovery.ofStatus(status);
        if (code >= 6000 && code < 7000) return Problem.PROTECTED;
        switch (code) {
            case PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED:
                return Problem.NOT_VIDEO;
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
                return Problem.DECODER;
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
                return Problem.FORMAT;
            default:
                return code >= 2000 && code < 3000 ? Problem.NETWORK : Problem.OTHER;
        }
    }
}
