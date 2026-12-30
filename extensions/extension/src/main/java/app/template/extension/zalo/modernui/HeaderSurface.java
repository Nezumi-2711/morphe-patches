package app.template.extension.zalo.modernui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import app.template.extension.zalo.navigation.LiquidGlassNav;
import app.template.extension.zalo.navigation.liquidglass.LiquidGlassView;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.settings.NezumiSettings;
import app.template.extension.zalo.ui.ZaloUi;

/**
 * The material of the floating chat header's blocks and menu: the liquid glass of the navigation bar with the
 * user's own look while that bar is glass, else an opaque block in the header colour.
 */
final class HeaderSurface {
    private HeaderSurface() { }

    private static final int SOLID_ELEVATION_DP = 3;
    /** The menu carries text over moving messages: its tint is never lighter than this percentage. */
    private static final int MENU_MIN_TINT = 65;

    /** Null when the glass is off or its patch is not in this APK. */
    static LiquidGlassNav.GlassConfig glass(Context context) {
        return NezumiSettings.isApplied("attachLiquidGlassNav") && NezumiPrefs.bool(context, NezumiPrefs.LIQUID_GLASS_NAV, true)
            ? LiquidGlassNav.GlassConfig.fromPrefs(context) : null;
    }

    /**
     * The blocks lie inside {@code frame}, so they show only the {@code list} on top of the chat background that the
     * frame paints. The menu lies above everything and shows the whole frame, banners included.
     */
    static FrameLayout create(Context context, ModernChat.Look look, LiquidGlassNav.GlassConfig config,
            ViewGroup frame, View list, boolean menu) {
        if (config == null) {
            FrameLayout solid = new FrameLayout(context);
            GradientDrawable fill = new GradientDrawable();
            fill.setColor(look.dark ? ChatStyle.blend(0xFFFFFFFF, look.headerSurface, 0.08f) : look.headerSurface);
            fill.setStroke(Math.max(1, ZaloUi.px(context, 1) / 2), look.headerDivider);
            solid.setBackground(fill);
            solid.setClipToOutline(true);
            solid.setElevation(ZaloUi.px(context, SOLID_ELEVATION_DP));
            return solid;
        }
        LiquidGlassView glass = new LiquidGlassView(context);
        glass.setBackdropSource(menu ? frame : list);
        glass.setBackdropBaseColor(look.headerSurface);
        if (!menu) glass.setBackdropUnderlay(canvas -> drawChatBackground(canvas, frame, list));
        glass.setDynamicBackground(true);
        LiquidGlassNav.GlassConfig own = config.copy();
        if (menu) {
            own.tintLight = Math.max(own.tintLight, MENU_MIN_TINT);
            own.tintDark = Math.max(own.tintDark, MENU_MIN_TINT);
            own.press = false;
        }
        LiquidGlassNav.applyLook(glass, context, own, look.dark);
        LiquidGlassNav.applyThemeEdge(glass, look.dark);
        return glass;
    }

    private static void drawChatBackground(Canvas canvas, ViewGroup frame, View list) {
        Drawable background = ModernChat.chatBackground(frame);
        if (background == null) return;
        int save = canvas.save();
        canvas.translate(-list.getX(), -list.getY());
        background.draw(canvas);
        canvas.restoreToCount(save);
    }

    static void setRadius(FrameLayout surface, float radius) {
        if (surface instanceof LiquidGlassView) ((LiquidGlassView) surface).setCornerRadius(radius);
        else ((GradientDrawable) surface.getBackground()).setCornerRadius(radius);
    }
}
