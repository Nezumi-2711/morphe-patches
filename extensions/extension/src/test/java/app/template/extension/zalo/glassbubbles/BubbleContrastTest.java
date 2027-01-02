package app.template.extension.zalo.glassbubbles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BubbleContrastTest {
    private static final int BLACK = 0xFF000000;
    private static final int WHITE = 0xFFFFFFFF;

    @Test
    public void ratioBounds() {
        assertEquals(21.0, BubbleContrast.ratio(BLACK, WHITE), 0.01);
        assertEquals(1.0, BubbleContrast.ratio(WHITE, WHITE), 0.01);
        assertEquals(1.0, BubbleContrast.ratio(0x00000000, WHITE), 0.01);
    }

    @Test
    public void readableColourIsUntouched() {
        int grey = 0xFF6B7280;
        assertTrue(BubbleContrast.ratio(grey, WHITE) >= 3);
        assertEquals(grey, BubbleContrast.adjust(grey, WHITE, BLACK));
    }

    @Test
    public void faintColourMovesUntilItReachesTarget() {
        int background = 0xFF6B93C8;
        int faint = 0xFF7A8699;
        assertTrue(BubbleContrast.ratio(faint, background) < 3);
        int adjusted = BubbleContrast.adjust(faint, background, BLACK);
        assertTrue(BubbleContrast.ratio(adjusted, background) >= 4.5);
        assertTrue(adjusted != BLACK);
    }

    @Test
    public void primaryWhenTargetIsOutOfReach() {
        int background = 0xFF777777;
        int primary = 0xFF555555;
        assertEquals(primary, BubbleContrast.adjust(0xFF808080, background, primary));
    }

    @Test
    public void primaryAndNearWhiteStay() {
        assertEquals(BLACK, BubbleContrast.adjust(BLACK, 0xFF202020, BLACK));
        assertEquals(WHITE, BubbleContrast.adjust(WHITE, 0xFFF0F0F0, BLACK));
    }
}
