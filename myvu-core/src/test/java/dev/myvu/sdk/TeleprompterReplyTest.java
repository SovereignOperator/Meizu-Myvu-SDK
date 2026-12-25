package dev.myvu.sdk;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.myvu.sdk.app.feature.Teleprompter;

import org.junit.Test;

public class TeleprompterReplyTest {

    @Test
    public void recognisesThePrompterReplies() {
        // Relay bodies are protobuf with the JSON embedded inside.
        String started = "\u0012\u0014com.upuphone.ar.tici\"{\"action\":\"tici\","
                + "\"data\":{\"action\":\"glass_tici_started\"}}";
        String content = "\u0012\u0014com.upuphone.ar.tici\"{\"action\":\"tici\","
                + "\"data\":{\"action\":\"send_content_reply\"}}";
        assertTrue(Teleprompter.isStarted(started));
        assertFalse(Teleprompter.isContentReply(started));
        assertTrue(Teleprompter.isContentReply(content));
        assertFalse(Teleprompter.isStarted(content));
        assertFalse(Teleprompter.isStarted(null));
        assertFalse(Teleprompter.isContentReply("{\"action\":\"weather\"}"));
    }
}
