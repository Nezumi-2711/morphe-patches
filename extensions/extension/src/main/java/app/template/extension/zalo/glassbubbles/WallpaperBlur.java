package app.template.extension.zalo.glassbubbles;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;

import java.util.WeakHashMap;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;

/**
 * The wallpaper does not move, so it is blurred once into a small bitmap that every bubble samples.
 * Cached per drawable, size and blur; the drawable's position is read when drawing. A drawable that is
 * not a bitmap (it may be animating) is rendered again while it is new. Main thread only.
 */
final class WallpaperBlur {
    private WallpaperBlur() { }

    private static final String TAG = "WallpaperBlur";
    private static final float SATURATION = 1.3f;
    private static final long SETTLE_MS = 2000;
    static final long REFRESH_MS = 400;

    /** The blurred wallpaper. Holds no reference to the drawable it came from. */
    static final class Backdrop {
        final BitmapShader shader;
        /** Wallpaper pixels per bitmap pixel. */
        final float scaleX;
        final float scaleY;
        /** Mean colour, the base of the text contrast rule. */
        final int average;
        /** Differs from every other backdrop, so a row can tell that it was drawn with an older one. */
        final int id;

        Backdrop(Bitmap bitmap, float scaleX, float scaleY, int average, int id) {
            this.shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            this.scaleX = scaleX;
            this.scaleY = scaleY;
            this.average = average;
            this.id = id;
        }
    }

    private static final class Entry {
        int width;
        int height;
        int blurDp;
        long first;
        long built;
        Backdrop backdrop;
    }

    private static final WeakHashMap<Drawable, Entry> CACHE = new WeakHashMap<>();
    private static int nextId = 1;

    /** The backdrop of {@code drawable} at its current bounds, or null when it cannot be drawn. */
    static Backdrop get(Drawable drawable, int blurDp, float density) {
        Rect bounds = drawable.getBounds();
        int width = bounds.width();
        int height = bounds.height();
        if (width <= 0 || height <= 0 || recycled(drawable)) return null;
        long now = SystemClock.uptimeMillis();
        Entry entry = CACHE.get(drawable);
        boolean same = entry != null && entry.width == width && entry.height == height && entry.blurDp == blurDp;
        if (same && !(settling(drawable, entry) && now - entry.built >= REFRESH_MS)) return entry.backdrop;
        if (!same) {
            entry = new Entry();
            entry.width = width;
            entry.height = height;
            entry.blurDp = blurDp;
            entry.first = now;
            CACHE.put(drawable, entry);
        }
        entry.built = now;
        entry.backdrop = render(drawable, blurDp, density);
        return entry.backdrop;
    }

    /** Whether a later draw may find a different picture, so the row should draw again. */
    static boolean settling(Drawable drawable) {
        Entry entry = CACHE.get(drawable);
        return entry != null && settling(drawable, entry);
    }

    private static boolean settling(Drawable drawable, Entry entry) {
        return !(drawable instanceof BitmapDrawable) && entry.built - entry.first < SETTLE_MS;
    }

    private static boolean recycled(Drawable drawable) {
        if (!(drawable instanceof BitmapDrawable)) return false;
        Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
        return bitmap == null || bitmap.isRecycled();
    }

    private static Backdrop render(Drawable drawable, int blurDp, float density) {
        try {
            Rect bounds = drawable.getBounds();
            int sample = blurDp < 6 ? 2 : 4;
            int width = Math.max(1, bounds.width() / sample);
            int height = Math.max(1, bounds.height() / sample);
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(width / (float) bounds.width(), height / (float) bounds.height());
            canvas.translate(-bounds.left, -bounds.top);
            Bitmap source = drawable instanceof BitmapDrawable ? ((BitmapDrawable) drawable).getBitmap() : null;
            if (source != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.getConfig() == Bitmap.Config.HARDWARE) {
                // A software canvas cannot draw a hardware bitmap.
                Bitmap copy = source.copy(Bitmap.Config.ARGB_8888, false);
                Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
                paint.setColorFilter(drawable.getColorFilter());
                canvas.drawBitmap(copy, null, bounds, paint);
                copy.recycle();
            } else {
                drawable.draw(canvas);
            }
            int[] pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            BlurMath.blur(pixels, width, height, Math.round(blurDp * density * width / bounds.width()));
            BlurMath.saturate(pixels, SATURATION);
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
            return new Backdrop(bitmap, bounds.width() / (float) width, bounds.height() / (float) height,
                BlurMath.average(pixels), nextId++);
        } catch (RuntimeException | OutOfMemoryError failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "wallpaper blur failed", failure);
            return null;
        }
    }
}
