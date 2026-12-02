package tv.inkonab.app;

import android.content.Context;

import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;

import java.util.concurrent.TimeUnit;

import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;

/**
 * How the players read streams, shared by the full-screen player and multiview.
 *
 * - OkHttp instead of Android's HttpURLConnection: one connection pool for the whole app (HLS
 *   segments and channel changes reuse open connections), HTTP/2 where the server has it,
 *   https ↔ http redirects, and a dropped connection retried once by itself.
 * - MPEG-TS channels start on the first picture the stream sends instead of waiting for a full
 *   key frame (some providers send one only every few seconds), and DTS in TS is read.
 * - Films without an index (some MKV / TS / MP3 files) can still be seeked.
 * - The buffer is capped by the app's memory: ExoPlayer keeps it in the Java heap, and 2 minutes
 *   of a high-bitrate channel can be more than a cheap TV box allows.
 */
final class Streams {
    static final String USER_AGENT = "InkonabTV/1.0 (Android)";
    private static OkHttpClient client;

    private Streams() {}

    static synchronized OkHttpClient client() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true) // the provider redirects HTTPS → HTTP
                .retryOnConnectionFailure(true)
                .connectionPool(new ConnectionPool(10, 5, TimeUnit.MINUTES))
                .build();
        }
        return client;
    }

    static DataSource.Factory dataSource(Context context) {
        return new DefaultDataSource.Factory(context,
            new OkHttpDataSource.Factory(client()).setUserAgent(USER_AGENT));
    }

    static DefaultExtractorsFactory extractors() {
        return new DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
                | DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS)
            .setConstantBitrateSeekingEnabled(true);
    }

    static DefaultMediaSourceFactory mediaSources(Context context) {
        return new DefaultMediaSourceFactory(dataSource(context), extractors());
    }

    /**
     * Buffer: up to `maxMs` ahead, but never more than `share` of the app's memory (between 24 and
     * 160 MB). Past that, loading waits for playback to use some of it.
     */
    static DefaultLoadControl buffers(int minMs, int maxMs, int startMs, int afterFreezeMs, int share) {
        long heap = Runtime.getRuntime().maxMemory();
        int bytes = (int) Math.max(24L << 20, Math.min(160L << 20, heap / share));
        return new DefaultLoadControl.Builder()
            .setBufferDurationsMs(minMs, maxMs, startMs, afterFreezeMs)
            .setTargetBufferBytes(bytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build();
    }
}
