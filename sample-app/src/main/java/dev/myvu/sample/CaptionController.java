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

import dev.myvu.sdk.util.SdkLog;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Live captions: the PHONE's microphone listens, Android turns the speech into
 * text, and the newest words are handed to the caller to put on the lens.
 *
 * Android's recogniser stops after each pause, so this starts it again until
 * {@link #stop} is called. Main thread only.
 */
final class CaptionController {

    interface Listener {
        /** A short, plain sentence about what is going on. */
        void onCaptionStatus(String status);
        /** The text that should be visible right now. */
        void onCaptionText(String text);
        void onCaptionsStopped(String why);
    }

    /** The lens is slow to redraw, so changes are bundled. */
    private static final long MIN_UPDATE_GAP_MS = 700;
    private static final int MAX_FAILURES = 5;
    /** An error this soon after starting means the recogniser is not really working. */
    private static final long INSTANT_ERROR_MS = 700;

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private SpeechRecognizer recognizer;
    private CaptionWindow window = new CaptionWindow();
    private boolean running;
    private boolean onPhone;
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
            recognizer.startListening(request());
        } catch (RuntimeException e) {
            SdkLog.error("captions: could not start the recogniser", e);
            stop("This phone's speech engine would not start.");
        }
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
            recognizer.triggerModelDownload(request(), context.getMainExecutor(),
                    new ModelDownloadListener() {
                        @Override
                        public void onProgress(int percent) {
                            if (running) {
                                listener.onCaptionStatus(
                                        "Getting your phone's speech pack: " + percent + "%");
                            }
                        }

                        @Override
                        public void onSuccess() {
                            dropRecognizer();
                            listenAgain(300);
                        }

                        @Override
                        public void onScheduled() {
                            stop("Your phone will download its speech pack soon. "
                                    + "Try again in a few minutes.");
                        }

                        @Override
                        public void onError(int error) {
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
