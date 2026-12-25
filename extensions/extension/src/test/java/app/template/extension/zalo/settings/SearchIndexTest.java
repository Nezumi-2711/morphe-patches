package app.template.extension.zalo.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.EnumSet;

import org.junit.Test;

import app.template.extension.zalo.settings.SearchIndex.Location;

public class SearchIndexTest {
    private static EnumSet<Location> groups(long mask) {
        EnumSet<Location> groups = EnumSet.noneOf(Location.class);
        for (Location location : Location.values()) {
            if (location.icon != null && SearchIndex.hasRows(location, mask)) groups.add(location);
        }
        return groups;
    }

    @Test
    public void onlyGroupsWithAppliedRowsAreShown() {
        EnumSet<Location> always = EnumSet.of(Location.GENERAL, Location.SETTINGS_BACKUP, Location.UPDATES);
        assertEquals(always, groups(0));
        EnumSet<Location> withChat = EnumSet.copyOf(always);
        withChat.add(Location.CHAT);
        assertEquals(withChat, groups(NezumiSettingsPage.FEATURE_LOCKED_CHATS));
        assertEquals(EnumSet.complementOf(EnumSet.of(Location.PAGE, Location.MAIN)), groups(-1L));
    }

    @Test
    public void everyGroupHasAButton() {
        EnumSet<Location> buttons = EnumSet.noneOf(Location.class);
        for (Location[] cluster : NezumiSettingsPage.CLUSTERS) {
            for (Location location : cluster) assertTrue("twice: " + location, buttons.add(location));
        }
        assertEquals(EnumSet.complementOf(EnumSet.of(Location.PAGE, Location.MAIN)), buttons);
    }
}
