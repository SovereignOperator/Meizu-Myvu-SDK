package dev.myvu.sample;

/**
 * Decides which part of a running conversation is on the lens.
 *
 * The lens only fits a few lines, so this keeps the newest words. The visible
 * part does not slide forward with every word, which would make all the text
 * shift constantly: it stays put while new words are added at the end, and jumps
 * forward once when it is full.
 */
final class CaptionWindow {

    /** Longest text shown at once. */
    static final int MAX_CHARS = 140;
    /** How much of the newest text stays visible after a jump. */
    static final int KEEP_CHARS = 70;
    /** Finished text kept in memory; anything older is forgotten. */
    private static final int HISTORY_CHARS = 2000;

    private final StringBuilder finished = new StringBuilder();
    private String live = "";
    private int start;

    /** The current, still changing guess for the sentence being spoken. */
    void setLive(String text) {
        live = clean(text);
    }

    /** The recogniser is done with a sentence, so it will not change any more. */
    void finish(String text) {
        String t = clean(text);
        live = "";
        if (t.isEmpty()) return;
        if (finished.length() > 0) finished.append('\n');
        finished.append(t);
        int extra = finished.length() - HISTORY_CHARS;
        if (extra > 0) {
            finished.delete(0, extra);
            start = Math.max(0, start - extra);
        }
    }

    /** Keeps what was heard so far when the recogniser stops mid-sentence. */
    void finishLive() {
        finish(live);
    }

    String text() {
        String all = finished.toString();
        if (!live.isEmpty()) all = all.isEmpty() ? live : all + '\n' + live;
        // A revised guess can be shorter than the last one.
        if (start > all.length()) start = 0;
        if (all.length() - start > MAX_CHARS) start = nextWord(all, all.length() - KEEP_CHARS);
        return all.substring(start).trim();
    }

    boolean isEmpty() {
        return finished.length() == 0 && live.isEmpty();
    }

    /** The first word that begins at or after {@code from}, so no word is cut in half. */
    private static int nextWord(String s, int from) {
        for (int i = from; i < s.length() - 1; i++) {
            if (Character.isWhitespace(s.charAt(i))) return i + 1;
        }
        return from; // one very long word; cutting it beats showing nothing
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }
}
