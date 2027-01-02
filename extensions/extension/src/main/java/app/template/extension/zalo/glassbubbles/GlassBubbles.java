package app.template.extension.zalo.glassbubbles;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.TransitionDrawable;
import android.os.SystemClock;
import android.text.Spannable;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.modernui.ChatStyle;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.settings.NezumiSettings;
import app.template.extension.zalo.ui.ZaloUi;

/**
 * Frosted glass chat bubbles: the wallpaper, blurred once, shows through each bubble under a tint and
 * a rim. The bubble and reply card hooks are shared with Modern UI: {@code ModernChat.drawBubble} and
 * {@code ModernChat.quoteBackground} ask here first, and false leaves the drawing to Modern UI or
 * Zalo. Every entry point falls back to that on failure.
 *
 * <p>Scrolling moves a row without drawing it again, which would carry its piece of wallpaper along.
 * So each row drawn with the backdrop is remembered with its place in the chat, and a pre-draw
 * listener of the chat redraws the rows that have moved.
 */
public final class GlassBubbles {
    private GlassBubbles() { }

    private static final String TAG = "GlassBubbles";
    private static final String CHAT_FRAME = "com.zing.zalo.ui.chat.ChatFrameLayout";
    private static final String GROUP_CALL_ROW = "com.zing.zalo.ui.chat.chatrow.ChatRowGroupCall";
    private static final int FALLBACK_ACCENT = 0xFF0068FF;
    private static final long LOOK_TTL_MS = 1000;
    /** Extra tint of the reply card over that of a bubble: this share of what is left to opaque. */
    private static final float QUOTE_DENSER = 0.25f;
    private static final int QUOTE_SENT = 1 << 4;

    // ==================== look ====================

    /** Settings and theme for one context, read at most once a second. */
    private static final class Look {
        WeakReference<Context> owner;
        long at;
        boolean enabled;
        boolean dark;
        boolean amoled;
        float density;
        GlassBubbleConfig config;
        int accent;
        int primary;
        int page;
        int tintSent;
        int tintReceived;
        int quoteSent;
        int quoteReceived;
    }

    private static Look lastLook;
    private static Boolean applied;

    private static Look look(Context context) {
        Look look = lastLook;
        long now = SystemClock.uptimeMillis();
        if (look != null && look.owner.get() == context && now - look.at < LOOK_TTL_MS) return look;
        if (applied == null) applied = NezumiSettings.isApplied("attachFrostedBubbles");
        Look fresh = new Look();
        fresh.owner = new WeakReference<>(context);
        fresh.at = now;
        fresh.enabled = applied && NezumiPrefs.of(context).getBoolean(NezumiPrefs.FROSTED_BUBBLES, false);
        if (fresh.enabled) {
            fresh.density = context.getResources().getDisplayMetrics().density;
            fresh.dark = ZaloUi.isDarkMode(context);
            fresh.amoled = fresh.dark && ZaloUi.attrColor(context, "layer_background", 0) == 0xFF000000;
            fresh.config = GlassBubbleConfig.fromPrefs(context);
            fresh.accent = ZaloUi.brand(FALLBACK_ACCENT) | 0xFF000000;
            fresh.primary = ZaloUi.primaryText(context, fresh.dark) | 0xFF000000;
            fresh.page = ZaloUi.attrColor(context, "layer_background", fresh.dark ? 0xFF121212 : 0xFFFFFFFF) | 0xFF000000;
            int percent = fresh.dark ? fresh.config.tintDark : fresh.config.tintLight;
            fresh.tintSent = GlassPainter.tint(fresh.config.sent(fresh.accent), percent);
            fresh.tintReceived = GlassPainter.tint(
                fresh.config.received(fresh.accent, fresh.dark, fresh.amoled), percent);
            int denser = percent + Math.round((100 - percent) * QUOTE_DENSER);
            fresh.quoteSent = GlassPainter.tint(fresh.tintSent, denser);
            fresh.quoteReceived = GlassPainter.tint(fresh.tintReceived, denser);
        }
        lastLook = fresh;
        return fresh;
    }

    /** After the settings changed: read them again, and give text its stock colours until the next draw. */
    static void settingsChanged() {
        lastLook = null;
        ROWS.clear();
        GlassText.restoreAll();
    }

    // ==================== rows ====================

