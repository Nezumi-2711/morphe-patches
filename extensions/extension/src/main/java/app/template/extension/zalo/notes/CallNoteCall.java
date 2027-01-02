package app.template.extension.zalo.notes;

import android.content.Context;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;

/** One reading of Zalo's current call (26.12.01 names, verified when patching). */
final class CallNoteCall {
    private static final String TAG = "CallNoteCall";

    final boolean live;
    final boolean ringing;
    /** Group only: ringing or dialing, when Zalo has not shown its top controls yet. */
    final boolean connecting;
    final long callId;
    final String threadId;
    final String name;

    private CallNoteCall(boolean live, boolean ringing, boolean connecting, long callId, String threadId, String name) {
        this.live = live;
        this.ringing = ringing;
        this.connecting = connecting;
        this.callId = callId;
        this.threadId = threadId;
        this.name = name;
    }

    /** Null when the call model cannot be read. */
    static CallNoteCall read(Context context, boolean group) {
        try {
            return group ? readGroup(context.getClassLoader()) : readSingle(context.getClassLoader());
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "call state unavailable", failure);
            return null;
        }
    }

    /** sgw.d().c() is the u8t of the 1-1 call: n peer uid, b state, T outgoing, o call id, d() name. */
    private static CallNoteCall readSingle(ClassLoader loader) throws ReflectiveOperationException {
        Object callback = Class.forName("sgw", false, loader).getMethod("d").invoke(null);
        Object call = callback == null ? null : callback.getClass().getMethod("c").invoke(callback);
        if (call == null) return null;
        Class<?> type = call.getClass();
        int state = type.getField("b").getInt(call);
        boolean outgoing = type.getField("T").getBoolean(call);
        Object name = type.getMethod("d").invoke(call);
        return new CallNoteCall(CallNoteRules.live(state), CallNoteRules.ringing(state, outgoing), false,
            type.getField("o").getInt(call), CallNoteRules.userThread(type.getField("n").getLong(call)),
            name instanceof String ? (String) name : null);
    }

    /** p2w.a.a() is the g5c of the group call: d group id, c call id, H state, I valid, J outgoing, j name. */
    private static CallNoteCall readGroup(ClassLoader loader) throws ReflectiveOperationException {
        Object holder = Class.forName("p2w", true, loader).getField("a").get(null);
        Object call = holder == null ? null : holder.getClass().getMethod("a").invoke(holder);
        if (call == null) return null;
        Class<?> type = call.getClass();
        int state = type.getField("H").getInt(call);
        boolean outgoing = type.getField("J").getBoolean(call);
        Object name = type.getField("j").get(call);
        return new CallNoteCall(CallNoteRules.groupLive(type.getField("I").getBoolean(call), state),
            CallNoteRules.groupRinging(state, outgoing), state == 1 || state == 3 || state == 4,
            type.getField("c").getInt(call), CallNoteRules.groupThread(type.getField("d").getInt(call)),
            name instanceof String ? (String) name : null);
    }
}
