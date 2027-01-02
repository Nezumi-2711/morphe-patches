package app.template.extension.zalo.glassbubbles;

/** Box blur and saturation over ARGB pixels. No Android types, so it is unit tested. */
final class BlurMath {
    private BlurMath() { }

    /** Box passes per direction; three are close to a Gaussian. */
    private static final int PASSES = 3;

    /** Blurs {@code pixels} in place; edge pixels repeat outwards. A radius of 0 changes nothing. */
    static void blur(int[] pixels, int width, int height, int radius) {
        if (radius <= 0 || width <= 0 || height <= 0) return;
        int[] buffer = new int[pixels.length];
        for (int pass = 0; pass < PASSES; pass++) {
            // Rows of pixels into buffer, then columns of buffer back.
            for (int y = 0; y < height; y++) line(pixels, buffer, y * width, 1, width, radius);
            for (int x = 0; x < width; x++) line(buffer, pixels, x, width, height, radius);
        }
    }

    /** One sliding window over {@code length} pixels from {@code start}, {@code step} apart. */
    private static void line(int[] from, int[] to, int start, int step, int length, int radius) {
        int window = radius * 2 + 1;
        int half = window / 2;
        int a = 0;
        int r = 0;
        int g = 0;
        int b = 0;
        for (int index = -radius; index <= radius; index++) {
            int color = from[start + clamp(index, length) * step];
            a += color >>> 24;
            r += (color >> 16) & 0xFF;
            g += (color >> 8) & 0xFF;
            b += color & 0xFF;
        }
        for (int index = 0; index < length; index++) {
            to[start + index * step] = ((a + half) / window << 24) | ((r + half) / window << 16)
                | ((g + half) / window << 8) | (b + half) / window;
            int out = from[start + clamp(index - radius, length) * step];
            int in = from[start + clamp(index + radius + 1, length) * step];
            a += (in >>> 24) - (out >>> 24);
            r += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
            g += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
            b += (in & 0xFF) - (out & 0xFF);
        }
    }

    private static int clamp(int index, int length) {
        return index < 0 ? 0 : index >= length ? length - 1 : index;
    }

    /** Scales each pixel's distance from its grey by {@code amount}; greys are unchanged. */
    static void saturate(int[] pixels, float amount) {
        int scale = Math.round(amount * 256);
        for (int index = 0; index < pixels.length; index++) {
            int color = pixels[index];
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8) & 0xFF;
            int b = color & 0xFF;
            int grey = (r * 54 + g * 183 + b * 19) >> 8;
            r = channel(grey + (((r - grey) * scale) >> 8));
            g = channel(grey + (((g - grey) * scale) >> 8));
            b = channel(grey + (((b - grey) * scale) >> 8));
            pixels[index] = (color & 0xFF000000) | (r << 16) | (g << 8) | b;
        }
    }

    private static int channel(int value) {
        return value < 0 ? 0 : value > 255 ? 255 : value;
    }

    /** The mean colour of the pixels, opaque. */
    static int average(int[] pixels) {
        if (pixels.length == 0) return 0xFF000000;
        long r = 0;
        long g = 0;
        long b = 0;
        for (int color : pixels) {
            r += (color >> 16) & 0xFF;
            g += (color >> 8) & 0xFF;
            b += color & 0xFF;
        }
        int count = pixels.length;
        return 0xFF000000 | (int) (r / count) << 16 | (int) (g / count) << 8 | (int) (b / count);
    }
}
