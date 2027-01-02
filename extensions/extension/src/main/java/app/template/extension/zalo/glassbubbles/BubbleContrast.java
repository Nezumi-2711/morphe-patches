package app.template.extension.zalo.glassbubbles;

/**
 * Text colours on the glass (WCAG contrast): a colour that is too faint against the bubble moves
 * towards the theme's primary text colour. No Android types, so the rule is unit tested.
 */
final class BubbleContrast {
    private BubbleContrast() { }

    /** A colour with at least this contrast is left alone. */
    static final double KEEP = 3.0;
    /** A colour below {@link #KEEP} is moved until it has this contrast. */
    static final double TARGET = 4.5;
    private static final int STEPS = 20;

    static double luminance(int color) {
        return 0.2126 * linear((color >> 16) & 0xFF) + 0.7152 * linear((color >> 8) & 0xFF)
            + 0.0722 * linear(color & 0xFF);
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    /** Contrast of {@code color} (its alpha counted) drawn on the opaque {@code background}, 1 to 21. */
    static double ratio(int color, int background) {
        double first = luminance(over(color, background));
        double second = luminance(background);
        return (Math.max(first, second) + 0.05) / (Math.min(first, second) + 0.05);
    }

    /** {@code color} composited on the opaque {@code background}. */
    static int over(int color, int background) {
        return mix(background, color | 0xFF000000, (color >>> 24) / 255f);
    }

    /** {@code amount} (0..1) of the way from {@code from} to {@code to}, alpha included. */
    static int mix(int from, int to, float amount) {
        int result = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int start = (from >>> shift) & 0xFF;
            int end = (to >>> shift) & 0xFF;
            result |= Math.round(start + (end - start) * amount) << shift;
        }
        return result;
    }

    /** Near-white text belongs on a coloured button, badge or picture, not on the glass. */
    private static boolean nearWhite(int color) {
        return ((color >> 16) & 0xFF) >= 0xF0 && ((color >> 8) & 0xFF) >= 0xF0 && (color & 0xFF) >= 0xF0;
    }

    /**
     * The colour to draw text of {@code color} in on {@code background}: itself when its contrast is at
     * least {@link #KEEP} (or it is transparent or near white), else the first step towards
     * {@code primary} with {@link #TARGET}, or {@code primary} when none reaches it.
     */
    static int adjust(int color, int background, int primary) {
        if ((color >>> 24) == 0 || nearWhite(color) || ratio(color, background) >= KEEP) return color;
        for (int step = 1; step < STEPS; step++) {
            int mixed = mix(color, primary, step / (float) STEPS);
            if (ratio(mixed, background) >= TARGET) return mixed;
        }
        return primary;
    }
}
