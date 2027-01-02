package app.template.extension.zalo.chat;

import android.content.Context;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.shared.ZaloEnv;

/**
 * Groups that were disbanded or that the user was removed from. The server keeps resending their
 * offline queue while delivery is not acknowledged, and recalls kept by us leave no tombstone, so
 * the resent messages would bring a deleted group back. Zalo forgets the group when the user deletes
 * its row, hence our own per-account record. A group counts as dead only while Zalo also has no
 * info for it, so a rejoined group is live again without any cleanup.
 */
public final class DeadGroups {
    private DeadGroups() { }

    private static final String TAG = "DeadGroups";
    private static final String GROUP_PREFIX = "group_";
    private static final Object LOCK = new Object();

    private static String loadedKey;
    private static Set<String> recordedGroups = new HashSet<>();

    /** Whether Zalo still knows the user as a member of the group. */
    interface Membership {
        boolean isMember(String threadId) throws Exception;
    }

    /** Hooked at the start of the app's deleted-group store ({@code gj7.i}). */
    public static void record(String threadId) {
        try {
            if (threadId == null || !threadId.startsWith(GROUP_PREFIX)) return;
            Context context = ZaloEnv.appContext(Patch.HIDE_DELIVERY_RECEIPTS);
            if (context == null) return;
            synchronized (LOCK) {
                String key = load(context);
                if (key == null || !recordedGroups.add(threadId)) return;
                NezumiPrefs.of(context).edit().putStringSet(key, new HashSet<>(recordedGroups)).apply();
                NezumiLog.i(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "group recorded stored=" + recordedGroups.size());
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "record failed", failure);
        }
    }

    /** The user really joined the group again. */
    static void forget(String threadId) {
        try {
            Context context = ZaloEnv.appContext(Patch.HIDE_DELIVERY_RECEIPTS);
            if (context == null) return;
            synchronized (LOCK) {
                String key = load(context);
                if (key == null || !recordedGroups.remove(threadId)) return;
                NezumiPrefs.of(context).edit().putStringSet(key, new HashSet<>(recordedGroups)).apply();
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "forget failed", failure);
        }
    }

    public static boolean isDead(String threadId) {
        try {
            if (threadId == null || !threadId.startsWith(GROUP_PREFIX)) return false;
            Context context = ZaloEnv.appContext(Patch.HIDE_DELIVERY_RECEIPTS);
            if (context == null) return false;
            boolean recorded;
            synchronized (LOCK) {
                recorded = load(context) != null && recordedGroups.contains(threadId);
            }
            // Zalo's lookup may hit its database, so it runs outside the lock.
            return isDead(threadId, recorded, id -> Class.forName("j6c")
                .getMethod("e", String.class).invoke(null, id) != null);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "dead group check failed", failure);
            return false;
        }
    }

    static boolean isDead(String threadId, boolean recorded, Membership membership) {
        if (!recorded || threadId == null || !threadId.startsWith(GROUP_PREFIX)) return false;
        try {
            return !membership.isMember(threadId);
        } catch (Exception failure) {
            NezumiLog.swallowedOnce(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "group lookup unavailable, treating as live", failure);
            return false;
        }
    }

    /** Hooked at the start of the message insertion filter: true drops the message. Never throws. */
    public static boolean isDeadGroupMessage(Object message) {
        try {
            if (message == null) return false;
            Object id = message.getClass().getField("b").get(message);
            if (id == null) return false;
            boolean dead = isDead((String) id.getClass().getField("c").get(id));
            if (dead) NezumiLog.d(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "message of a dead group dropped");
            return dead;
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "message check failed", failure);
            return false;
        }
    }

    /**
     * The delivery ack items ({@code sc}, owner thread in {@code g}) that belong to dead groups, as a
     * new list: only those are acknowledged, so the server stops resending them.
     */
    public static List<Object> onlyDead(List<?> items) {
        List<Object> dead = filter(items, item -> {
            try {
                return isDead((String) item.getClass().getField("g").get(item));
            } catch (ReflectiveOperationException | RuntimeException failure) {
                NezumiLog.swallowedOnce(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "ack item unreadable", failure);
                return false;
            }
        });
        if (!dead.isEmpty()) {
            NezumiLog.i(Patch.HIDE_DELIVERY_RECEIPTS, TAG, "delivery ack sent for dead groups only items=" + dead.size());
        }
        return dead;
    }

    static List<Object> filter(List<?> items, Predicate<Object> keep) {
        List<Object> kept = new ArrayList<>();
        if (items == null) return kept;
        for (Object item : items) {
            if (item != null && keep.test(item)) kept.add(item);
        }
        return kept;
    }

    /** The preference key of the signed-in account with its set loaded, or null. Call under {@link #LOCK}. */
    private static String load(Context context) throws java.security.NoSuchAlgorithmException {
        String account = ZaloEnv.currentAccount(Patch.HIDE_DELIVERY_RECEIPTS);
        if (account == null || account.isEmpty()) return null;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(account.getBytes(StandardCharsets.UTF_8));
        String key = "dead_groups_" + Base64.encodeToString(digest, Base64.NO_WRAP | Base64.URL_SAFE);
        if (!key.equals(loadedKey)) {
            recordedGroups = new HashSet<>(NezumiPrefs.of(context)
                .getStringSet(key, java.util.Collections.emptySet()));
            loadedKey = key;
        }
        return key;
    }
}
