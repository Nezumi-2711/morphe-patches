package app.template.extension.zalo.modernui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.widget.FrameLayout;

import app.template.extension.zalo.ui.ZaloUi;

/** The material of the floating chat header's blocks and menu: an opaque rounded block with a soft shadow. */
final class HeaderSurface {
    private HeaderSurface() { }

    private static final int LIGHT = 0xFFFFFFFF;
    private static final int DARK = 0xFF242426;
    /** A shadow does not show on a dark chat, so there the block has a faint edge. */
    private static final int DARK_EDGE = 0x14FFFFFF;
    private static final int ELEVATION_DP = 5;

    static FrameLayout create(Context context, boolean dark) {
        FrameLayout surface = new FrameLayout(context);
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(dark ? DARK : LIGHT);
        if (dark) fill.setStroke(ZaloUi.px(context, 1), DARK_EDGE);
        surface.setBackground(fill);
        surface.setClipToOutline(true);
        surface.setElevation(ZaloUi.px(context, ELEVATION_DP));
        return surface;
    }

    static void setRadius(FrameLayout surface, float radius) {
        ((GradientDrawable) surface.getBackground()).setCornerRadius(radius);
    }
}
