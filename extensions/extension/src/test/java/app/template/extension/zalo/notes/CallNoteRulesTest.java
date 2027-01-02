package app.template.extension.zalo.notes;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.template.extension.zalo.notes.CallNoteRules.Button;
import app.template.extension.zalo.notes.CallNoteRules.Tap;

public class CallNoteRulesTest {
    @Test
    public void buttonIsHiddenWhenOffUnknownOrLocked() {
        assertEquals(Button.HIDDEN, CallNoteRules.button(false, "1", false, true));
        assertEquals(Button.HIDDEN, CallNoteRules.button(true, null, false, true));
        assertEquals(Button.HIDDEN, CallNoteRules.button(true, "1", true, true));
        assertEquals(Button.HIDDEN, CallNoteRules.button(true, "1", true, false));
        assertEquals(Button.NOTE, CallNoteRules.button(true, "1", false, true));
        assertEquals(Button.EMPTY, CallNoteRules.button(true, "1", false, false));
    }

    @Test
    public void tapFollowsTheNoteAndTheRing() {
        assertEquals(Tap.PANEL, CallNoteRules.tap(Button.NOTE, false));
        assertEquals(Tap.PANEL, CallNoteRules.tap(Button.NOTE, true));
        assertEquals(Tap.EDITOR, CallNoteRules.tap(Button.EMPTY, false));
        assertEquals(Tap.ANSWER_FIRST, CallNoteRules.tap(Button.EMPTY, true));
        assertEquals(Tap.NOTHING, CallNoteRules.tap(Button.HIDDEN, false));
    }

    @Test
    public void onlyAnUnansweredIncomingCallRings() {
        for (int state = 1; state <= 3; state++) assertTrue(CallNoteRules.ringing(state, false));
        for (int state : new int[] { 0, 4, 5, 6 }) assertFalse(CallNoteRules.ringing(state, false));
        for (int state = 0; state <= 6; state++) assertFalse(CallNoteRules.ringing(state, true));
        assertTrue(CallNoteRules.groupRinging(3, false));
        assertFalse(CallNoteRules.groupRinging(3, true));
        assertFalse(CallNoteRules.groupRinging(1, false));
        assertFalse(CallNoteRules.groupRinging(5, false));
    }

    @Test
    public void endedCallsAreNotLive() {
        assertFalse(CallNoteRules.live(0));
        assertFalse(CallNoteRules.live(6));
        assertTrue(CallNoteRules.live(5));
        assertFalse(CallNoteRules.groupLive(false, 5));
        assertFalse(CallNoteRules.groupLive(true, 6));
        assertTrue(CallNoteRules.groupLive(true, 3));
    }

    @Test
    public void unknownIdsGiveNoThread() {
        assertNull(CallNoteRules.userThread(-1));
        assertNull(CallNoteRules.userThread(0));
        assertEquals("42", CallNoteRules.userThread(42));
        assertNull(CallNoteRules.groupThread(0));
        assertEquals("group_7", CallNoteRules.groupThread(7));
    }

    @Test
    public void threadIsKeptForTheCallAndDroppedForTheNext() {
        CallNoteRules.Tracker tracker = new CallNoteRules.Tracker();
        assertTrue(tracker.update(1, null));
        assertNull(tracker.threadId());
        assertFalse(tracker.update(1, "a"));
        // Zalo resets the id during teardown.
        assertFalse(tracker.update(1, null));
        assertEquals("a", tracker.threadId());
        assertTrue(tracker.update(2, null));
        assertNull(tracker.threadId());
        tracker.update(2, "b");
        assertEquals("b", tracker.threadId());
    }
}
