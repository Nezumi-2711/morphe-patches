package app.template.extension.zalo.chat;

import android.view.View;

import java.util.List;

/** Zalo's own members used by {@link LeftGroups}; the bodies are replaced at patch time. No try blocks here. */
final class LeftGroupsBridge {
    private LeftGroupsBridge() { }

    /** The deleted-group record of a thread ({@code gj7.f}), or null. */
    static Object record(String threadId) {
        return null;
    }

    static List<?> records() {
        return null;
    }

    /** {@code gj7.i(threadId, type, true)}. */
    static void storeRecord(String threadId, String type) {
    }

    /** {@code gj7.j(threadId)}. */
    static void forgetRecord(String threadId) {
    }

    static boolean isMember(String threadId) {
        return false;
    }

    static String recordThread(Object record) {
        return null;
    }

    static String recordType(Object record) {
        return null;
    }

    static long recordTime(Object record) {
        return 0;
    }

    static boolean recordHidden(Object record) {
        return false;
    }

    static boolean recordCommunity(Object record) {
        return false;
    }

    /** Zalo's card of a deleted group ({@code ej7.f}). */
    static Object card(Object record) {
        return null;
    }

    static Object newRow(Object record) {
        return null;
    }

    static boolean isRecordRow(Object row) {
        return false;
    }

    static int rowType(Object row) {
        return 0;
    }

    static String rowThread(Object row) {
        return null;
    }

    static long rowTime(Object row) {
        return 0;
    }

    static boolean isPinned(String threadId) {
        return false;
    }

    static boolean isHidden(String threadId) {
        return false;
    }

    /** The profile the hidden list holds for a thread, or null. */
    static Object hiddenProfile(String threadId) {
        return null;
    }

    static void clearHidden(Object hiddenStore, String threadId, boolean flag) {
    }

    /** The hidden store's own instance, for {@link #clearHidden}. */
    static Object hiddenStore() {
        return null;
    }

    static void deleteMessagesAndRow(Object repository, Object params) {
    }

    /** Removes the conversation row only, never a message. */
    static void deleteRowOnly(Object repository, String threadId) {
    }

    /** The app's own "delete conversation" for a thread. */
    static void deleteMessages(String threadId) {
    }

    static String deleteOwner(Object params) {
        return null;
    }

    static String deleteSource(Object params) {
        return null;
    }

    static void clearChat(Object repository, String threadId) {
    }

    static boolean eventContainsMe(Object event) {
        return false;
    }

    static long eventTime(Object event) {
        return 0;
    }

    static String chatThread(Object chat) {
        return null;
    }

    static void clearHistory(Object chat, boolean flag) {
    }

    static void stopHistory(Object chat) {
    }

    static String barThread(Object bar) {
        return null;
    }

    static String messageThread(Object message) {
        return null;
    }

    static int menuItemId(Object item) {
        return 0;
    }

    static View sheetTitle(Object binding) {
        return null;
    }

    static String profileId(Object profile) {
        return null;
    }

    static void setSubtitle(Object profile, String text) {
    }
}
