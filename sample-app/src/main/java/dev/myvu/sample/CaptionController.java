package dev.myvu.sample;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.ModelDownloadListener;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import androidx.annotation.NonNull;

import dev.myvu.sdk.util.SdkLog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Live captions: the PHONE's microphone listens, Android turns the speech into
 * text, and the newest words are handed to the caller to put on the lens.
 *
 * It prefers to record by itself and feed the speech engine without a break
 * ({@link MicFeed}). If the engine cannot do that, it falls back to letting the
 * engine use the microphone, which stops after each pause and has to be started
 * again. Main thread only.
 */
final class CaptionController {

    interface Listener {
        /** A short, plain sentence about what is going on. */
        void onCaptionStatus(String status);
        /** The text that should be visible right now. */
        void onCaptionText(String text);
        void onCaptionsStopped(String why);
    }

    /** The words change many times a second; that is more than anyone can read. */
    private static final long MIN_UPDATE_GAP_MS = 300;
    private static final int MAX_FAILURES = 5;
    /** Somebody talked this long without a single word coming back: it is not working. */
    private static final int DEAF_AFTER_LOUD_MS = 6000;
    private static final long DEAF_CHECK_MS = 1000;
    /** A speech pack download that shows no sign of life for this long needs the user. */
    private static final long DOWNLOAD_SILENCE_MS = 20000;
    /** An error this soon after starting means the recogniser is not really working. */
    private static final long INSTANT_ERROR_MS = 700;

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private SpeechRecognizer recognizer;
    private CaptionWindow window = new CaptionWindow();
    private boolean running;
    private boolean onPhone;
    private MicFeed mic;
    /** Cleared for good once the engine shows it cannot listen without breaks. */
    private boolean canFeed = Build.VERSION.SDK_INT >= 33;
    private boolean heardWords;
    /** Times in a row that feeding the engine failed before any word came back. */
    private int feedFailures;
    /** The standard service is asked to work offline first; cleared if it cannot. */
    private boolean preferOffline;
    private int failures;
    private long startedAt;
    private String lastShown = "";
    private long lastShownAt;

    private final Runnable listen = new Runnable() {
        @Override
        public void run() {
            listenNow();
        }
    };
    private final Runnable show = new Runnable() {
        @Override
        public void run() {
            showNow();
        }
    };

    /** Switches to the simple way of listening if feeding the engine gets us nothing. */
    private final Runnable deafCheck = new Runnable() {
        @Override
        public void run() {
            if (!running || mic == null || heardWords) return;
            if (mic.loudMs() >= DEAF_AFTER_LOUD_MS) {
                stopFeeding("no words after " + mic.loudMs() / 1000 + "s of sound");
                listenAgain(200);
            } else {
                main.postDelayed(this, DEAF_CHECK_MS);
            }
        }
    };

    /** Some phones only ask permission to download when captions start again. */
    private final Runnable downloadStuck = new Runnable() {
        @Override
        public void run() {
            stop("Your phone needs its speech pack. Tap Start captions again, "
                    + "and tap Download if it asks.");
        }
    };

