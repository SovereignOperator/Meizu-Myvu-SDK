package dev.myvu.sample;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CaptionWindowTest {

    @Test
    public void growsWhileSomeoneIsTalking() {
        CaptionWindow w = new CaptionWindow();
        assertTrue(w.isEmpty());
        w.setLive("hello");
        w.setLive("hello there");
        assertEquals("hello there", w.text());
        w.finish("Hello there.");
        w.setLive("how are");
        assertEquals("Hello there.\nhow are", w.text());
        assertFalse(w.isEmpty());
    }

    @Test
    public void newestWordsAreAlwaysVisibleAndNeverCutInHalf() {
        CaptionWindow w = new CaptionWindow();
        StringBuilder said = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            said.append(i == 0 ? "" : " ").append("word").append(i);
            w.setLive(said.toString());
            String shown = w.text();
            assertTrue(shown.length() <= CaptionWindow.MAX_CHARS);
            assertTrue(shown, shown.endsWith("word" + i));
            assertTrue(shown, shown.startsWith("word"));
        }
    }

    @Test
    public void textStaysPutBetweenJumps() {
        CaptionWindow w = new CaptionWindow();
        StringBuilder said = new StringBuilder();
        String before = null;
        int jumps = 0;
        for (int i = 0; i < 200; i++) {
            said.append(i == 0 ? "" : " ").append("abcd");
            w.setLive(said.toString());
            String shown = w.text();
            if (before != null && !shown.startsWith(before)) jumps++;
            before = shown;
        }
        // 1000 characters with 65 new ones per jump: about 14, not 200.
        assertTrue("jumped " + jumps + " times", jumps > 5 && jumps < 20);
    }

    @Test
    public void startsAtASentenceWhenItCan() {
        CaptionWindow w = new CaptionWindow();
        w.finish("Hello there. This is a test of live captions on my glasses.");
        w.text();
        String second = "I would like to see whether every word arrives after a pause";
        for (int i = 1; i <= second.length(); i++) {
            w.setLive(second.substring(0, i));
            String shown = w.text();
            assertTrue(shown, shown.startsWith("Hello there.") || shown.startsWith("I would like"));
        }
        assertEquals(second, w.text());
    }

    @Test
    public void keepsTheLastSentenceWhileTheNextOneBegins() {
        CaptionWindow w = new CaptionWindow();
        w.finish("This first sentence is long enough to push everything out of the window soon.");
        w.text();
        w.finish("Here is the second one.");
        w.text();
        w.setLive("And a third");
        assertEquals("Here is the second one.\nAnd a third", w.text());
    }

    @Test
    public void survivesARevisedShorterGuess() {
        CaptionWindow w = new CaptionWindow();
        StringBuilder longText = new StringBuilder("one");
        while (longText.length() < 300) longText.append(" more words");
        w.setLive(longText.toString());
        w.text();
        w.setLive("short");
        assertEquals("short", w.text());
    }

    @Test
    public void keepsTheSentenceWhenTheRecogniserGivesUp() {
        CaptionWindow w = new CaptionWindow();
        w.setLive("half a sentence");
        w.finishLive();
        w.finishLive();
        assertEquals("half a sentence", w.text());
    }

    @Test
    public void hourLongTalkStaysBounded() {
        CaptionWindow w = new CaptionWindow();
        for (int i = 0; i < 5000; i++) {
            w.finish("Sentence number " + i + " is over.");
            String shown = w.text();
            assertTrue(shown.length() <= CaptionWindow.MAX_CHARS);
            assertTrue(shown, shown.endsWith("Sentence number " + i + " is over."));
        }
    }

    @Test
    public void oneEndlessWordDoesNotBreakIt() {
        CaptionWindow w = new CaptionWindow();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 500; i++) s.append('x');
        w.setLive(s.toString());
        assertFalse(w.text().isEmpty());
        assertTrue(w.text().length() <= CaptionWindow.MAX_CHARS);
    }
}
