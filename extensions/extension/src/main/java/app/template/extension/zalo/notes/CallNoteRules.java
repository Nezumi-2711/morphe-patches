package app.template.extension.zalo.notes;

/** What the call screen's note button shows and does; no Android types, so it is unit tested. */
final class CallNoteRules {
    private CallNoteRules() { }

    enum Button { HIDDEN, EMPTY, NOTE }

    enum Tap { NOTHING, PANEL, EDITOR, ANSWER_FIRST }

    static Button button(boolean enabled, String threadId, boolean lockedChat, boolean hasNote) {
        if (!enabled || threadId == null || lockedChat) return Button.HIDDEN;
        return hasNote ? Button.NOTE : Button.EMPTY;
    }

    static Tap tap(Button button, boolean ringing) {
        if (button == Button.NOTE) return Tap.PANEL;
        if (button == Button.EMPTY) return ringing ? Tap.ANSWER_FIRST : Tap.EDITOR;
        return Tap.NOTHING;
    }

    /** 1-1 call model (u8t): states 1..3 precede the answer, 4 is accepted, 5 connected, 0 and 6 ended. */
    static boolean ringing(int state, boolean outgoing) {
        return !outgoing && state >= 1 && state <= 3;
    }

    static boolean live(int state) {
        return state >= 1 && state <= 5;
    }

    /** Group call model (g5c): 3 is the incoming ring; joining a running call starts at 1. */
    static boolean groupRinging(int state, boolean outgoing) {
        return !outgoing && state == 3;
    }

    static boolean groupLive(boolean valid, int state) {
        return valid && state != 0 && state != 6;
    }

    static String userThread(long uid) {
        return uid > 0 ? String.valueOf(uid) : null;
    }

    /** {@code group_<id>}, or null for a call outside a saved group. */
    static String groupThread(int groupId) {
        return groupId > 0 ? "group_" + groupId : null;
    }

    /** The conversation of the current call, kept while Zalo tears the call down. */
    static final class Tracker {
        private long callId;
        private boolean seen;
        private String threadId;

        /** Feeds one reading of a live call; true when a different call than the previous one started. */
        boolean update(long id, String thread) {
            boolean newCall = !seen || id != callId;
            if (newCall) {
                seen = true;
                callId = id;
                threadId = null;
            }
            if (thread != null) threadId = thread;
            return newCall;
        }

        String threadId() {
            return threadId;
        }
    }
}