    CaptionController(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    /** True when this phone can turn speech into text without sending it anywhere. */
    static boolean canStayOnPhone(Context context) {
        return Build.VERSION.SDK_INT >= 31
                && SpeechRecognizer.isOnDeviceRecognitionAvailable(context);
    }

    static boolean isAvailable(Context context) {
        return canStayOnPhone(context) || SpeechRecognizer.isRecognitionAvailable(context);
    }

    boolean isRunning() {
        return running;
    }

    /** What is on the lens now, for showing it again after a reconnect. */
    String currentText() {
        return window.isEmpty() ? "Listening..." : window.text();
    }

    /**
     * @param stayOnPhone use only the on-phone recogniser. False means the user
     *                    agreed to the standard speech service.
     */
    void start(boolean stayOnPhone) {
        if (running) return;
        running = true;
        onPhone = stayOnPhone;
        preferOffline = !stayOnPhone;
        failures = 0;
        window = new CaptionWindow();
        lastShown = "";
        listenNow();
    }

    void stop(String why) {
        if (!running) return;
        running = false;
        main.removeCallbacks(listen);
        main.removeCallbacks(show);
        main.removeCallbacks(downloadStuck);
        dropRecognizer();
        SdkLog.log("captions stopped: " + why);
        listener.onCaptionsStopped(why);
    }

    // ---------------------------------------------------------- listening

    private void listenNow() {
        if (!running) return;
        try {
            if (recognizer == null) {
                recognizer = onPhone && Build.VERSION.SDK_INT >= 31
                        ? SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                        : SpeechRecognizer.createSpeechRecognizer(context);
                recognizer.setRecognitionListener(callbacks);
            }
            startedAt = SystemClock.elapsedRealtime();
            Intent request = request();
            if (canFeed && onPhone) feed(request);
            SdkLog.log("captions: listening " + (mic != null ? "without breaks" : "phrase by phrase"));
            recognizer.startListening(request);
        } catch (IOException | RuntimeException e) {
            SdkLog.error("captions: could not start the recogniser", e);
            stop("This phone's speech engine would not start.");
        }
    }

    /** Adds our own microphone recording to the request, as one endless sentence stream. */
    private void feed(Intent request) throws IOException {
        if (Build.VERSION.SDK_INT < 33) return;
        dropMic();
        heardWords = false;
        mic = new MicFeed();
        request.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, mic.audio())
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, MicFeed.ENCODING)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, MicFeed.SAMPLE_RATE)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION,
                        RecognizerIntent.EXTRA_AUDIO_SOURCE);
        mic.start();
        main.removeCallbacks(deafCheck);
        main.postDelayed(deafCheck, DEAF_CHECK_MS);
    }

    private void dropMic() {
        main.removeCallbacks(deafCheck);
        if (mic != null) mic.finish();
        mic = null;
    }

    private void stopFeeding(String why) {
        SdkLog.warn("captions: listening phrase by phrase from now on (" + why + ")");
        canFeed = false;
        dropRecognizer();
    }

    private Intent request() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                        Locale.getDefault().toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        if (preferOffline) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        if (Build.VERSION.SDK_INT >= 33) {
            // Punctuation, as long as it does not slow the captions down.
            i.putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                    RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY);
        }
        return i;
    }

    private void listenAgain(long delayMs) {
        main.removeCallbacks(listen);
        if (running) main.postDelayed(listen, delayMs);
    }

    private void dropRecognizer() {
        dropMic();
        if (recognizer == null) return;
        try {
            recognizer.cancel();
            recognizer.destroy();
        } catch (RuntimeException ignored) {
            // Already gone.
        }
        recognizer = null;
    }

    private final RecognitionListener callbacks = new RecognitionListener() {
        @Override
        public void onReadyForSpeech(Bundle params) {
            if (running) {
                listener.onCaptionStatus(onPhone
                        ? "Listening. Your voice stays on this phone."
                        : "Listening with your phone's standard speech service.");
            }
        }

        @Override
        public void onPartialResults(Bundle partial) {
            String text = best(partial);
            if (!running || text.isEmpty()) return;
            failures = 0;
            feedFailures = 0;
            heardWords = true;
            window.setLive(text);
            showSoon();
        }

        @Override
        public void onResults(Bundle results) {
            if (!running) return;
            String text = best(results);
            failures = 0;
            // Some engines send an empty final result after good partial ones.
            if (text.isEmpty()) window.finishLive(); else window.finish(text);
            showSoon();
            listenAgain(50);
        }

        /** One finished sentence while we feed the engine; it keeps listening. */
        @Override
        public void onSegmentResults(@NonNull Bundle results) {
            if (!running) return;
            String text = best(results);
            failures = 0;
            if (text.isEmpty()) window.finishLive(); else window.finish(text);
            showSoon();
        }

        @Override
        public void onEndOfSegmentedSession() {
            if (!running) return;
            window.finishLive();
            dropMic();
            listenAgain(50);
        }

        @Override
        public void onError(int error) {
            if (running) handleError(error);
        }

        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int eventType, Bundle params) { }
    };

    private static String best(Bundle b) {
        if (b == null) return "";
        ArrayList<String> all = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String first = all == null || all.isEmpty() ? null : all.get(0);
        return first == null ? "" : first.trim();
    }

    // ------------------------------------------------------------- errors

    private void handleError(int error) {
        window.finishLive();
        boolean fed = mic != null;
        dropMic();
        if (fed && !heardWords && refusesOurRecording(error)) {
            // Once can be a hiccup from the last session; twice is how this engine is.
            if (++feedFailures >= 2) {
                stopFeeding("speech error " + error);
            } else {
                SdkLog.warn("captions: speech error " + error + ", trying again");
                dropRecognizer();
            }
            listenAgain(400);
            return;
        }
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                // Just a quiet moment, unless it happens the instant we start.
                if (SystemClock.elapsedRealtime() - startedAt > INSTANT_ERROR_MS) {
                    listenAgain(100);
                    return;
                }
                break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                stop("Captions need the microphone permission.");
                return;
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
                if (onPhone) {
                    downloadSpeechPack();
                } else if (preferOffline) {
                    // The user already agreed to the standard service.
                    preferOffline = false;
                    listenAgain(200);
                } else {
                    stop("Speech recognition does not support this phone's language.");
                }
                return;
            default:
                break;
        }
        SdkLog.warn("captions: speech error " + error);
        if (++failures >= MAX_FAILURES) {
            stop("Speech recognition keeps failing (error " + error + ").");
            return;
        }
        // Start clean; these errors usually leave the old recogniser unusable.
        dropRecognizer();
        listenAgain(500L * failures);
    }

    /** Whether an error right after starting means the engine can't use {@link MicFeed}. */
    private boolean refusesOurRecording(int error) {
        long age = SystemClock.elapsedRealtime() - startedAt;
        switch (error) {
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return false;
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return age < 1000; // later it only means nobody is talking
            default:
                return age < 5000;
        }
    }

    private void downloadSpeechPack() {
        if (Build.VERSION.SDK_INT < 33 || recognizer == null) {
            stop("This phone has no speech pack for its language.");
            return;
        }
        try {
            if (Build.VERSION.SDK_INT < 34) {
                recognizer.triggerModelDownload(request());
                stop("Your phone is getting its speech pack. Try again in a few minutes.");
                return;
            }
            listener.onCaptionStatus("Getting your phone's speech pack. This happens once.");
            main.postDelayed(downloadStuck, DOWNLOAD_SILENCE_MS);
            // Answers can arrive long after captions were restarted; those are ignored.
            final SpeechRecognizer asked = recognizer;
            recognizer.triggerModelDownload(request(), context.getMainExecutor(),
                    new ModelDownloadListener() {
                        @Override
                        public void onProgress(int percent) {
                            if (running && recognizer == asked) {
                                main.removeCallbacks(downloadStuck);
                                listener.onCaptionStatus(
                                        "Getting your phone's speech pack: " + percent + "%");
                            }
                        }

                        @Override
                        public void onSuccess() {
                            if (!running || recognizer != asked) return;
                            main.removeCallbacks(downloadStuck);
                            dropRecognizer();
                            listenAgain(300);
                        }

                        @Override
                        public void onScheduled() {
                            if (recognizer != asked) return;
                            stop("Your phone will download its speech pack soon. "
                                    + "Try again in a few minutes.");
                        }

                        @Override
                        public void onError(int error) {
                            if (recognizer != asked) return;
                            stop("The speech pack did not download (error " + error + ").");
                        }
                    });
        } catch (RuntimeException e) {
            SdkLog.error("captions: speech pack download failed", e);
            stop("The speech pack could not be downloaded.");
        }
    }

    // ------------------------------------------------------------ showing

    private void showSoon() {
        main.removeCallbacks(show);
        long wait = lastShownAt + MIN_UPDATE_GAP_MS - SystemClock.elapsedRealtime();
        if (wait <= 0) showNow(); else main.postDelayed(show, wait);
    }

    private void showNow() {
        String text = window.text();
        if (!running || text.isEmpty() || text.equals(lastShown)) return;
        lastShown = text;
        lastShownAt = SystemClock.elapsedRealtime();
        listener.onCaptionText(text);
    }
}
