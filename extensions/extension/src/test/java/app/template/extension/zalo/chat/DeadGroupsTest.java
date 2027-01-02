package app.template.extension.zalo.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class DeadGroupsTest {
    @Test
    public void recordedGroupWithoutInfoIsDead() {
        assertTrue(DeadGroups.isDead("group_1", true, id -> false));
    }

    @Test
    public void rejoinedUnrecordedAndDirectThreadsAreLive() {
        assertFalse(DeadGroups.isDead("group_1", true, id -> true));
        assertFalse(DeadGroups.isDead("group_1", false, id -> false));
        assertFalse(DeadGroups.isDead("123", true, id -> false));
        assertFalse(DeadGroups.isDead(null, true, id -> false));
    }

    @Test
    public void failedLookupIsLive() {
        assertFalse(DeadGroups.isDead("group_1", true, id -> {
            throw new ClassNotFoundException("j6c");
        }));
    }

    @Test
    public void filterKeepsOnlyMatchesWithoutTouchingTheCallersList() {
        List<String> items = Arrays.asList("group_dead", "group_live", "123", "group_dead");
        assertEquals(Arrays.asList("group_dead", "group_dead"), DeadGroups.filter(items, "group_dead"::equals));
        assertEquals(Arrays.asList("group_dead", "group_live", "123", "group_dead"), items);
        assertEquals(Collections.emptyList(), DeadGroups.filter(items, item -> false));
        assertEquals(Collections.emptyList(), DeadGroups.filter(null, item -> true));
    }
}
