package app.template.extension.zalo.glassbubbles;

import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.view.View;

import java.lang.ref.WeakReference;

/**
 * A text colour looked up on every draw: the stock one, or a more readable one while the row's bubble
 * is glass and the stock one is too faint on it.
 */
public final class GlassColorSpan extends ForegroundColorSpan {
    private final WeakReference<View> row;

    public GlassColorSpan(View row, int color) {
        super(color);
        this.row = new WeakReference<>(row);
    }

    @Override
    public void updateDrawState(TextPaint paint) {
        paint.setColor(GlassBubbles.textColor(row.get(), getForegroundColor()));
    }
}
