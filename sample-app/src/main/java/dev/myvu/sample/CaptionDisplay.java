package dev.myvu.sample;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import dev.myvu.sdk.ConnectionState;
import dev.myvu.sdk.MyvuClient;
import dev.myvu.sdk.ai.AiProtocol;

import java.util.UUID;

/** Puts caption text on the lens. Main thread only. */
abstract class CaptionDisplay {

    /** Shortest time between two updates. */
    private final long gapMs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String wanted = "";
    private String shown = "";
    private long shownAt;

    private final Runnable update = new Runnable() {
        @Override
        public void run() {
            updateNow();
        }
    };

    CaptionDisplay(long gapMs) {
        this.gapMs = gapMs;
    }

    /** Shows this text as soon as the last update is old enough. */
    final void show(String text) {
        // One paragraph: the prompter dims or hides everything after the first.
        wanted = text.replace('\n', ' ').trim();
        main.removeCallbacks(update);
        long wait = shownAt + gapMs - SystemClock.elapsedRealtime();
        if (wait <= 0) updateNow(); else main.postDelayed(update, wait);
    }

    final void close(String lastWords) {
        main.removeCallbacks(update);
        MyvuClient c = readyClient();
        if (c != null) end(c, lastWords);
        wanted = "";
        shown = "";
    }

    private void updateNow() {
        MyvuClient c = readyClient();
        if (c == null || wanted.isEmpty() || wanted.equals(shown)) return;
        shown = wanted;
        shownAt = SystemClock.elapsedRealtime();
        send(c, wanted);
    }

    private static MyvuClient readyClient() {
        MyvuClient c = MyvuService.client();
        return c != null && c.state() == ConnectionState.READY ? c : null;
    }

    abstract void send(MyvuClient c, String text);

    abstract void end(MyvuClient c, String lastWords);

    /**
     * Opens a fresh prompter card for every change. The prompter ignores a second
     * text for a card that is already open, but opening another one is quick and
     * works every time.
     */
    static final class Cards extends CaptionDisplay {
        private int number;

        Cards() {
            super(2200);
        }

        @Override
        void send(MyvuClient c, String text) {
            // A new title each time, so the glasses never treat it as the same text.
            c.openTeleprompter(text, "Captions" + (++number));
        }

        @Override
        void end(MyvuClient c, String lastWords) {
            send(c, lastWords);
        }
    }

    /**
     * Experimental: the page the glasses' own voice assistant uses while you
     * speak. It is made for text that grows, but nobody has run it for minutes at
     * a time, and it may close by itself.
     */
    static final class Stream extends CaptionDisplay {
        private String session;

        Stream() {
            super(450);
        }

        @Override
        void send(MyvuClient c, String text) {
            if (session == null) {
                session = UUID.randomUUID().toString();
                post(c, AiProtocol.assistantConfig(), "assistant page: settings");
                post(c, AiProtocol.sessionAck(session), "assistant page: open");
                // The page closes after 8 seconds unless it is told someone is talking.
                post(c, AiProtocol.vadStart(session), "assistant page: speech started");
            }
            post(c, AiProtocol.asrResult(session, text, false),
                    "assistant page: " + text.length() + " characters");
        }

        @Override
        void end(MyvuClient c, String lastWords) {
            if (session == null) return;
            post(c, AiProtocol.vadEnd(session), "assistant page: speech ended");
            post(c, AiProtocol.vrState(AiProtocol.VR_CLOSE), "assistant page: close");
            session = null;
        }

        private static void post(MyvuClient c, String json, String logAs) {
            c.sendPrivateAction(json, AiProtocol.PKG, AiProtocol.PKG, logAs);
        }
    }
}
