package app.template.extension.zalo.schedule;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.net.Uri;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.chat.richtext.RichTextConfig;
import app.template.extension.zalo.chat.richtext.RichTextEditor;
import app.template.extension.zalo.chat.richtext.RichTextParser;
import app.template.extension.zalo.chat.richtext.RichTextSerializer;
import app.template.extension.zalo.chat.richtext.RichTextSpans;
import app.template.extension.zalo.chat.richtext.RichTextToolbar;
import app.template.extension.zalo.settings.DocumentPicker;
import app.template.extension.zalo.shared.ZaloEnv;
import app.template.extension.zalo.ui.ZaloUi;

/** The page to write a scheduled message, with formatting and files, or to change the text of one. */
final class ScheduleEditor {
    /** Zalo splits longer texts into several messages ({@code wln.d}); its fallback limit, in UTF-8 bytes. */
    private static final int DEFAULT_MAX_BYTES = 3000;

    /** Text and files of a page that was closed before scheduling, by chat; kept until Zalo's process ends. */
    private static final Map<String, Draft> DRAFTS = new HashMap<>();

    private static final class Draft {
        String text = "";
        String styles;
        final List<Uri> files = new ArrayList<>();
    }

    private final Activity activity;
    private final boolean dark;
    private final boolean vi;
    private final String account;
    private final String uid;
    /** The message whose text is edited, or null for a new one. */
    private final ScheduledMessage edited;
    private final Draft draft;
    private final Dialog page;
    private final EditText edit;
    private final LinearLayout files;
    private boolean done;

    static void create(Activity activity, String uid) {
        new ScheduleEditor(activity, uid, null);
    }

    static void edit(Activity activity, ScheduledMessage message) {
        new ScheduleEditor(activity, message.uid, message);
    }

