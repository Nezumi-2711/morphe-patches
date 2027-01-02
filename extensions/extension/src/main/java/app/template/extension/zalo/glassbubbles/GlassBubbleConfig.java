package app.template.extension.zalo.glassbubbles;

import android.content.Context;

import app.template.extension.zalo.settings.NezumiPrefs;

/**
 * The look of the frosted glass bubbles, one for all chats: values, their ranges, the presets and the
 * prefs they are stored in. A colour of 0 means the default: the accent for sent bubbles, a neutral
 * surface for received ones.
 */
final class GlassBubbleConfig {
    static final int MAX_BLUR_DP = 24;
    static final int MAX_TINT = 80;
    static final int MAX_RIM = 100;

    static final int PRESET_CLEAR = 0;
    static final int PRESET_BALANCED = 1;
    static final int PRESET_FROSTED = 2;
    /** {blur dp, tint % light, tint % dark, rim %} of Clear, Balanced and Frosted. */
    private static final int[][] PRESETS = { { 4, 24, 18, 80 }, { 12, 45, 35, 60 }, { 20, 68, 58, 35 } };

    static final int NEUTRAL_LIGHT = 0xFFFFFFFF;
    static final int NEUTRAL_DARK = 0xFF2B2B2E;
    static final int NEUTRAL_AMOLED = 0xFF121214;

    int blurDp;
    int tintLight;
    int tintDark;
    int rim;
    int sentColor;
    int receivedColor;
    boolean sameColor;

    static GlassBubbleConfig defaults() {
        GlassBubbleConfig config = new GlassBubbleConfig();
        config.applyPreset(PRESET_BALANCED);
        return config;
    }

    GlassBubbleConfig copy() {
        GlassBubbleConfig copy = new GlassBubbleConfig();
        copy.blurDp = blurDp;
        copy.tintLight = tintLight;
        copy.tintDark = tintDark;
        copy.rim = rim;
        copy.sentColor = sentColor;
        copy.receivedColor = receivedColor;
        copy.sameColor = sameColor;
        return copy;
    }

    /** Sets the four values of a preset; the colours are kept. */
    void applyPreset(int preset) {
        int[] values = PRESETS[preset];
        blurDp = values[0];
        tintLight = values[1];
        tintDark = values[2];
        rim = values[3];
    }

    /** The preset the four values match, or -1. */
    int preset() {
        for (int index = 0; index < PRESETS.length; index++) {
            int[] values = PRESETS[index];
            if (blurDp == values[0] && tintLight == values[1] && tintDark == values[2] && rim == values[3]) return index;
        }
        return -1;
    }

    GlassBubbleConfig clamp() {
        blurDp = range(blurDp, MAX_BLUR_DP);
        tintLight = range(tintLight, MAX_TINT);
        tintDark = range(tintDark, MAX_TINT);
        rim = range(rim, MAX_RIM);
        if (sentColor != 0) sentColor |= 0xFF000000;
        if (receivedColor != 0) receivedColor |= 0xFF000000;
        return this;
    }

    private static int range(int value, int max) {
        return Math.max(0, Math.min(max, value));
    }

    /** Colour of the glass of sent bubbles. */
    int sent(int accent) {
        return sentColor != 0 ? sentColor : accent;
    }

    /** Colour of the glass of received bubbles. */
    int received(int accent, boolean dark, boolean amoled) {
        if (sameColor) return sent(accent);
        if (receivedColor != 0) return receivedColor;
        return neutral(dark, amoled);
    }

    static int neutral(boolean dark, boolean amoled) {
        if (!dark) return NEUTRAL_LIGHT;
        return amoled ? NEUTRAL_AMOLED : NEUTRAL_DARK;
    }

    static GlassBubbleConfig fromPrefs(Context context) {
        GlassBubbleConfig base = defaults();
        GlassBubbleConfig config = new GlassBubbleConfig();
        config.blurDp = NezumiPrefs.integer(context, NezumiPrefs.FROSTED_BLUR_DP, base.blurDp);
        config.tintLight = NezumiPrefs.integer(context, NezumiPrefs.FROSTED_TINT_LIGHT, base.tintLight);
        config.tintDark = NezumiPrefs.integer(context, NezumiPrefs.FROSTED_TINT_DARK, base.tintDark);
        config.rim = NezumiPrefs.integer(context, NezumiPrefs.FROSTED_RIM, base.rim);
        config.sentColor = NezumiPrefs.integer(context, NezumiPrefs.FROSTED_SENT_COLOR, 0);
        config.receivedColor = NezumiPrefs.integer(context, NezumiPrefs.FROSTED_RECEIVED_COLOR, 0);
        config.sameColor = NezumiPrefs.of(context).getBoolean(NezumiPrefs.FROSTED_SAME_COLOR, false);
        return config.clamp();
    }

    void save(Context context) {
        clamp();
        NezumiPrefs.of(context).edit()
            .putInt(NezumiPrefs.FROSTED_BLUR_DP, blurDp)
            .putInt(NezumiPrefs.FROSTED_TINT_LIGHT, tintLight)
            .putInt(NezumiPrefs.FROSTED_TINT_DARK, tintDark)
            .putInt(NezumiPrefs.FROSTED_RIM, rim)
            .putInt(NezumiPrefs.FROSTED_SENT_COLOR, sentColor)
            .putInt(NezumiPrefs.FROSTED_RECEIVED_COLOR, receivedColor)
            .putBoolean(NezumiPrefs.FROSTED_SAME_COLOR, sameColor)
            .apply();
    }
}
