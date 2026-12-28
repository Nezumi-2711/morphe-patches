package app.template.extension.zalo.schedule;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.lock.ChatLock;
import app.template.extension.zalo.shared.ZaloEnv;
import app.template.extension.zalo.ui.ZaloForm;
import app.template.extension.zalo.ui.ZaloUi;

/** The list of scheduled messages, of one chat or of all, with what can be done to each. */
public final class SchedulePage {
    private final Activity activity;
    private final String uid;
    private final boolean dark;
    private final boolean vi;
    private final LinearLayout list;

    /** {@code uid} null: every chat. {@code onClosed} runs on the main thread. */
    public static void show(Activity activity, String uid, Runnable onClosed) {
        new SchedulePage(activity, uid, onClosed);
    }

    private SchedulePage(Activity activity, String uid, Runnable onClosed) {
        this.activity = activity;
        this.uid = uid;
        dark = ZaloUi.isDarkMode(activity);
        vi = ScheduleMessages.vi(activity);
        Dialog page = ZaloUi.page(activity, vi ? "Tin đã hẹn" : "Scheduled messages", dark);
        list = page.findViewById(android.R.id.content).findViewWithTag("nezumi-list");
        Runnable refresh = this::render;
        ScheduleStore.listener = refresh;
        page.setOnDismissListener(dialog -> {
            if (ScheduleStore.listener == refresh) ScheduleStore.listener = null;
            if (onClosed != null) onClosed.run();
        });
        render();
        // Back from Android's permission screen.
        list.getViewTreeObserver().addOnWindowFocusChangeListener(focused -> {
            if (focused) render();
        });
        page.show();
        page.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private void render() {
        list.removeAllViews();
        if (!ScheduleMessages.isEnabled(activity)) {
            list.addView(ZaloUi.banner(activity, vi ? "Hẹn giờ gửi đang tắt, tin sẽ không tự gửi." : "Scheduling is off, nothing is sent by itself.",
                vi ? "Bật" : "Turn on", dark, () -> {
                    ScheduleMessages.setEnabled(activity, true);
                    render();
                }));
        } else if (!SchedulePermissions.complete(activity)) {
            list.addView(ZaloUi.banner(activity, vi ? "Zalo bị giới hạn pin, tin có thể gửi trễ hoặc không gửi được."
                : "Zalo is battery restricted, messages may be late or not sent.", vi ? "Cho phép" : "Allow", dark,
                () -> SchedulePermissions.request(activity)));
        }
        boolean empty = true;
        for (ScheduledMessage message : ScheduleStore.of(activity, ZaloEnv.currentAccount(Patch.SCHEDULE_MESSAGES))) {
            if (uid != null && !uid.equals(message.uid)) continue;
            list.addView(row(message));
            empty = false;
        }
        if (empty) {
            list.addView(ZaloUi.row(activity, vi ? "Chưa có tin nào được hẹn" : "No scheduled messages",
                ZaloUi.icon(activity, "clock", dark), false, dark, null));
        }
        ZaloUi.trimGroupDividers(list);
    }

    private View row(ScheduledMessage message) {
        boolean hidden = !ChatLock.isUnlocked(message.uid);
        String title = ScheduleLabels.chat(message, vi);
        View row = ZaloUi.row(activity, title, ZaloUi.icon(activity, message.repeats() ? "retry" : "clock", dark), true, dark, null);
        String repeat = ScheduleLabels.repeat(message.days, vi);
        String note = (hidden ? "" : ScheduleLabels.content(message, vi) + "\n") + ScheduleLabels.time(activity, message.at, vi)
            + (repeat == null ? "" : " · " + repeat);
        String problem = message.sending ? (vi ? "Đang gửi" : "Sending") : message.failed ? (vi ? "Chưa gửi được" : "Not sent")
            : message.late ? (vi ? "Đã trễ, chờ bạn quyết định" : "Late, waiting for you") : null;
        ZaloUi.setRowNote(ZaloUi.rowTitle(row), title, problem == null ? note : note + "\n" + problem, dark);
        row.setOnClickListener(view -> ChatLock.requireAuth(activity, message.uid, () -> actions(message), null));
        return row;
    }

    private void actions(ScheduledMessage message) {
        if (message.sending) return;
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = ZaloForm.box(activity, dark);
        String content = ScheduleLabels.content(message, vi);
        box.addView(ZaloForm.heading(activity, dark, content.length() > 60 ? content.substring(0, 60) + "…" : content));
        action(dialog, box, message, message.failed ? (vi ? "Thử lại" : "Retry") : vi ? "Gửi ngay" : "Send now", () -> {
            activity.startForegroundService(ScheduleService.sendNow(activity, message.id));
        });
        action(dialog, box, message, vi ? "Đổi giờ" : "Change time", () -> {
            boolean past = message.at <= System.currentTimeMillis();
            ScheduleTimeDialog.show(activity, past ? 0 : message.at, message.days, (at, days) -> {
                synchronized (ScheduleStore.class) {
                    if (gone(message)) return;
                    message.setTime(at, days);
                    // A new time is a new send of the whole message.
                    message.failed = false;
                    ScheduleMessages.commit(activity, message);
                }
            });
        });
        if (message.text() != null) {
            action(dialog, box, message, vi ? "Sửa nội dung" : "Edit text", () -> ScheduleEditor.edit(activity, message));
        }
        action(dialog, box, message, vi ? "Hủy hẹn" : "Cancel message", () -> ZaloUi.confirm(activity, dark,
            vi ? "Hủy tin đã hẹn?" : "Cancel this message?",
            vi ? "Tin sẽ không được gửi và không khôi phục được." : "It will not be sent and cannot be restored.",
            vi ? "Giữ lại" : "Keep", vi ? "Hủy hẹn" : "Cancel it", null, () -> {
                if (!gone(message)) ScheduleMessages.cancel(activity, message);
            }));
        ZaloForm.showDialog(dialog, box, activity);
    }

    private void action(Dialog dialog, LinearLayout box, ScheduledMessage message, String label, Runnable run) {
        android.widget.TextView button = ZaloUi.button(activity, label, box.getChildCount() == 1, dark);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = ZaloUi.px(activity, 10);
        box.addView(button, params);
        button.setOnClickListener(view -> {
            dialog.dismiss();
            if (gone(message)) return;
            try {
                run.run();
            } catch (RuntimeException failure) {
                NezumiLog.e(Patch.SCHEDULE_MESSAGES, "SchedulePage", label + " failed", failure);
            }
        });
    }

    /** The message was sent, or is being sent, since it was drawn. */
    private boolean gone(ScheduledMessage message) {
        Context context = activity;
        if (ScheduleStore.get(context, message.id) == message && !message.sending) return false;
        ScheduleMessages.toast(context, vi ? "Tin này đã được gửi" : "This message was already sent");
        return true;
    }
}
