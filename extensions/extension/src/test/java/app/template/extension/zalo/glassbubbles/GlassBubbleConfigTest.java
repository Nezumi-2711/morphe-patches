package app.template.extension.zalo.glassbubbles;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GlassBubbleConfigTest {
    @Test
    public void defaultsAreBalanced() {
        GlassBubbleConfig config = GlassBubbleConfig.defaults();
        assertEquals(GlassBubbleConfig.PRESET_BALANCED, config.preset());
        assertEquals(12, config.blurDp);
        assertEquals(45, config.tintLight);
        assertEquals(35, config.tintDark);
        assertEquals(60, config.rim);
        assertEquals(0, config.sentColor);
        assertEquals(0, config.receivedColor);
    }

    @Test
    public void presetsMatchThemselvesAndKeepColours() {
        GlassBubbleConfig config = GlassBubbleConfig.defaults();
        config.sentColor = 0xFF7B4DD6;
        config.sameColor = true;
        for (int preset = 0; preset < 3; preset++) {
            config.applyPreset(preset);
            assertEquals(preset, config.preset());
        }
        assertEquals(0xFF7B4DD6, config.sentColor);
        assertEquals(true, config.sameColor);
        config.rim++;
        assertEquals(-1, config.preset());
    }

    @Test
    public void valuesAreClamped() {
        GlassBubbleConfig config = GlassBubbleConfig.defaults();
        config.blurDp = 99;
        config.tintLight = -1;
        config.tintDark = 100;
        config.rim = 101;
        config.sentColor = 0x00123456;
        config.clamp();
        assertEquals(24, config.blurDp);
        assertEquals(0, config.tintLight);
        assertEquals(80, config.tintDark);
        assertEquals(100, config.rim);
        assertEquals(0xFF123456, config.sentColor);
        assertEquals(0, config.receivedColor);
    }

    @Test
    public void colourDefaults() {
        GlassBubbleConfig config = GlassBubbleConfig.defaults();
        int accent = 0xFF0068FF;
        assertEquals(accent, config.sent(accent));
        assertEquals(0xFFFFFFFF, config.received(accent, false, false));
        assertEquals(0xFF2B2B2E, config.received(accent, true, false));
        assertEquals(0xFF121214, config.received(accent, true, true));
        config.sentColor = 0xFFD6336C;
        config.sameColor = true;
        assertEquals(0xFFD6336C, config.received(accent, true, false));
    }
}
