package app.template.extension.zalo.chat;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class RecallRedeliveryTest {
    private static Set<String> set(String... keys) {
        return new HashSet<>(Arrays.asList(keys));
    }

    @Test
    public void firstSightIsNotAResend() {
        assertFalse(RecalledMessages.isResentRecall(set("a"), set(), set()));
    }

    @Test
    public void keyStoredByAnEarlierProcessIsAResend() {
        assertTrue(RecalledMessages.isResentRecall(set("a", "b"), set("a"), set()));
    }

    @Test
    public void markedInThisSessionIsNotAResend() {
        assertFalse(RecalledMessages.isResentRecall(set("a"), set("a"), set("a")));
        assertFalse(RecalledMessages.isResentRecall(set("a", "b"), set("a", "b"), set("b")));
        assertFalse(RecalledMessages.isResentRecall(Collections.emptySet(), set("a"), set()));
    }

    @Test
    public void onlyAResendOfAMissingMessageGoesToTheOriginalHandler() {
        assertTrue(RecalledMessages.passToOriginal(true, Boolean.FALSE));
        assertFalse(RecalledMessages.passToOriginal(true, Boolean.TRUE));
        assertFalse(RecalledMessages.passToOriginal(true, null));
        assertFalse(RecalledMessages.passToOriginal(false, Boolean.FALSE));
    }
}