    /** A row drawn as glass. References no view strongly, so the weak map can drop it. */
    private static final class Tracked {
        WeakReference<View> frame;
        /** The colour its text is read against. */
        int background;
        /** Whether the blur is on, so a change of wallpaper has to redraw the row. */
        boolean watched;
        /** The backdrop it was drawn with, 0 for none: only then does its position matter. */
        int backdrop;
        /** Its bubble is glass (a row may have a glass reply card only). */
        boolean bubble;
        /** The reply card was drawn in this pass; the bubble hook, which runs next, consumes it. */
        boolean quoted;
        float x;
        float y;
    }

    private static final WeakHashMap<View, Tracked> ROWS = new WeakHashMap<>();
    private static final WeakHashMap<View, Watcher> WATCHERS = new WeakHashMap<>();
    private static final float[] POSITION = new float[2];

    /** What one draw of a row needs of the chat behind it. */
    private static final class Behind {
        WallpaperBlur.Backdrop backdrop;
        float originX;
        float originY;
        int base;
    }

    private static final Behind BEHIND = new Behind();

    /**
     * Finds the chat behind {@code row}, renders the backdrop and remembers the row. Null when the row
     * is not inside a chat (a long-press copy), which leaves it to Modern UI or Zalo.
     */
    private static Behind behind(View row, Look look, boolean sent) {
        View frame = chatFrame(row);
        if (frame == null || !position(row, frame, POSITION)) return null;
        Drawable wallpaper = chatBackground(frame);
        BEHIND.backdrop = null;
        BEHIND.base = look.page;
        boolean blur = look.config.blurDp > 0;
        if (wallpaper instanceof ColorDrawable) {
            BEHIND.base = ((ColorDrawable) wallpaper).getColor() | 0xFF000000;
        } else if (wallpaper != null && blur) {
            BEHIND.backdrop = WallpaperBlur.get(wallpaper, look.config.blurDp, look.density);
            if (BEHIND.backdrop != null) {
                Rect bounds = wallpaper.getBounds();
                BEHIND.originX = bounds.left - POSITION[0];
                BEHIND.originY = bounds.top - POSITION[1];
                BEHIND.base = BEHIND.backdrop.average;
            }
            if (WallpaperBlur.settling(wallpaper)) row.postInvalidateDelayed(WallpaperBlur.REFRESH_MS);
        }

        Tracked tracked = ROWS.get(row);
        if (tracked == null) {
            tracked = new Tracked();
            ROWS.put(row, tracked);
        }
        if (tracked.frame == null || tracked.frame.get() != frame) tracked.frame = new WeakReference<>(frame);
        tracked.background = BubbleContrast.over(sent ? look.tintSent : look.tintReceived, BEHIND.base);
        tracked.watched = blur;
        tracked.backdrop = BEHIND.backdrop == null ? 0 : BEHIND.backdrop.id;
        tracked.x = POSITION[0];
        tracked.y = POSITION[1];
        if (blur) watch(frame);
        return BEHIND;
    }

    private static View chatFrame(View row) {
        for (ViewParent parent = row.getParent(); parent instanceof View; parent = parent.getParent()) {
            for (Class<?> type = parent.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
                if (CHAT_FRAME.equals(type.getName())) return (View) parent;
            }
        }
        return null;
    }

    /** The row's top left corner in the chat frame's coordinates. */
    private static boolean position(View row, View frame, float[] out) {
        float x = 0;
        float y = 0;
        View view = row;
        while (view != frame) {
            x += view.getLeft() + view.getTranslationX();
            y += view.getTop() + view.getTranslationY();
            ViewParent parent = view.getParent();
            if (!(parent instanceof View)) return false;
            view = (View) parent;
            if (view != frame) {
                x -= view.getScrollX();
                y -= view.getScrollY();
            }
        }
        out[0] = x;
        out[1] = y;
        return true;
    }

    private static Method imageBackground;

