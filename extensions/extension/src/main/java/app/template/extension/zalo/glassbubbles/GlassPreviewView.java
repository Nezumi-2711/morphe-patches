package app.template.extension.zalo.glassbubbles;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.modernui.ChatStyle;
import app.template.extension.zalo.ui.ZaloUi;

/**
 * The dialog's live preview: a short chat over a wallpaper that stays still, drawn with the same glass
 * routine and text colour rule as real bubbles. It scrolls by itself, back and forth; a touch lets the
 * user scroll and pauses it for a moment.
 */
final class GlassPreviewView extends View {
    static final int BG_DARK = 0;
    static final int BG_BRIGHT = 1;
    static final int BG_NONE = 2;

    /** One way from end to end. */
    private static final double LEG_MS = 12000;
    private static final long HOLD_MS = 2500;

    private static final int TEXT = 0;
    private static final int LINK = 1;
    private static final int CALL = 2;
    private static final int QUOTE = 3;
    private static final int VOICE = 4;
    private static final int FILE = 5;
    private static final int PHOTO = 6;

    private static final class Message {
        final int kind;
        final boolean sent;
        final String first;
        final String second;

        Message(int kind, boolean sent, String first, String second) {
            this.kind = kind;
            this.sent = sent;
            this.first = first;
            this.second = second;
        }
    }

    private final boolean dark;
    private final boolean amoled;
    private final int page;
    private final int primary;
    private final int secondary;
    private final int accent;
    private final float density;
    private final boolean vietnamese;
    private final List<Message> messages = new ArrayList<>();

    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    private GlassBubbleConfig config;
    private int background = BG_DARK;
    private BitmapDrawable[] wallpapers;

    private float scroll;
    private float contentHeight;
    private boolean running;
    private double phase;
    private long lastTick;
    private long holdUntil;
    private boolean touching;
    private float touchY;
    private final OverScroller fling;
    private VelocityTracker velocity;

    GlassPreviewView(Context context, boolean dark, boolean vietnamese, GlassBubbleConfig config) {
        super(context);
        this.dark = dark;
        this.vietnamese = vietnamese;
        this.config = config;
        amoled = dark && ZaloUi.attrColor(context, "layer_background", 0) == 0xFF000000;
        page = ZaloUi.attrColor(context, "layer_background", dark ? 0xFF121212 : 0xFFFFFFFF) | 0xFF000000;
        primary = ZaloUi.primaryText(context, dark) | 0xFF000000;
        secondary = ZaloUi.secondaryText(dark);
        accent = ZaloUi.brand(0xFF0068FF) | 0xFF000000;
        density = context.getResources().getDisplayMetrics().density;
        fling = new OverScroller(context);
        running = animationsOn(context);
        buildMessages();
    }

    private static boolean animationsOn(Context context) {
        try {
            return Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        } catch (RuntimeException failure) {
            return true;
        }
    }

    private void buildMessages() {
        add(TEXT, false, s("Tối nay đi ăn không?", "Dinner tonight?"), null);
        add(TEXT, false, s("Quán mới mở đầu hẻm", "The new place down the alley"), null);
        add(TEXT, true, s("Đi chứ, mấy giờ?", "Sure, what time?"), null);
        add(CALL, true, s("Bạn đã huỷ", "You cancelled"), null);
        add(CALL, false, s("Bạn bị nhỡ", "Missed call"), null);
        add(QUOTE, true, s("7 giờ nha", "Let's say 7"), s("Quán mới mở đầu hẻm", "The new place down the alley"));
        add(LINK, false, s("Địa chỉ đây:", "Here it is:"), "https://example.com/quan-an");
        add(VOICE, false, "0:12", null);
        add(FILE, true, s("Thực đơn.pdf", "Menu.pdf"), "245 KB");
        add(PHOTO, false, null, null);
        add(TEXT, true, s("Hẹn gặp ở quán", "See you there"), null);
    }

    private String s(String vi, String en) {
        return vietnamese ? vi : en;
    }

    private void add(int kind, boolean sent, String first, String second) {
        messages.add(new Message(kind, sent, first, second));
    }

    void setConfig(GlassBubbleConfig config) {
        this.config = config;
        invalidate();
    }

    int background() {
        return background;
    }

    void setBackgroundKind(int kind) {
        background = kind;
        invalidate();
    }

    boolean isRunning() {
        return running;
    }

    void setRunning(boolean value) {
        running = value;
        holdUntil = 0;
        syncPhase();
    }

