package app.template.extension.zalo.call;

import android.app.Activity;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Look and placement of the round buttons added next to Zalo's top call controls (record, note). */
public final class CallButtons {
    private CallButtons() { }

    /** Tag of the record button, so other call buttons can leave its place free. */
    public static final String RECORD_TAG = "nezumi-rec-button";
    private static final String GROUP_CALL_ACTIVITY = CallScreen.GROUP_CALL_ACTIVITY;

    public static boolean isGroupCallScreen(Activity activity) {
        return activity != null && GROUP_CALL_ACTIVITY.equals(activity.getClass().getName());
    }

    /** A translucent round button like Zalo's call controls; the caller sets the drawable. */
    public static ImageView round(Activity activity, String tag) {
        ImageView button = new ImageView(activity);
        button.setTag(tag);
        int pad = dp(activity, 7);
        button.setPadding(pad, pad, pad, pad);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x33000000);
        button.setBackground(circle);
        return button;
    }

    /** Floating fallback: {@code size} square at the top right, level with the minimise button. */
    public static FrameLayout.LayoutParams topRight(Activity activity, FrameLayout.LayoutParams minimize, int size) {
        int edge = Math.max(minimize.leftMargin, dp(activity, 8));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        params.topMargin = minimize.topMargin;
        params.rightMargin = edge;
        params.setMarginEnd(edge);
        return params;
    }

    public static View byName(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    public static boolean isUnder(View view, View root) {
        for (ViewParent p = view.getParent(); p instanceof View; p = p.getParent()) {
            if (p == root) return true;
        }
        return false;
    }

    /** The view's laid-out bounds in root coordinates, ignoring running translations. */
    public static boolean layoutRect(ViewGroup root, View view, Rect out) {
        if (!isUnder(view, root)) return false;
        out.set(0, 0, view.getWidth(), view.getHeight());
        root.offsetDescendantRectToMyCoords(view, out);
        return true;
    }

    /** Copies the translation and alpha that the anchor and its parents (below root) currently have. */
    public static void mirror(View target, View anchor, View root) {
        float tx = 0, ty = 0, alpha = 1f;
        for (View v = anchor; v != null && v != root; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            tx += v.getTranslationX();
            ty += v.getTranslationY();
            alpha *= v.getAlpha();
        }
        if (target.getTranslationX() != tx) target.setTranslationX(tx);
        if (target.getTranslationY() != ty) target.setTranslationY(ty);
        if (target.getAlpha() != alpha) target.setAlpha(alpha);
    }

    /** Sets top/left margins of a TOP|START child, only when they changed (avoids a layout loop). */
    public static boolean move(View view, int top, int left) {
        if (!(view.getLayoutParams() instanceof FrameLayout.LayoutParams)) return false;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (params.topMargin == top && params.leftMargin == left) return false;
        params.gravity = Gravity.TOP | Gravity.START;
        params.topMargin = top;
        params.leftMargin = left;
        params.setMarginStart(left);
        view.setLayoutParams(params);
        return true;
    }

    public static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
