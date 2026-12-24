package com.carsoreo.streamcast.tv;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSchemeDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.HttpUtil;

import com.carsoreo.streamcast.link.Fetch;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Loads playlists, keys and segments, each with the headers for its host. */
final class StreamSource extends BaseDataSource {

    /** Called in a loading thread, before the player has used up its buffer. */
    interface Refusal {
        void refused(int status);
    }

    static final class Factory implements DataSource.Factory {
        private final Fetch.Headers headers;
        private final Refusal refusal;

        Factory(Fetch.Headers headers, Refusal refusal) {
            this.headers = headers;
            this.refusal = refusal;
        }

        @Override
        public StreamSource createDataSource() {
            return new StreamSource(headers, refusal);
        }
    }

    private final Fetch.Headers headers;
    private final Refusal refusal;
    private DataSpec spec;
    private Fetch.Answer answer;
    private long left;
    private boolean started;
    /** For a key or the like that stands in the playlist itself. */
    private DataSource inline;

    private StreamSource(Fetch.Headers headers, Refusal refusal) {
        super(true);
        this.headers = headers;
        this.refusal = refusal;
    }

    @Override
    public long open(DataSpec spec) throws IOException {
        if (DataSchemeDataSource.SCHEME_DATA.equals(spec.uri.getScheme())) {
            inline = new DataSchemeDataSource();
            return inline.open(spec);
        }
        this.spec = spec;
        transferInitializing(spec);
        try {
            answer = Fetch.get(spec.uri.toString(), headers, HttpUtil.buildRangeRequestHeader(spec.position, spec.length));
        } catch (IOException e) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, spec, HttpDataSource.HttpDataSourceException.TYPE_OPEN);
        }
        if (answer.status < 200 || answer.status > 299) {
            int status = answer.status;
            Map<String, List<String>> received = answer.headers;
            boolean atTheEnd = status == 416 && spec.position == HttpUtil.getDocumentSize(answer.header("Content-Range"));
            if (atTheEnd) {
                left = 0;
                started = true;
                transferStarted(spec);
                return spec.length == C.LENGTH_UNSET ? 0 : spec.length;
            }
            closeAnswer();
            if (status == 401 || status == 403 || status == 410) refusal.refused(status);
            throw new HttpDataSource.InvalidResponseCodeException(status, null,
                    status == 416 ? new DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) : null, received, spec, new byte[0]);
        }
        // A server that does not know ranges sends everything.
        long skip = answer.status == 200 ? spec.position : 0;
        if (spec.length != C.LENGTH_UNSET) left = spec.length;
        else left = answer.length < 0 ? C.LENGTH_UNSET : answer.length - skip;
        started = true;
        transferStarted(spec);
        try {
            skip(skip);
        } catch (IOException e) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, spec, HttpDataSource.HttpDataSourceException.TYPE_OPEN);
        }
        return left;
    }

    private void skip(long bytes) throws IOException {
        byte[] buffer = new byte[16_384];
        while (bytes > 0) {
            int n = answer.body.read(buffer, 0, (int) Math.min(buffer.length, bytes));
            if (n < 0) throw new DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE);
            bytes -= n;
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (inline != null) return inline.read(buffer, offset, length);
        if (length == 0) return 0;
        if (left == 0) return C.RESULT_END_OF_INPUT;
        int n;
        try {
            n = answer.body.read(buffer, offset, left == C.LENGTH_UNSET ? length : (int) Math.min(length, left));
        } catch (IOException e) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, spec, HttpDataSource.HttpDataSourceException.TYPE_READ);
        }
        if (n < 0) return C.RESULT_END_OF_INPUT;
        if (left != C.LENGTH_UNSET) left -= n;
        bytesTransferred(n);
        return n;
    }

    /** Where the playlist came from in the end: relative links count from there. */
    @Override
    public Uri getUri() {
        if (inline != null) return inline.getUri();
        return answer == null ? null : Uri.parse(answer.url);
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return answer == null ? Collections.emptyMap() : answer.headers;
    }

    @Override
    public void close() throws IOException {
        if (inline != null) inline.close();
        inline = null;
        closeAnswer();
        if (started) {
            started = false;
            transferEnded();
        }
    }

    private void closeAnswer() {
        if (answer != null) answer.close();
        answer = null;
    }
}