    private ScheduleEditor(Activity activity, String uid, ScheduledMessage edited) {
        this.activity = activity;
        this.uid = uid;
        this.edited = edited;
        account = ZaloEnv.currentAccount(Patch.SCHEDULE_MESSAGES);
        dark = ZaloUi.isDarkMode(activity);
        vi = ScheduleMessages.vi(activity);
        if (edited == null) {
            Draft kept = DRAFTS.get(account + "/" + uid);
            draft = kept != null ? kept : new Draft();
        } else {
            draft = new Draft();
            draft.text = edited.text().text;
            draft.styles = edited.text().styles;
        }
        page = ZaloUi.page(activity, edited != null ? (vi ? "Sửa tin đã hẹn" : "Edit scheduled message")
            : vi ? "Hẹn giờ gửi" : "Schedule a message", dark);
        View list = page.findViewById(android.R.id.content).findViewWithTag("nezumi-list");
        View scroll = (View) list.getParent();
        LinearLayout screen = (LinearLayout) scroll.getParent();
        screen.removeView(scroll);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setBackgroundColor(ZaloUi.surface(activity, dark));
        edit = new EditText(activity);
        edit.setBackground(null);
        edit.setTextColor(ZaloUi.primaryText(activity, dark));
        edit.setHintTextColor(ZaloUi.secondaryText(dark));
        edit.setHint(vi ? "Nhập tin nhắn" : "Write a message");
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        edit.setGravity(Gravity.TOP | Gravity.START);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        int pad = ZaloUi.px(activity, 16);
        edit.setPadding(pad, pad, pad, pad);
        body.addView(edit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        // Text first, then the editor, then its styles, as in the note editor.
        edit.setText(draft.text);
        edit.setSelection(edit.getText().length());

        files = new LinearLayout(activity);
        files.setOrientation(LinearLayout.VERTICAL);
        ScrollView filesScroll = new ScrollView(activity) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                // About three files; more of them scroll and leave room for the text.
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(ZaloUi.px(activity, 150), MeasureSpec.AT_MOST));
            }
        };
        filesScroll.addView(files);
        body.addView(filesScroll, matchWrap());

        FrameLayout bar = new FrameLayout(activity);
        FrameLayout placeholder = new FrameLayout(activity);
        bar.addView(placeholder, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        body.addView(bar, matchWrap());
        RichTextEditor editor = RichTextToolbar.attach(bar, placeholder, edit);
        if (editor != null && draft.styles != null) editor.applyRuns(RichTextParser.parse(draft.styles, draft.text));

        LinearLayout actions = new LinearLayout(activity);
        actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        actions.setPadding(pad, ZaloUi.px(activity, 8), pad, ZaloUi.px(activity, 8));
        if (edited == null) {
            TextView attach = ZaloUi.button(activity, vi ? "Đính kèm tệp" : "Attach files", false, dark);
            attach.setOnClickListener(view -> DocumentPicker.openMany(activity, "*/*", uri -> {
                if (!draft.files.contains(uri)) draft.files.add(uri);
                showFiles();
            }));
            actions.addView(attach);
        }
        actions.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
        TextView confirm = ZaloUi.button(activity, edited != null ? (vi ? "Lưu" : "Save") : vi ? "Chọn giờ" : "Choose time", true, dark);
        confirm.setOnClickListener(view -> confirm());
        actions.addView(confirm);
        body.addView(actions, matchWrap());
        screen.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        // The keyboard and the navigation bar shrink the page from below.
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        showFiles();

        page.setOnDismissListener(dialog -> {
            if (done || edited != null) return;
            readText();
            if (draft.text.trim().isEmpty() && draft.files.isEmpty()) DRAFTS.remove(account + "/" + uid);
            else DRAFTS.put(account + "/" + uid, draft);
        });
        page.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        page.show();
        page.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        edit.requestFocus();
    }

    private void showFiles() {
        files.removeAllViews();
        for (Uri uri : draft.files) {
            String name = ScheduleFiles.name(activity, uri);
            View row = ZaloUi.row(activity, name, ZaloUi.icon(activity, "file", dark), false, dark, null, 48);
            ViewGroup content = (ViewGroup) ((ViewGroup) row).getChildAt(0);
            View remove = new View(activity);
            remove.setBackground(ZaloUi.icon(activity, "delete", dark));
            remove.setContentDescription((vi ? "Bỏ " : "Remove ") + name);
            FrameLayout target = new FrameLayout(activity);
            target.addView(remove, new FrameLayout.LayoutParams(ZaloUi.px(activity, 20), ZaloUi.px(activity, 20), Gravity.CENTER));
            target.setOnClickListener(view -> {
                draft.files.remove(uri);
                showFiles();
            });
            content.addView(target, new LinearLayout.LayoutParams(ZaloUi.px(activity, 48), ViewGroup.LayoutParams.MATCH_PARENT));
            files.addView(row);
        }
    }

    private void readText() {
        draft.text = edit.getText().toString();
        draft.styles = RichTextSerializer.serializeForSend(draft.text, RichTextSpans.collectRuns(edit.getText()),
            RichTextConfig.current());
    }

    private void confirm() {
        readText();
        boolean noText = draft.text.trim().isEmpty();
        if (noText && (edited != null || draft.files.isEmpty())) {
            ScheduleMessages.toast(activity, vi ? "Hãy nhập tin nhắn" : "Write a message first");
            return;
        }
        int limit = RichTextConfig.remoteInt("features@messages@max_byte", DEFAULT_MAX_BYTES);
        if (limit < 100) limit = DEFAULT_MAX_BYTES;
        if (draft.text.getBytes(StandardCharsets.UTF_8).length > limit) {
            ScheduleMessages.toast(activity, vi ? "Tin nhắn quá dài để hẹn giờ" : "The message is too long to schedule");
            return;
        }
        if (edited != null) {
            saveText();
            return;
        }
        ScheduleTimeDialog.show(activity, 0, 0, (at, days) -> {
            done = true;
            DRAFTS.remove(account + "/" + uid);
            page.dismiss();
            schedule(at, days, noText);
        });
    }

    private void saveText() {
        synchronized (ScheduleStore.class) {
            // It may have been sent while this page was open.
            if (ScheduleStore.get(activity, edited.id) != edited || edited.sending) {
                ScheduleMessages.toast(activity, vi ? "Tin này đã được gửi" : "This message was already sent");
            } else {
                edited.text().text = draft.text;
                edited.text().styles = draft.styles;
                ScheduleStore.save(activity, edited);
            }
        }
        page.dismiss();
    }

    private void schedule(long at, int days, boolean noText) {
        ScheduledMessage message = new ScheduledMessage(UUID.randomUUID().toString(), account, uid);
        message.setTime(at, days);
        if (!noText) {
            ScheduledMessage.Part text = new ScheduledMessage.Part(ScheduledMessage.TEXT);
            text.text = draft.text;
            text.styles = draft.styles;
            message.parts.add(text);
        }
        Context context = activity.getApplicationContext();
        List<Uri> chosen = new ArrayList<>(draft.files);
        finish(activity, message, () -> {
            for (Uri uri : chosen) {
                ScheduledMessage.Part file = new ScheduledMessage.Part(ScheduledMessage.FILE);
                file.name = ScheduleFiles.name(context, uri);
                // A folder each: two files may have the same name.
                File dir = new File(ScheduleStore.dir(context, message.id), String.valueOf(message.parts.size()));
                file.path = ScheduleFiles.copy(context, uri.toString(), dir, file.name, "bin").getPath();
                message.parts.add(file);
            }
        });
    }

    interface Copies {
        void run() throws IOException, ReflectiveOperationException;
    }

    /** Makes the private copies off the main thread, then stores the message and tells the user. */
    static void finish(Activity activity, ScheduledMessage message, Copies copies) {
        Context context = activity.getApplicationContext();
        boolean vi = ScheduleMessages.vi(context);
        new Thread(() -> {
            try {
                copies.run();
                ScheduleMessages.commit(context, message);
                ScheduleMessages.toast(context, (vi ? "Đã hẹn gửi lúc " : "Scheduled for ")
                    + ScheduleLabels.time(context, message.at, vi));
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing()) SchedulePermissions.askOnce(activity);
                });
            } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError failure) {
                NezumiLog.e(Patch.SCHEDULE_MESSAGES, "ScheduleEditor", "not scheduled", failure);
                ScheduleStore.delete(ScheduleStore.dir(context, message.id));
                String why = !(failure instanceof ScheduleFiles.Refused) ? (vi ? "không đọc được tệp" : "a file cannot be read")
                    : vi ? ((ScheduleFiles.Refused) failure).vi : ((ScheduleFiles.Refused) failure).en;
                ScheduleMessages.toast(context, (vi ? "Chưa hẹn giờ và chưa gửi: " : "Not scheduled and not sent: ") + why);
            }
        }, "nezumi-schedule-copy").start();
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