    /**
     * {@code ChatFrameLayout.getImageBackground()}: what it paints behind the messages, or null. Zalo fades
     * a loaded wallpaper in over the plain colour; the glass takes the wallpaper itself from the first
     * frame, or the bubbles would show the plain colour and change once the fade is over.
     */
    private static Drawable chatBackground(View frame) {
        try {
            if (imageBackground == null || !imageBackground.getDeclaringClass().isInstance(frame)) {
                imageBackground = frame.getClass().getMethod("getImageBackground");
            }
            Drawable background = (Drawable) imageBackground.invoke(frame);
            if (background instanceof TransitionDrawable) {
                TransitionDrawable fade = (TransitionDrawable) background;
                int layers = fade.getNumberOfLayers();
                if (layers > 0) return fade.getDrawable(layers - 1);
            }
            return background;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "chat background unavailable", failure);
            return null;
        }
    }

    // ==================== scrolling ====================

    private static void watch(View frame) {
        Watcher watcher = WATCHERS.get(frame);
        if (watcher == null) {
            watcher = new Watcher(frame);
            frame.addOnAttachStateChangeListener(watcher);
            WATCHERS.put(frame, watcher);
        }
        watcher.add(frame);
    }

    /** Redraws the rows of one chat frame that no longer match the wallpaper behind them. */
    private static final class Watcher implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private final WeakReference<View> frame;
        private WeakReference<Drawable> wallpaper = new WeakReference<>(null);
        private final Rect bounds = new Rect();
        private final float[] position = new float[2];
        private boolean added;
        private int width;
        private int height;

        Watcher(View frame) {
            this.frame = new WeakReference<>(frame);
        }

        void add(View view) {
            if (added || !view.isAttachedToWindow()) return;
            remember(chatBackground(view));
            view.getViewTreeObserver().addOnPreDrawListener(this);
            added = true;
        }

        private void remember(Drawable drawable) {
            wallpaper = new WeakReference<>(drawable);
            if (drawable != null) bounds.set(drawable.getBounds());
        }

        @Override
        public boolean onPreDraw() {
            try {
                View view = frame.get();
                if (view == null) return true;
                if (view.getWidth() != width || view.getHeight() != height) {
                    width = view.getWidth();
                    height = view.getHeight();
                    // The chat places its wallpaper while drawing, after this pass: look once more.
                    view.postInvalidateOnAnimation();
                }
                Drawable current = chatBackground(view);
                boolean changed = current != wallpaper.get()
                    || current != null && !current.getBounds().equals(bounds);
                if (changed) remember(current);
                // Only a move or a change invalidates, so a redraw does not schedule another one.
                for (Map.Entry<View, Tracked> entry : ROWS.entrySet()) {
                    View row = entry.getKey();
                    Tracked tracked = entry.getValue();
                    if (row == null || tracked.frame.get() != view || !tracked.watched || !row.isAttachedToWindow()) continue;
                    boolean moved = tracked.backdrop != 0 && position(row, view, position)
                        && (position[0] != tracked.x || position[1] != tracked.y);
                    if (moved) {
                        // A row that is not drawn again (off screen) must not ask every frame.
                        tracked.x = position[0];
                        tracked.y = position[1];
                    }
                    if (moved || changed) row.invalidate();
                }
            } catch (RuntimeException failure) {
                NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "scroll tracking failed", failure);
            }
            return true;
        }

        @Override
        public void onViewAttachedToWindow(View view) { }

        @Override
        public void onViewDetachedFromWindow(View view) {
            if (!added) return;
            view.getViewTreeObserver().removeOnPreDrawListener(this);
            added = false;
        }
    }

    // ==================== bubble ====================

    /**
     * From {@code ModernChat.drawBubble}, the prologue of {@code ChatRow.R}: draws the glass in
     * {@code [l, t, r, b]} and adjusts the row's text colours. {@code flags} as in {@link ChatStyle}.
     */
    public static boolean drawBubble(int flags, View row, Canvas canvas, int l, int t, int r, int b) {
        try {
            Look look = look(row.getContext());
            Behind behind = null;
            boolean sent = ChatStyle.has(flags, ChatStyle.FLAG_SENT);
            if (look.enabled && ChatStyle.restyles(ChatStyle.style(flags), ChatStyle.mode(flags)) && !isStickerRow(row)) {
                behind = behind(row, look, sent);
            }
            if (behind == null) {
                release(row);
                return false;
            }
            float density = look.density;
            // A card stands on its own: all corners round, whatever the rows around it.
            boolean card = GROUP_CALL_ROW.equals(row.getClass().getName());
            float[] radii = ChatStyle.corners(Math.round(ChatStyle.RADIUS_DP * density),
                Math.round(ChatStyle.JOIN_RADIUS_DP * density), sent,
                card || ChatStyle.has(flags, ChatStyle.FLAG_FIRST), card || ChatStyle.has(flags, ChatStyle.FLAG_LAST));
            boolean pressed = ChatStyle.has(flags, ChatStyle.FLAG_PRESSED);
            GlassPainter.draw(canvas, l, t, r, b, radii, behind.backdrop, behind.originX, behind.originY,
                sent ? look.tintSent : look.tintReceived, look.config.rim, look.dark, density, pressed,
                !pressed && ChatStyle.has(flags, ChatStyle.FLAG_HIGHLIGHT) ? look.accent : 0);
            Tracked tracked = ROWS.get(row);
            tracked.bubble = true;
            tracked.quoted = false;
            GlassText.apply(row, tracked.background, look.primary);
            return true;
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "bubble drawing failed", failure);
            return false;
        }
    }

    /** The row's bubble is not glass: its text gets the stock colours and, without a reply card, it is forgotten. */
    private static void release(View row) {
        Tracked tracked = ROWS.get(row);
        if (tracked != null) {
            if (tracked.quoted) {
                tracked.quoted = false;
                tracked.bubble = false;
            } else {
                ROWS.remove(row);
            }
        }
        GlassText.restore(row);
    }

    private static boolean isStickerRow(View row) {
        for (Class<?> type = row.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
            if (ChatStyle.isStickerRow(type.getName())) return true;
        }
        return false;
    }

    // ==================== reply card ====================

    private static final Paint BAR = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * From {@code ModernChat.quoteBackground}, in {@code ChatRow.Q}, which runs before the bubble is
     * drawn: the reply card in the same glass with a denser tint and no rim, and its accent bar.
     */
    public static boolean quoteBackground(Drawable background, Canvas canvas, View row, int modeSent, RectF bar) {
        try {
            Look look = look(row.getContext());
            Behind behind = null;
            boolean sent = (modeSent & QUOTE_SENT) != 0;
            if (look.enabled && ChatStyle.restyles(0, modeSent & 0xF)) behind = behind(row, look, sent);
            if (behind == null) {
                GlassText.restoreQuote(row);
                return false;
            }
            Rect bounds = background.getBounds();
            float radius = Math.round(ChatStyle.QUOTE_RADIUS_DP * look.density);
            int tint = sent ? look.quoteSent : look.quoteReceived;
            GlassPainter.draw(canvas, bounds.left, bounds.top, bounds.right, bounds.bottom,
                ChatStyle.corners(radius, radius, sent, true, true), behind.backdrop, behind.originX, behind.originY,
                tint, 0, look.dark, look.density, false, 0);
            BAR.setColor(look.accent);
            float round = Math.min(bar.width(), bar.height()) / 2f;
            canvas.drawRoundRect(bar, round, round, BAR);
            ROWS.get(row).quoted = true;
            GlassText.applyQuote(row, BubbleContrast.over(tint, behind.base), look.primary);
            return true;
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "reply card failed", failure);
            return false;
        }
    }

    // ==================== time inside the bubble ====================

    /**
     * {@code ChatRow.c0}, right before the time is drawn inside a bubble. Zalo sets this shared
     * paint's colour just before, so it is adjusted here rather than with the other text.
     */
    public static void timePaint(View row, Paint paint) {
        try {
            Tracked tracked = ROWS.get(row);
            Look look = look(row.getContext());
            if (tracked != null && tracked.bubble && look.enabled) GlassText.tint(paint, tracked.background, look.primary);
            else GlassText.restore(paint);
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "time colour failed", failure);
        }
    }

    // ==================== coloured spans ====================

    /**
     * {@code ChatRowFile.O2}: the status line of a file ("Download to keep it", "Expired"). Zalo colours it
     * with spans, which override the paint, so each is replaced by one that follows the glass.
     */
    public static CharSequence fileStatus(View row, CharSequence status) {
        try {
            if (!(status instanceof Spannable)) return status;
            Spannable text = (Spannable) status;
            for (ForegroundColorSpan span : text.getSpans(0, text.length(), ForegroundColorSpan.class)) {
                if (span instanceof GlassColorSpan) continue;
                int start = text.getSpanStart(span);
                int end = text.getSpanEnd(span);
                int flags = text.getSpanFlags(span);
                text.removeSpan(span);
                text.setSpan(new GlassColorSpan(row, span.getForegroundColor()), start, end, flags);
            }
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "file status colour failed", failure);
        }
        return status;
    }

    /** {@code color}, or a more readable one when {@code row}'s bubble is glass and it is too faint there. */
    public static int textColor(View row, int color) {
        try {
            Tracked tracked = row == null ? null : ROWS.get(row);
            if (tracked == null || !tracked.bubble) return color;
            Look look = look(row.getContext());
            return look.enabled ? BubbleContrast.adjust(color, tracked.background, look.primary) : color;
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "text colour failed", failure);
            return color;
        }
    }
}