    // ==================== scrolling ====================

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            long elapsed = Math.min(50, now - lastTick);
            lastTick = now;
            float before = scroll;
            if (fling.computeScrollOffset()) {
                scroll = fling.getCurrY();
                holdUntil = now + HOLD_MS;
            } else if (running && !touching) {
                if (holdUntil != 0) {
                    if (now > holdUntil) {
                        holdUntil = 0;
                        syncPhase();
                    }
                } else {
                    phase = (phase + elapsed / LEG_MS) % 2;
                    scroll = (float) ((1 - Math.cos(Math.PI * phase)) / 2) * range();
                }
            }
            if (scroll != before) invalidate();
            postOnAnimation(this);
        }
    };

    private float range() {
        return Math.max(0, contentHeight - getHeight());
    }

    /** The point of the current leg that matches where the list is, so it goes on from there. */
    private void syncPhase() {
        float range = range();
        double position = range <= 0 ? 0 : Math.max(0, Math.min(1, scroll / range));
        double x = Math.acos(1 - 2 * position) / Math.PI;
        phase = phase % 2 < 1 ? x : 2 - x;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        lastTick = SystemClock.uptimeMillis();
        postOnAnimation(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (velocity == null) velocity = VelocityTracker.obtain();
        velocity.addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                fling.forceFinished(true);
                touching = true;
                touchY = event.getY();
                break;
            case MotionEvent.ACTION_MOVE:
                scroll = Math.max(0, Math.min(range(), scroll + touchY - event.getY()));
                touchY = event.getY();
                invalidate();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touching = false;
                velocity.computeCurrentVelocity(1000);
                if (Math.abs(velocity.getYVelocity()) > ViewConfiguration.get(getContext()).getScaledMinimumFlingVelocity()) {
                    fling.fling(0, Math.round(scroll), 0, Math.round(-velocity.getYVelocity()), 0, 0, 0, Math.round(range()));
                }
                velocity.recycle();
                velocity = null;
                break;
            default:
                return true;
        }
        holdUntil = SystemClock.uptimeMillis() + HOLD_MS;
        return true;
    }

    // ==================== drawing ====================

    private float dp(float value) {
        return value * density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        try {
            drawPreview(canvas);
        } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, "GlassPreview", "preview failed", failure);
        }
    }

    private void drawPreview(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        WallpaperBlur.Backdrop backdrop = null;
        int base = page;
        canvas.drawColor(page);
        if (background != BG_NONE) {
            BitmapDrawable wallpaper = wallpaper(background, width, height);
            wallpaper.draw(canvas);
            if (config.blurDp > 0) backdrop = WallpaperBlur.get(wallpaper, config.blurDp, density);
            if (backdrop != null) base = backdrop.average;
        }

        int percent = dark ? config.tintDark : config.tintLight;
        int sentTint = GlassPainter.tint(config.sent(accent), percent);
        int receivedTint = GlassPainter.tint(config.received(accent, dark, amoled), percent);
        float y = dp(8) - scroll;
        for (int index = 0; index < messages.size(); index++) {
            Message message = messages.get(index);
            boolean first = index == 0 || messages.get(index - 1).sent != message.sent;
            boolean last = index == messages.size() - 1 || messages.get(index + 1).sent != message.sent;
            if (index > 0) y += dp(first ? 8 : 2);
            y = drawMessage(canvas, message, y, first, last, width, backdrop, base,
                message.sent ? sentTint : receivedTint, percent);
        }
        float total = y + scroll + dp(10);
        if (total != contentHeight) {
            contentHeight = total;
            scroll = Math.max(0, Math.min(range(), scroll));
        }
    }

    private float drawMessage(Canvas canvas, Message message, float top, boolean first, boolean last, int width,
            WallpaperBlur.Backdrop backdrop, int base, int tint, int percent) {
        float edge = dp(8);
        int over = BubbleContrast.over(tint, base);
        if (message.kind == QUOTE) {
            int denser = GlassPainter.tint(tint, percent + Math.round((100 - percent) * 0.25f));
            float cardWidth = Math.max(measure(message.second, 12), measure(s("Minh Anh", "Minh Anh"), 12)) + dp(21);
            float left = width - edge - cardWidth;
            float radius = dp(ChatStyle.QUOTE_RADIUS_DP);
            GlassPainter.draw(canvas, left, top, left + cardWidth, top + dp(38),
                ChatStyle.corners(radius, radius, true, true, true), backdrop, 0, 0, denser, 0, dark, density, false, 0);
            shape.setColor(accent);
            rect.set(left + dp(7), top + dp(6), left + dp(10), top + dp(32));
            canvas.drawRoundRect(rect, dp(1.5f), dp(1.5f), shape);
            int quote = BubbleContrast.over(denser, base);
            line(canvas, "Minh Anh", left + dp(15), top + dp(17), 12, primary, quote, true);
            line(canvas, message.second, left + dp(15), top + dp(31), 12, secondary, quote, false);
            top += dp(40);
        }

        float bubbleWidth;
        float bubbleHeight;
        switch (message.kind) {
            case LINK:
                bubbleWidth = Math.max(measure(message.first, 12.5f), measure(message.second, 12.5f)) + dp(20);
                bubbleHeight = dp(44);
                break;
            case CALL:
                bubbleWidth = dp(170);
                bubbleHeight = dp(74);
                break;
            case VOICE:
            case FILE:
                bubbleWidth = dp(180);
                bubbleHeight = dp(46);
                break;
            case PHOTO:
                bubbleWidth = dp(150);
                bubbleHeight = dp(96);
                break;
            default:
                bubbleWidth = measure(message.first, 12.5f) + dp(20);
                bubbleHeight = dp(28);
                break;
        }
        bubbleWidth = Math.min(bubbleWidth, width - edge * 2);
        float left = message.sent ? width - edge - bubbleWidth : edge;
        float bottom = top + bubbleHeight;
        if (message.kind == PHOTO) {
            drawPhoto(canvas, left, top, left + bubbleWidth, bottom);
            return bottom;
        }
        boolean card = message.kind == CALL;
        GlassPainter.draw(canvas, left, top, left + bubbleWidth, bottom,
            ChatStyle.corners(dp(ChatStyle.RADIUS_DP), dp(ChatStyle.JOIN_RADIUS_DP), message.sent, card || first, card || last),
            backdrop, 0, 0, tint, config.rim, dark, density, false, 0);
        float x = left + dp(10);
        switch (message.kind) {
            case LINK:
                line(canvas, message.first, x, top + dp(18), 12.5f, primary, over, false);
                line(canvas, message.second, x, top + dp(35), 12.5f, dark ? 0xFF7FB6FF : 0xFF1A73E8, over, false);
                break;
            case CALL:
                line(canvas, message.first, x, top + dp(18), 12.5f, message.sent ? primary : 0xFFE5393F, over, true);
                line(canvas, s("Cuộc gọi thoại", "Voice call"), x, top + dp(36), 12, secondary, over, false);
                shape.setColor(0x598C94A0);
                canvas.drawRect(x, top + dp(46), left + bubbleWidth - dp(10), top + dp(46) + Math.max(1f, dp(0.5f)), shape);
                String call = s("GỌI LẠI", "CALL BACK");
                line(canvas, call, left + (bubbleWidth - measure(call, 12)) / 2, top + dp(64), 12,
                    dark ? BubbleContrast.mix(accent, 0xFFFFFFFF, 0.45f) : accent, over, true);
                break;
            case VOICE:
                dot(canvas, x, top, null);
                shape.setColor((primary & 0x00FFFFFF) | 0x8C000000);
                for (int bar = 0; bar < 18; bar++) {
                    float height = dp(5 + (bar * 7 % 13));
                    float barX = x + dp(44 + bar * 5);
                    canvas.drawRect(barX, top + (bubbleHeight - height) / 2, barX + dp(2), top + (bubbleHeight + height) / 2, shape);
                }
                line(canvas, message.first, left + bubbleWidth - dp(10) - measure(message.first, 11), top + dp(27), 11, secondary, over, false);
                break;
            case FILE:
                dot(canvas, x, top, "PDF");
                line(canvas, message.first, x + dp(44), top + dp(20), 12.5f, primary, over, false);
                line(canvas, message.second, x + dp(44), top + dp(35), 11, secondary, over, false);
                break;
            default:
                line(canvas, message.first, x, top + dp(18), 12.5f, primary, over, false);
                break;
        }
        return bottom;
    }

    private void dot(Canvas canvas, float left, float top, String label) {
        float centerX = left + dp(17);
        float centerY = top + dp(23);
        shape.setColor(accent);
        canvas.drawCircle(centerX, centerY, dp(17), shape);
        if (label == null) {
            shape.setColor(0xFFFFFFFF);
            path.reset();
            path.moveTo(centerX - dp(4), centerY - dp(6));
            path.lineTo(centerX + dp(7), centerY);
            path.lineTo(centerX - dp(4), centerY + dp(6));
            path.close();
            canvas.drawPath(path, shape);
        } else {
            text.setTextSize(dp(11));
            text.setFakeBoldText(true);
            text.setColor(0xFFFFFFFF);
            canvas.drawText(label, centerX - text.measureText(label) / 2, centerY + dp(4), text);
        }
    }

    private void drawPhoto(Canvas canvas, float left, float top, float right, float bottom) {
        rect.set(left, top, right, bottom);
        shape.setShader(new LinearGradient(left, top, left, bottom, 0xFF4AA8FF, 0xFFFFB48A, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, dp(16), dp(16), shape);
        shape.setShader(null);
        shape.setColor(0xFFFFF3B0);
        canvas.drawCircle(left + (right - left) * 0.72f, top + dp(28), dp(14), shape);
        shape.setColor(0xFF1F7A5C);
        path.reset();
        path.moveTo(left, bottom - dp(30));
        path.lineTo(left + dp(60), bottom - dp(46));
        path.lineTo(right, bottom - dp(22));
        path.lineTo(right, bottom - dp(16));
        path.quadTo(right, bottom, right - dp(16), bottom);
        path.lineTo(left + dp(16), bottom);
        path.quadTo(left, bottom, left, bottom - dp(16));
        path.close();
        canvas.drawPath(path, shape);
    }

    private float measure(String value, float size) {
        text.setTextSize(dp(size));
        text.setFakeBoldText(false);
        return text.measureText(value);
    }

    /** Draws text with the colour rule of real bubbles against {@code over}. */
    private void line(Canvas canvas, String value, float x, float baseline, float size, int color, int over, boolean bold) {
        text.setTextSize(dp(size));
        text.setFakeBoldText(bold);
        text.setColor(BubbleContrast.adjust(color, over, primary));
        canvas.drawText(value, x, baseline, text);
    }

    // ==================== wallpapers ====================

    /** Made in code, with fine detail so the blur shows. */
    private BitmapDrawable wallpaper(int kind, int width, int height) {
        if (wallpapers == null) wallpapers = new BitmapDrawable[2];
        BitmapDrawable drawable = wallpapers[kind];
        if (drawable != null && drawable.getBounds().width() == width && drawable.getBounds().height() == height) {
            return drawable;
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStrokeCap(Paint.Cap.ROUND);
        Random random = new Random(7);
        if (kind == BG_DARK) {
            canvas.drawColor(0xFF07070A);
            glow(canvas, paint, width * 0.8f, height * 0.35f, width * 0.65f);
            glow(canvas, paint, width * 0.14f, height * 0.85f, width * 0.45f);
            for (int index = 0; index < 90; index++) {
                float x = random.nextFloat() * width * 1.2f - width * 0.1f;
                float y = random.nextFloat() * height * 1.1f;
                float length = dp(20 + random.nextFloat() * 100);
                paint.setColor(index % 7 != 0 ? 0xFFDBE4FF : 0xFFFFB27A);
                paint.setAlpha(40 + random.nextInt(165));
                paint.setStrokeWidth(dp(0.5f + random.nextFloat() * 1.6f));
                canvas.drawLine(x, y, x + length, y - length * 0.55f, paint);
            }
        } else {
            canvas.drawColor(0xFF37C6F4);
            int[] colors = { 0xFFFFD23F, 0xFFFF4D8D, 0xFF7B2FF7, 0xFF12D18E, 0xFFFF7A1A, 0xFFFFFFFF };
            for (int index = 0; index < 80; index++) {
                float x = random.nextFloat() * width;
                float y = random.nextFloat() * height;
                paint.setColor(colors[index % colors.length]);
                if (index % 4 != 0) {
                    paint.setAlpha(217);
                    canvas.drawCircle(x, y, dp(6 + random.nextFloat() * 32), paint);
                } else {
                    paint.setStrokeWidth(dp(6));
                    canvas.drawLine(x, y, x + dp(60), y - dp(34), paint);
                }
            }
        }
        drawable = new BitmapDrawable(getResources(), bitmap);
        drawable.setBounds(0, 0, width, height);
        wallpapers[kind] = drawable;
        return drawable;
    }

    private static void glow(Canvas canvas, Paint paint, float x, float y, float radius) {
        paint.setShader(new RadialGradient(x, y, radius, new int[] { 0xFFFF5A1F, 0xBFB3121C, 0x00B3121C },
            new float[] { 0f, 0.4f, 1f }, Shader.TileMode.CLAMP));
        paint.setAlpha(255);
        canvas.drawCircle(x, y, radius, paint);
        paint.setShader(null);
    }
}
