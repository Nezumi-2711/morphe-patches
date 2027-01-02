package app.template.extension.zalo.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class LeftGroupsTest {
    @Test
    public void onlyALaterJoinOfThisUserIsNotStale() {
        assertFalse(LeftGroups.staleEvent(true, "group.join.v2", true, 200, 100));
        assertTrue(LeftGroups.staleEvent(true, "group.join.v2", true, 100, 100));
        assertTrue(LeftGroups.staleEvent(true, "group.join.v2", false, 200, 100));
        assertTrue(LeftGroups.staleEvent(true, "group.update", true, 200, 100));
        assertFalse(LeftGroups.staleEvent(false, "group.update", false, 0, 0));
    }

    @Test
    public void aKeptThreadStaysProtectedWhateverTheSwitchSays() {
        assertTrue(LeftGroups.keeps(LeftGroups.LEFT, false, false));
        assertTrue(LeftGroups.keeps(LeftGroups.BACK, false, false));
        assertTrue(LeftGroups.keeps(null, true, false));
        assertFalse(LeftGroups.keeps(null, true, true));
        assertFalse(LeftGroups.keeps(null, false, false));
    }

    @Test
    public void onlyTheUsersOwnDeletesAreUserDeletes() {
        assertTrue(LeftGroups.isUserDelete("ChatPresenter"));
        assertTrue(LeftGroups.isUserDelete("DeleteTabMsgConversation"));
        assertFalse(LeftGroups.isUserDelete("GroupUtils"));
        assertFalse(LeftGroups.isUserDelete(null));
        assertTrue(LeftGroups.recent(1_000L, 2_000));
        assertFalse(LeftGroups.recent(1_000L, 100_000));
        assertFalse(LeftGroups.recent(null, 100_000));
    }

    @Test
    public void storeRoundTripsAndNeverDropsProtection() {
        Map<String, String> entries = new HashMap<>();
        entries.put("group_1", LeftGroups.LEFT);
        entries.put("group_2", LeftGroups.OTHER);
        entries.put("group_3", LeftGroups.BACK);
        assertEquals(entries, LeftGroups.decode(LeftGroups.encode(entries)));

        Map<String, String> decoded = LeftGroups.decode(new HashSet<>(Arrays.asList("new|group_4", "junk", "left|5")));
        assertEquals(1, decoded.size());
        assertEquals(LeftGroups.BACK, decoded.get("group_4"));
    }

    @Test
    public void threadIdsAndReasons() {
        assertEquals("group_7", LeftGroups.threadOf("7"));
        assertEquals("group_7", LeftGroups.threadOf("group_7"));
        assertEquals("left", LeftGroups.reason(LeftGroups.LEFT, "2"));
        assertEquals("disbanded", LeftGroups.reason(LeftGroups.OTHER, "1"));
        assertEquals("removed", LeftGroups.reason(LeftGroups.OTHER, "2"));
        assertEquals("Bạn đã rời cộng đồng.", LeftGroups.reasonText("left", true, true));
        assertEquals("You left the group.", LeftGroups.reasonText("left", false, false));
        assertEquals("Leave this community? Its chat history stays on this device", LeftGroups.question(true, false));
    }

    /** Rows are {@code {thread, time, kind}}; records are {@code {thread, time, hiddenFlag}}. */
    private static final class FakeRows implements LeftGroups.Rows {
        final Set<String> kept = new HashSet<>();
        final Set<String> hidden = new HashSet<>();
        final Set<String> pinned = new HashSet<>();

        private static Object[] of(Object item) {
            return (Object[]) item;
        }

        public boolean isKept(String threadId) { return kept.contains(threadId); }
        public boolean isHidden(String threadId) { return hidden.contains(threadId); }
        public boolean isRecordRow(Object row) { return "record".equals(of(row)[2]); }
        public boolean isConversation(Object row) { return "chat".equals(of(row)[2]); }
        public boolean isPinned(String threadId) { return pinned.contains(threadId); }
        public String threadOfRow(Object row) { return (String) of(row)[0]; }
        public long timeOfRow(Object row) { return (Long) of(row)[1]; }
        public String threadOfRecord(Object record) { return (String) of(record)[0]; }
        public long timeOfRecord(Object record) { return (Long) of(record)[1]; }
        public boolean hiddenAtRecord(Object record) { return (Boolean) of(record)[2]; }
        public Object newRow(Object record) { return new Object[] {of(record)[0], of(record)[1], "record"}; }
    }

    private static List<String> threads(List<Object> rows) {
        List<String> threads = new ArrayList<>();
        for (Object row : rows) threads.add((String) ((Object[]) row)[0]);
        return threads;
    }

    @Test
    public void missingKeptGroupsAreAddedByTimeBelowPins() {
        FakeRows zalo = new FakeRows();
        zalo.kept.addAll(Arrays.asList("group_new", "group_old"));
        zalo.pinned.add("pin");
        List<Object> rows = new ArrayList<>();
        rows.add(new Object[] {"pin", 10L, "chat"});
        rows.add(new Object[] {"friend", 100L, "chat"});

        LeftGroups.completeRows(rows, Arrays.asList(
            new Object[] {"group_old", 50L, false}, new Object[] {"group_new", 200L, false},
            new Object[] {"group_zalo", 300L, false}), zalo);

        assertEquals(Arrays.asList("pin", "group_new", "friend", "group_old"), threads(rows));
    }

    @Test
    public void aHiddenKeptGroupNeverReachesTheMainList() {
        FakeRows zalo = new FakeRows();
        zalo.kept.addAll(Arrays.asList("group_hidden", "group_was_hidden"));
        zalo.hidden.add("group_hidden");
        List<Object> rows = new ArrayList<>();
        rows.add(new Object[] {"group_hidden", 10L, "record"});

        LeftGroups.completeRows(rows, Arrays.asList(
            new Object[] {"group_hidden", 10L, false}, new Object[] {"group_was_hidden", 20L, true}), zalo);

        assertTrue(rows.isEmpty());
    }
}
