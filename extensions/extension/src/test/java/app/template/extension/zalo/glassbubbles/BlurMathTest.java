package app.template.extension.zalo.glassbubbles;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.junit.Test;

public class BlurMathTest {
    @Test
    public void constantImageIsUnchanged() {
        int[] pixels = new int[15 * 9];
        Arrays.fill(pixels, 0xFF336699);
        int[] expected = pixels.clone();
        BlurMath.blur(pixels, 15, 9, 4);
        assertArrayEquals(expected, pixels);
    }

    @Test
    public void radiusZeroChangesNothing() {
        int[] pixels = { 0xFF000000, 0xFFFFFFFF, 0xFF102030, 0xFF405060 };
        int[] expected = pixels.clone();
        BlurMath.blur(pixels, 2, 2, 0);
        assertArrayEquals(expected, pixels);
    }

    @Test
    public void spreadsASpotAndKeepsItsEnergy() {
        int size = 31;
        int[] pixels = new int[size * size];
        Arrays.fill(pixels, 0xFF000000);
        for (int y = 12; y < 19; y++) {
            for (int x = 12; x < 19; x++) pixels[y * size + x] = 0xFFFF0000;
        }
        long before = red(pixels);
        BlurMath.blur(pixels, size, size, 2);
        assertEquals(before, red(pixels), before * 0.03);
        assertTrue(((pixels[15 * size + 10] >> 16) & 0xFF) > 0);
        assertTrue(((pixels[15 * size + 15] >> 16) & 0xFF) < 255);
        for (int color : pixels) assertEquals(0xFF, color >>> 24);
    }

    private static long red(int[] pixels) {
        long sum = 0;
        for (int color : pixels) sum += (color >> 16) & 0xFF;
        return sum;
    }

    @Test
    public void saturationLeavesGreyAndDeepensColour() {
        int[] pixels = { 0xFF808080, 0xFF806060 };
        BlurMath.saturate(pixels, 1.3f);
        assertEquals(0xFF808080, pixels[0]);
        assertTrue(((pixels[1] >> 16) & 0xFF) > 0x80);
        assertTrue((pixels[1] & 0xFF) < 0x60);
    }

    @Test
    public void averageIsTheMeanColour() {
        assertEquals(0xFF804020, BlurMath.average(new int[] { 0xFFFF8040, 0xFF010000 }));
    }
}
