package app.template.extension.zalo.call;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;

/** Lets the name on Zalo's call screens wrap instead of scrolling or being cut to one line. */
public final class CallNames {
    private static final String TAG = "CallNames";
    private static final int MAX_LINES = 3;
    private static final int SIDE_PADDING_DP = 16;

    private CallNames() { }

    /** Called right after Zalo has configured the name view and added it to its parent. */
    public static void wrap(TextView name) {
        try {
            // Also turns off horizontal scrolling, which MarqueeTextView's single line had turned on.
            name.setSingleLine(false);
            name.setMaxLines(MAX_LINES);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity((name.getGravity() & Gravity.VERTICAL_GRAVITY_MASK) | Gravity.CENTER_HORIZONTAL);
            padWrappingRow((ViewGroup) name.getParent());
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.SHOW_FULL_NAMES_ON_CALL_SCREEN, TAG, "Could not wrap the call name", failure);
        }
    }

    /**
     * The incoming video screen's name row is as wide as its content, so a long name would touch the
     * screen edges. The other rows already have margins. Equal padding on a centred row moves nothing,
     * and unlike a margin on the name it keeps the gap to the "stranger" badge.
     */
    private static void padWrappingRow(ViewGroup row) {
        if (row == null || row.getLayoutParams() == null
                || row.getLayoutParams().width != ViewGroup.LayoutParams.WRAP_CONTENT) {
            return;
        }
        int side = Math.round(SIDE_PADDING_DP * row.getResources().getDisplayMetrics().density);
        row.setPadding(side, row.getPaddingTop(), side, row.getPaddingBottom());
    }
}
