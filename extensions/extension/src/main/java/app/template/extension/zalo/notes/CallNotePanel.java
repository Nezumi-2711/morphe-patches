package app.template.extension.zalo.notes;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.chat.richtext.RichTextEditor;
import app.template.extension.zalo.chat.richtext.RichTextParser;
import app.template.extension.zalo.chat.richtext.RichTextRun;
import app.template.extension.zalo.ui.ZaloUi;

/**
 * The floating read-only view of a note over the call screen. It is not modal: a tap outside closes it and
 * still reaches Zalo's buttons; Back closes it too.
 */
final class CallNotePanel {
    private static final String TAG = "CallNotePanel";
    /** The panel ends above this share of the screen height, where Zalo's call buttons are. */
    private static final float BOTTOM_LIMIT = 0.55f;

    private final Dialog dialog;
    private final TextView edit;

    /** Shows {@code note} under {@code anchor}. */
    CallNotePanel(Activity activity, View anchor, Note note, boolean vi, Runnable onEdit, Runnable onOutside,
            Runnable onDismiss) {
        boolean dark = ZaloUi.isDarkMode(activity);
        dialog = new Dialog(activity) {
            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) onOutside.run();
                return super.onTouchEvent(event);
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(ZaloUi.surface(activity, dark));
        background.setCornerRadius(ZaloUi.px(activity, 12));
        box.setBackground(background);
        int pad = ZaloUi.px(activity, 16);

        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int top = location[1] + anchor.getHeight() + ZaloUi.px(activity, 8);
        int screen = activity.getWindow().getDecorView().getHeight();
        int footer = ZaloUi.px(activity, 48);
        int max = Math.max(ZaloUi.px(activity, 96), Math.round(screen * BOTTOM_LIMIT) - top - footer);

        ScrollView scroll = new ScrollView(activity) {
            @Override
            protected void onMeasure(int width, int height) {
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(text(activity, note, dark, pad), new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));

        edit = ZaloUi.text(activity, vi ? "Sửa" : "Edit", dark);
        edit.setTextColor(ZaloUi.accentColor(dark));
        edit.setTypeface(edit.getTypeface(), Typeface.BOLD);
        edit.setGravity(Gravity.CENTER);
        edit.setPadding(pad, 0, pad, 0);
        edit.setOnClickListener(view -> onEdit.run());
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, footer);
        editParams.gravity = Gravity.END;
        box.addView(edit, editParams);

        dialog.setContentView(box);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d -> onDismiss.run());
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        WindowManager.LayoutParams params = window.getAttributes();
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = top;
        window.setAttributes(params);
        dialog.show();
        window.setLayout(activity.getWindow().getDecorView().getWidth() - ZaloUi.px(activity, 24),
            ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** The stored text with its styles, drawn by the note editor's renderer but not editable. */
    private static EditText text(Activity activity, Note note, boolean dark, int pad) {
        EditText view = new EditText(activity);
        view.setBackground(null);
        view.setTextColor(ZaloUi.primaryText(activity, dark));
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        view.setPadding(pad, pad, pad, 0);
        view.setText(note.text);
        view.setKeyListener(null);
        view.setFocusable(false);
        view.setCursorVisible(false);
        view.setLongClickable(false);
        if (note.styles != null) {
            try {
                List<RichTextRun> runs = RichTextParser.parse(note.styles, note.text);
                if (!runs.isEmpty()) new RichTextEditor(view, () -> { }).applyRuns(runs);
            } catch (RuntimeException | LinkageError failure) {
                NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "note styles not shown", failure);
            }
        }
        return view;
    }

    void setEditable(boolean editable) {
        edit.setVisibility(editable ? View.VISIBLE : View.GONE);
    }

    void dismiss() {
        try {
            dialog.dismiss();
        } catch (RuntimeException failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "panel not dismissed", failure);
        }
    }
}
