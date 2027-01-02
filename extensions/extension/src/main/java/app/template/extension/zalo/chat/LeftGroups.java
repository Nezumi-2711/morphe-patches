package app.template.extension.zalo.chat;

import android.content.Context;
import android.os.SystemClock;
import android.util.Base64;
import android.view.View;
import android.widget.TextView;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.shared.ZaloEnv;

/**
 * Keeps the history of groups the user left, was removed from, or that were disbanded. Zalo's own
 * "deleted group" record and row stay in charge; only the message wipe is held back.
 *
 * <p>Per account, a thread is {@code left} or {@code other} (departed) or {@code back} (joined again).
 * Any entry protects its messages from every automatic path; only a delete by the user removes it.
 */
public final class LeftGroups {
    private LeftGroups() { }

    private static final String TAG = "LeftGroups";
    private static final Patch PATCH = Patch.KEEP_HISTORY_OF_LEFT_GROUPS;
    private static final String GROUP_PREFIX = "group_";
    static final String LEFT = "left";
    static final String OTHER = "other";
    static final String BACK = "back";
    /** A cleanup this soon after the user deleted the conversation belongs to that delete. */
    private static final long USER_DELETE_WINDOW_MS = 60_000;
    private static final String JOIN_EVENT = "group.join.v2";
    private static final Object LOCK = new Object();

    private static String loadedAccount;
    private static String loadedKey;
    private static Map<String, String> states = new HashMap<>();
    /** Threads the user is leaving themselves, until their record is made. */
    private static final Set<String> leaving = new HashSet<>();
    private static final Map<String, Long> userDeletes = new HashMap<>();
    private static final Map<String, Object> cards = new HashMap<>();
    private static final Map<String, Long> cardTimes = new HashMap<>();
    private static volatile String lockedThread;

    // ---- record and cleanup ----

