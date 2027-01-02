package app.template.extension.zalo.glassbubbles;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * The one routine that draws a pane of glass, for real bubbles and the dialog preview: blurred
 * wallpaper, tint, pressed wash, top highlight, rim and highlight stroke. Reuses its objects; main
 * thread only.
 */
final class GlassPainter {
    private GlassPainter() { }

    private static final int PRESSED_WHITE = 0x1AFFFFFF;
    private static final float RIM_DP = 1f;
    private static final float HIGHLIGHT_DP = 2f;
    /** Opacity of the top highlight at a rim of 100 %. */
    private static final float TOP_HIGHLIGHT = 0.22f;

    private static final Path PATH = new Path();
    private static final RectF RECT = new RectF();
    private static final Matrix MATRIX = new Matrix();
    private static final Paint BACKDROP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint STROKE = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        STROKE.setStyle(Paint.Style.STROKE);
    }

    private static final float[] RIM_STOPS = { 0f, 0.35f, 0.65f, 1f };
    private static LinearGradient rimLight;
    private static LinearGradient rimDark;

    /** {@code color} at {@code percent} opacity. */
    static int tint(int color, int percent) {
        return (Math.round(percent * 2.55f) << 24) | (color & 0x00FFFFFF);
    }

    /**
     * @param radii corner radii in {@link Path#addRoundRect} order
     * @param backdrop blurred wallpaper, or null for tint and rim only
     * @param originX where the wallpaper's left edge is, in the canvas's coordinates
     * @param rim rim strength in percent, 0 for none
     * @param highlight colour of the stroke that marks a highlighted bubble, or 0
     */
    static void draw(Canvas canvas, float left, float top, float right, float bottom, float[] radii,
            WallpaperBlur.Backdrop backdrop, float originX, float originY, int tint, int rim, boolean dark,
            float density, boolean pressed, int highlight) {
        path(left, top, right, bottom, radii, 0f);
        if (backdrop != null) {
            MATRIX.setScale(backdrop.scaleX, backdrop.scaleY);
            MATRIX.postTranslate(originX, originY);
            backdrop.shader.setLocalMatrix(MATRIX);
            BACKDROP.setShader(backdrop.shader);
            canvas.drawPath(PATH, BACKDROP);
        }
        FILL.setColor(tint);
        canvas.drawPath(PATH, FILL);
        if (pressed) {
            FILL.setColor(PRESSED_WHITE);
            canvas.drawPath(PATH, FILL);
        }
        if (rim > 0) {
            float width = RIM_DP * density;
            // A faint line under the top edge, between the top corners.
            STROKE.setShader(null);
            STROKE.setStrokeWidth(width);
            STROKE.setColor(Math.round(TOP_HIGHLIGHT * rim * 2.55f) << 24 | 0x00FFFFFF);
            float y = top + width * 1.5f;
            canvas.drawLine(left + radii[0], y, right - radii[2], y, STROKE);

            path(left, top, right, bottom, radii, width / 2f);
            LinearGradient gradient = rimGradient(dark);
            MATRIX.setScale(Math.max(1f, right - left), Math.max(1f, bottom - top));
            MATRIX.postTranslate(left, top);
            gradient.setLocalMatrix(MATRIX);
            STROKE.setColor(0xFF000000);
            STROKE.setAlpha(Math.round(rim * 2.55f));
            STROKE.setShader(gradient);
            canvas.drawPath(PATH, STROKE);
            STROKE.setShader(null);
        }
        if (highlight != 0) {
            float width = HIGHLIGHT_DP * density;
            path(left, top, right, bottom, radii, width / 2f);
            STROKE.setStrokeWidth(width);
            STROKE.setColor(highlight);
            canvas.drawPath(PATH, STROKE);
        }
    }

    private static void path(float left, float top, float right, float bottom, float[] radii, float inset) {
        RECT.set(left + inset, top + inset, right - inset, bottom - inset);
        PATH.reset();
        PATH.addRoundRect(RECT, radii, Path.Direction.CW);
    }

    /** Brighter towards the top left. Built on the unit square and stretched over each bubble. */
    private static LinearGradient rimGradient(boolean dark) {
        if (dark) {
            if (rimDark == null) {
                rimDark = new LinearGradient(0, 0, 1, 1,
                    new int[] { 0xF2DEE9FA, 0x66B0C0DA, 0x47A0B2CD, 0x99C4D2EA }, RIM_STOPS, Shader.TileMode.CLAMP);
            }
            return rimDark;
        }
        if (rimLight == null) {
            rimLight = new LinearGradient(0, 0, 1, 1,
                new int[] { 0xFFFFFFFF, 0x73788CAA, 0x59788CAA, 0xD9FFFFFF }, RIM_STOPS, Shader.TileMode.CLAMP);
        }
        return rimLight;
    }
}
