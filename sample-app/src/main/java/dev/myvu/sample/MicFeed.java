package dev.myvu.sample;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.ParcelFileDescriptor;

import dev.myvu.sdk.util.SdkLog;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Records this phone's microphone without a break and pipes it to the speech
 * engine. When the engine opens the microphone itself it stops after every pause,
 * beeps, and misses the words spoken while it starts again.
 */
final class MicFeed extends Thread {

    static final int SAMPLE_RATE = 16000;
    static final int ENCODING = AudioFormat.ENCODING_PCM_16BIT;
    private static final int CHUNK_BYTES = SAMPLE_RATE * 2 / 10; // 100ms
    /** Average level that counts as somebody talking nearby. */
    private static final int LOUD = 350;

    private final ParcelFileDescriptor readEnd;
    private final OutputStream out;
    private volatile boolean stopped;
    private volatile int loudMs;

    MicFeed() throws IOException {
        super("caption-mic");
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        readEnd = pipe[0];
        out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
    }

    /** Handed to the speech engine. */
    ParcelFileDescriptor audio() {
        return readEnd;
    }

    /** How much of what was recorded so far was loud enough to be speech. */
    int loudMs() {
        return loudMs;
    }

    void finish() {
        stopped = true;
        // Unblocks a write to an engine that no longer reads.
        try {
            readEnd.close();
        } catch (IOException ignored) {
            // Already closed.
        }
    }

    @SuppressLint("MissingPermission") // The screen asks before captions start.
    @Override
    public void run() {
        AudioRecord mic = null;
        java.io.File test = new java.io.File("/data/data/dev.myvu.sample/files/speech.raw");
        if (test.canRead()) {
            try (java.io.InputStream in = new java.io.FileInputStream(test)) {
                SdkLog.log("TEST: speech from a file");
                byte[] chunk = new byte[CHUNK_BYTES];
                long next = System.currentTimeMillis();
                while (!stopped) {
                    int n = in.read(chunk);
                    if (n <= 0) { java.util.Arrays.fill(chunk, (byte) 0); n = chunk.length; }
                    if (level(chunk, n) > LOUD) loudMs += 100;
                    out.write(chunk, 0, n);
                    next += 100;
                    Thread.sleep(Math.max(0, next - System.currentTimeMillis()));
                }
            } catch (Exception e) {
                SdkLog.log("TEST: file ended " + e);
            } finally {
                try { out.close(); } catch (IOException ignored) { }
            }
            return;
        }
        try {
            int size = Math.max(CHUNK_BYTES * 10, AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, ENCODING));
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, ENCODING, size);
            mic.startRecording();
            byte[] chunk = new byte[CHUNK_BYTES];
            while (!stopped) {
                int n = mic.read(chunk, 0, chunk.length);
                if (n <= 0) {
                    SdkLog.warn("captions: the microphone stopped (" + n + ")");
                    break;
                }
                if (level(chunk, n) > LOUD) loudMs += 100;
                out.write(chunk, 0, n);
            }
        } catch (IOException e) {
            // The engine closed its end; normal when captions stop.
            SdkLog.trace("captions: audio pipe closed");
        } catch (RuntimeException e) {
            SdkLog.error("captions: could not record", e);
        } finally {
            if (mic != null) mic.release();
            try {
                out.close();
            } catch (IOException ignored) {
                // Already closed.
            }
        }
    }

    private static int level(byte[] pcm, int n) {
        long sum = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            sum += Math.abs((short) ((pcm[i] & 0xFF) | (pcm[i + 1] << 8)));
        }
        return n < 2 ? 0 : (int) (sum / (n / 2));
    }
}