    /** Start of the deleted-group store ({@code gj7.i}); true skips it, keeping the first record. */
    public static boolean onRecord(String threadId, String type, boolean store) {
        try {
            if (!isGroup(threadId)) return false;
            boolean enabled = enabled();
            if (!store) {
                if (enabled) synchronized (LOCK) { leaving.add(threadId); }
                return false;
            }
            String state = state(threadId);
            if (departed(state) && LeftGroupsBridge.record(threadId) != null) return true;
            if (!keeps(state, enabled, recentlyDeleted(threadId))) return false;
            if (LeftGroupsBridge.isMember(threadId)) keep(threadId);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "record failed", failure);
        }
        return false;
    }

    /** Start of {@code gj7.j}: the group is known again or its record is being deleted. */
    public static void onForget(String threadId) {
        try {
            if (!isGroup(threadId)) return;
            synchronized (LOCK) { leaving.remove(threadId); }
            if (departed(state(threadId))) put(threadId, BACK);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "forget failed", failure);
        }
    }

    /** The user leaves the group: record it, which Zalo does only for removals. */
    public static void onLeave(String threadId) {
        try {
            if (!isGroup(threadId) || !enabled() || recentlyDeleted(threadId)) return;
            synchronized (LOCK) { leaving.add(threadId); }
            LeftGroupsBridge.storeRecord(threadId, "2");
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "leave failed", failure);
        }
    }

    /** The owner disbands the group ({@code zq6.f}, raw group id). */
    public static void onDisband(String groupId) {
        try {
            if (groupId == null || !enabled()) return;
            String threadId = threadOf(groupId);
            if (recentlyDeleted(threadId)) return;
            LeftGroupsBridge.storeRecord(threadId, "1");
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "disband failed", failure);
        }
    }

    /** Start of the shared group cleanup ({@code zq6.e}): mark the thread kept before anything is deleted. */
    public static void beforeCleanup(String threadId) {
        try {
            if (!isGroup(threadId) || !keepsMessages(threadId)) return;
            try {
                if (LeftGroupsBridge.record(threadId) == null) LeftGroupsBridge.storeRecord(threadId, "2");
            } finally {
                if (!departed(state(threadId))) keep(threadId);
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "cleanup check failed", failure);
        }
    }

    /** Replaces {@code f2b.N} in the cleanup: the PIN-hidden state of a kept group must survive. */
    public static void clearHidden(Object hiddenStore, String threadId, boolean flag) {
        try {
            if (isProtected(threadId)) return;
            LeftGroupsBridge.clearHidden(hiddenStore, threadId, flag);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "hidden state failed", failure);
        }
    }

    /** Replaces the cleanup's message delete: a protected thread loses its conversation row only. */
    public static void deleteConversation(Object repository, Object params, String threadId) {
        try {
            if (isProtected(threadId)) {
                NezumiLog.i(PATCH, TAG, "history kept");
                LeftGroupsBridge.deleteRowOnly(repository, threadId);
            } else {
                LeftGroupsBridge.deleteMessagesAndRow(repository, params);
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "conversation delete failed", failure);
        }
    }

    /** Replaces {@code xng.h}, which would empty an open chat. */
    public static void clearChat(Object repository, String threadId) {
        try {
            if (isGroup(threadId) && keepsMessages(threadId)) return;
            LeftGroupsBridge.clearChat(repository, threadId);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "chat clear failed", failure);
        }
    }

    /** A group event for a departed group: true drops it, unless it is a later join of this user. */
    public static boolean isStaleEvent(Object event, String threadId, String type) {
        boolean kept = false;
        try {
            kept = departed(state(threadId));
            if (!kept) return false;
            Object record = LeftGroupsBridge.record(threadId);
            boolean stale = staleEvent(true, type, LeftGroupsBridge.eventContainsMe(event),
                LeftGroupsBridge.eventTime(event), record == null ? 0 : LeftGroupsBridge.recordTime(record));
            if (!stale) {
                DeadGroups.forget(threadId);
                // A proven rejoin ends the protection, so the switch decides about the next departure.
                if (record != null) put(threadId, null);
            }
            return stale;
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "event check failed", failure);
            return kept;
        }
    }

    static boolean staleEvent(boolean kept, String type, boolean containsMe, long eventTime, long departedAt) {
        return kept && !(JOIN_EVENT.equals(type) && containsMe && eventTime > departedAt);
    }

    // ---- explicit deletes ----

    /** Start of the message delete ({@code bf7.e0}). */
    public static void onDelete(Object params) {
        try {
            String threadId = LeftGroupsBridge.deleteOwner(params);
            if (!isGroup(threadId)) return;
            if (isUserDelete(LeftGroupsBridge.deleteSource(params))) forgetByUser(threadId);
            // A deleted hidden group would otherwise leave its entry in the hidden list.
            if (!isProtected(threadId) && DeadGroups.isDead(threadId)) {
                LeftGroupsBridge.clearHidden(LeftGroupsBridge.hiddenStore(), threadId, true);
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "delete check failed", failure);
        }
    }

    static boolean isUserDelete(String source) {
        return "DeleteTabMsgConversation".equals(source) || "ChatPresenter".equals(source);
    }

    /** Replaces {@code gj7.j} where the user deletes the conversation from its card. */
    public static void userForgot(String threadId) {
        try {
            LeftGroupsBridge.forgetRecord(threadId);
            if (isGroup(threadId)) forgetByUser(threadId);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "user forget failed", failure);
        }
    }

    /** Replaces {@code gj7.j} where the user deletes the group's row, which leaves the messages behind. */
    public static void deleteRow(String threadId) {
        try {
            boolean kept = isGroup(threadId) && isProtected(threadId);
            LeftGroupsBridge.forgetRecord(threadId);
            if (!kept) return;
            forgetByUser(threadId);
            new Thread(() -> {
                try {
                    LeftGroupsBridge.deleteMessages(threadId);
                } catch (Throwable failure) {
                    NezumiLog.swallowedOnce(PATCH, TAG, "message delete failed", failure);
                }
            }, "nezumi-left-group-delete").start();
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "row delete failed", failure);
        }
    }

    // ---- chat screen ----

    /** Replaces {@code dy3.N(flag)} before the card is added. */
    public static void clearForCard(Object chat, boolean flag, String threadId) {
        try {
            if (departed(state(threadId))) return;
            LeftGroupsBridge.clearHistory(chat, flag);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "chat clear failed", failure);
        }
    }

    public static void stopHistory(Object chat, String threadId) {
        try {
            if (departed(state(threadId))) return;
            LeftGroupsBridge.stopHistory(chat);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "history stop failed", failure);
        }
    }

    /** Replaces {@code ej7.f()} in the chat: one card object per departure, so it is not added twice. */
    public static Object card(Object record) {
        try {
            String threadId = LeftGroupsBridge.recordThread(record);
            if (departed(state(threadId))) {
                long time = LeftGroupsBridge.recordTime(record);
                synchronized (LOCK) {
                    Object card = cards.get(threadId);
                    if (card != null && Long.valueOf(time).equals(cardTimes.get(threadId))) return card;
                }
                Object card = LeftGroupsBridge.card(record);
                synchronized (LOCK) {
                    cards.put(threadId, card);
                    cardTimes.put(threadId, time);
                }
                return card;
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "card failed", failure);
        }
        return LeftGroupsBridge.card(record);
    }

    /** The kept thread of an open chat, or null. */
    public static String keptThread(Object chat) {
        try {
            String threadId = LeftGroupsBridge.chatThread(chat);
            return departed(state(threadId)) && LeftGroupsBridge.record(threadId) != null ? threadId : null;
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "open chat check failed", failure);
            return null;
        }
    }

    /** Zalo's "group was deleted" dialog states a removal, which is wrong for a group the user left. */
    public static boolean hidesDeletedDialog(String threadId) {
        try {
            return LEFT.equals(state(threadId));
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "dialog check failed", failure);
            return false;
        }
    }

    public static void noteBar(Object bar) {
        try {
            lockedThread = threadOf(LeftGroupsBridge.barThread(bar));
        } catch (Throwable failure) {
            lockedThread = null;
            NezumiLog.swallowedOnce(PATCH, TAG, "input bar unreadable", failure);
        }
    }

    /** Replaces the locked input bar's {@code setText}. */
    public static void lockText(TextView view, int zaloText) {
        try {
            String threadId = lockedThread;
            String state = state(threadId);
            if (departed(state)) {
                Object record = LeftGroupsBridge.record(threadId);
                view.setText(reasonText(view.getContext(), state,
                    record == null ? null : LeftGroupsBridge.recordType(record),
                    record != null && LeftGroupsBridge.recordCommunity(record)));
                return;
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "lock text failed", failure);
        }
        view.setText(zaloText);
    }

    /** "1" is Zalo's record type of a disbanded group. */
    static String reason(String state, String type) {
        if (LEFT.equals(state)) return LEFT;
        return "1".equals(type) ? "disbanded" : "removed";
    }

    static String reasonText(String reason, boolean community, boolean vietnamese) {
        String group = vietnamese ? (community ? "cộng đồng" : "nhóm") : (community ? "community" : "group");
        switch (reason) {
            case LEFT:
                return vietnamese ? "Bạn đã rời " + group + "." : "You left the " + group + ".";
            case "disbanded":
                return vietnamese ? (community ? "Cộng đồng" : "Nhóm") + " đã giải tán."
                    : "The " + group + " was disbanded.";
            default:
                return vietnamese ? "Bạn đã bị xoá khỏi " + group + "." : "You were removed from the " + group + ".";
        }
    }

    private static String reasonText(Context context, String state, String type, boolean community) {
        return reasonText(reason(state, type), community, ZaloEnv.isVietnamese(PATCH, context));
    }

    /** The reason line of Zalo's card. */
    public static String cardReason(Object record, String zaloText) {
        try {
            if (LEFT.equals(state(LeftGroupsBridge.recordThread(record)))) {
                Context context = ZaloEnv.appContext(PATCH);
                if (context != null) {
                    return reasonText(context, LEFT, null, LeftGroupsBridge.recordCommunity(record));
                }
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "card reason failed", failure);
        }
        return zaloText;
    }

    /** The reason line of the row in the chat list. */
    public static void fixReason(Object profile) {
        try {
            String threadId = threadOf(LeftGroupsBridge.profileId(profile));
            if (!LEFT.equals(state(threadId))) return;
            Context context = ZaloEnv.appContext(PATCH);
            Object record = LeftGroupsBridge.record(threadId);
            if (context == null) return;
            LeftGroupsBridge.setSubtitle(profile,
                reasonText(context, LEFT, null, record != null && LeftGroupsBridge.recordCommunity(record)));
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "row reason failed", failure);
        }
    }

    // ---- chat list ----

    /** Kept groups are sorted by the time of departure instead of their last message. */
    public static long rowTime(Object record, long zaloTime) {
        try {
            if (departed(state(LeftGroupsBridge.recordThread(record)))) return LeftGroupsBridge.recordTime(record);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "row time failed", failure);
        }
        return zaloTime;
    }

    /** What {@link #completeRows(List, List, Rows)} needs to know about rows and records. */
    interface Rows {
        boolean isKept(String threadId);
        boolean isHidden(String threadId);
        boolean isRecordRow(Object row);
        boolean isConversation(Object row);
        boolean isPinned(String threadId);
        String threadOfRow(Object row);
        long timeOfRow(Object row);
        String threadOfRecord(Object record);
        long timeOfRecord(Object record);
        boolean hiddenAtRecord(Object record);
        Object newRow(Object record);
    }

    /** End of the chat list merge ({@code gng.d}), which skips some records. */
    public static void completeRows(List<Object> rows) {
        try {
            List<?> records = LeftGroupsBridge.records();
            if (rows != null && records != null) completeRows(rows, records, new ZaloRows());
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "chat list failed", failure);
        }
    }

    static void completeRows(List<Object> rows, List<?> records, Rows zalo) {
        Set<String> present = new HashSet<>();
        for (int index = rows.size() - 1; index >= 0; index--) {
            Object row = rows.get(index);
            String threadId = zalo.threadOfRow(row);
            if (zalo.isRecordRow(row) && zalo.isKept(threadId) && zalo.isHidden(threadId)) {
                rows.remove(index);
            } else {
                present.add(threadId);
            }
        }
        for (Object record : records) {
            String threadId = zalo.threadOfRecord(record);
            if (!zalo.isKept(threadId) || present.contains(threadId) || zalo.hiddenAtRecord(record)
                || zalo.isHidden(threadId)) continue;
            long time = zalo.timeOfRecord(record);
            int position = 0;
            while (position < rows.size()) {
                Object row = rows.get(position);
                if (zalo.isConversation(row) && zalo.timeOfRow(row) < time && !zalo.isPinned(zalo.threadOfRow(row))) {
                    break;
                }
                position++;
            }
            rows.add(position, zalo.newRow(record));
            present.add(threadId);
        }
    }

    private static final class ZaloRows implements Rows {
        public boolean isKept(String threadId) {
            return departed(state(threadId));
        }

        public boolean isHidden(String threadId) {
            try {
                return LeftGroupsBridge.isHidden(threadId);
            } catch (Throwable failure) {
                // A row that might be PIN-hidden stays out of the main list.
                NezumiLog.swallowedOnce(PATCH, TAG, "hidden check failed", failure);
                return true;
            }
        }

        public boolean isRecordRow(Object row) {
            return LeftGroupsBridge.isRecordRow(row);
        }

        public boolean isConversation(Object row) {
            return LeftGroupsBridge.rowType(row) == 1;
        }

        public boolean isPinned(String threadId) {
            return LeftGroupsBridge.isPinned(threadId);
        }

        public String threadOfRow(Object row) {
            return LeftGroupsBridge.rowThread(row);
        }

        public long timeOfRow(Object row) {
            return LeftGroupsBridge.rowTime(row);
        }

        public String threadOfRecord(Object record) {
            return LeftGroupsBridge.recordThread(record);
        }

        public long timeOfRecord(Object record) {
            return LeftGroupsBridge.recordTime(record);
        }

        public boolean hiddenAtRecord(Object record) {
            return LeftGroupsBridge.recordHidden(record);
        }

        public Object newRow(Object record) {
            return LeftGroupsBridge.newRow(record);
        }
    }

    /** Result of the hidden-conversations list ({@code f2b.q}): Zalo adds hidden records itself. */
    public static void filterHidden(List<?> profiles) {
        try {
            List<?> records = LeftGroupsBridge.records();
            if (profiles == null || records == null) return;
            Map<Object, Boolean> drop = new IdentityHashMap<>();
            for (Object record : records) {
                String threadId = LeftGroupsBridge.recordThread(record);
                if (!departed(state(threadId)) || !LeftGroupsBridge.recordHidden(record)) continue;
                Object profile = LeftGroupsBridge.hiddenProfile(threadId);
                if (profile != null) drop.put(profile, true);
            }
            for (int index = profiles.size() - 1; index >= 0; index--) {
                if (drop.containsKey(profiles.get(index))) profiles.remove(index);
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "hidden list failed", failure);
        }
    }

    // ---- actions that need membership ----

    private static final Set<String> UNAVAILABLE_ITEMS = new HashSet<>();

    static {
        for (String name : new String[] {"reply", "undo", "create_topic", "unpin", "remind_chat_msg", "resend",
            "resyncmsg"}) {
            UNAVAILABLE_ITEMS.add("default_cm_" + name);
        }
    }

    public static boolean isKeptMessage(Object message) {
        try {
            return message != null && departed(state(LeftGroupsBridge.messageThread(message)));
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "message check failed", failure);
            return false;
        }
    }

    /** The swipe-to-reply target, or null to refuse the swipe. */
    public static Object swipeTarget(Object message) {
        return isKeptMessage(message) ? null : message;
    }

    /** The message menu without what needs membership. */
    public static List<?> filterMenu(Object message, List<?> items) {
        try {
            Context context = ZaloEnv.appContext(PATCH);
            if (context == null || items == null || !isKeptMessage(message)) return items;
            List<Object> kept = new ArrayList<>();
            for (Object item : items) {
                String name = context.getResources().getResourceEntryName(LeftGroupsBridge.menuItemId(item));
                if (!UNAVAILABLE_ITEMS.contains(name)) kept.add(item);
            }
            return kept;
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "menu filter failed", failure);
            return items;
        }
    }

    // ---- leave question ----

    public static String leaveQuestion(String zaloText, boolean community) {
        try {
            Context context = ZaloEnv.appContext(PATCH);
            if (context != null && enabled()) return question(community, ZaloEnv.isVietnamese(PATCH, context));
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "leave question failed", failure);
        }
        return zaloText;
    }

    static String question(boolean community, boolean vietnamese) {
        if (vietnamese) {
            return "Rời " + (community ? "cộng đồng" : "nhóm") + " này? Lịch sử chat vẫn được giữ trên máy";
        }
        return "Leave this " + (community ? "community" : "group") + "? Its chat history stays on this device";
    }

    /** The title of the owner's leave sheet. */
    public static void ownerTitle(Object binding, boolean community) {
        try {
            View title = LeftGroupsBridge.sheetTitle(binding);
            if (title instanceof TextView && enabled()) {
                ((TextView) title).setText(question(community, ZaloEnv.isVietnamese(PATCH, title.getContext())));
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "leave title failed", failure);
        }
    }

    // ---- store ----

    static boolean isGroup(String threadId) {
        return threadId != null && threadId.startsWith(GROUP_PREFIX);
    }

    static String threadOf(String id) {
        return id == null || isGroup(id) ? id : GROUP_PREFIX + id;
    }

    static boolean departed(String state) {
        return LEFT.equals(state) || OTHER.equals(state);
    }

    /** Whether a cleanup may not delete messages: once kept, whatever the switch says. */
    static boolean keeps(String state, boolean enabled, boolean recentlyDeleted) {
        return state != null || (enabled && !recentlyDeleted);
    }

    static boolean recent(Long deletedAt, long now) {
        return deletedAt != null && now - deletedAt < USER_DELETE_WINDOW_MS;
    }

    static Set<String> encode(Map<String, String> entries) {
        Set<String> encoded = new HashSet<>();
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            encoded.add(entry.getValue() + '|' + entry.getKey());
        }
        return encoded;
    }

    static Map<String, String> decode(Set<String> encoded) {
        Map<String, String> entries = new HashMap<>();
        for (String entry : encoded) {
            int separator = entry.indexOf('|');
            if (separator < 0) continue;
            String threadId = entry.substring(separator + 1);
            String state = entry.substring(0, separator);
            if (isGroup(threadId)) entries.put(threadId, departed(state) ? state : BACK);
        }
        return entries;
    }

    private static boolean enabled() {
        Context context = ZaloEnv.appContext(PATCH);
        return context != null && NezumiPrefs.of(context).getBoolean(NezumiPrefs.KEEP_LEFT_GROUP_HISTORY, true);
    }

    private static boolean isProtected(String threadId) {
        return state(threadId) != null;
    }

    private static boolean keepsMessages(String threadId) {
        return keeps(state(threadId), enabled(), recentlyDeleted(threadId));
    }

    private static boolean recentlyDeleted(String threadId) {
        synchronized (LOCK) {
            return recent(userDeletes.get(threadId), SystemClock.elapsedRealtime());
        }
    }

    private static void keep(String threadId) {
        String reason;
        synchronized (LOCK) { reason = leaving.remove(threadId) ? LEFT : OTHER; }
        put(threadId, reason);
        NezumiLog.i(PATCH, TAG, "group kept reason=" + reason);
    }

    private static void forgetByUser(String threadId) {
        synchronized (LOCK) {
            userDeletes.put(threadId, SystemClock.elapsedRealtime());
            leaving.remove(threadId);
            cards.remove(threadId);
        }
        put(threadId, null);
    }

    private static String state(String threadId) {
        if (!isGroup(threadId)) return null;
        Context context = ZaloEnv.appContext(PATCH);
        synchronized (LOCK) {
            if (context != null) load(context);
            return states.get(threadId);
        }
    }

    /** Sets or, with null, removes a thread's state, in memory and on disk before returning. */
    private static void put(String threadId, String state) {
        Context context = ZaloEnv.appContext(PATCH);
        synchronized (LOCK) {
            String key = context == null ? null : load(context);
            String previous = state == null ? states.remove(threadId) : states.put(threadId, state);
            if (key == null || (state == null ? previous == null : state.equals(previous))) return;
            // commit, not apply: the messages must stay protected if the app dies right after.
            NezumiPrefs.of(context).edit().putStringSet(key, encode(states)).commit();
        }
    }

    /** Loads the signed-in account's entries and returns its preference key, or null. Call under {@link #LOCK}. */
    private static String load(Context context) {
        String account = ZaloEnv.currentAccount(PATCH);
        if (account == null || account.isEmpty()) return null;
        if (account.equals(loadedAccount)) return loadedKey;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(account.getBytes(StandardCharsets.UTF_8));
            String key = "left_groups_" + Base64.encodeToString(digest, Base64.NO_WRAP | Base64.URL_SAFE);
            states = decode(NezumiPrefs.of(context).getStringSet(key, Collections.emptySet()));
            leaving.clear();
            cards.clear();
            loadedKey = key;
            loadedAccount = account;
            return key;
        } catch (java.security.NoSuchAlgorithmException failure) {
            NezumiLog.swallowedOnce(PATCH, TAG, "store unavailable", failure);
            return null;
        }
    }
}
