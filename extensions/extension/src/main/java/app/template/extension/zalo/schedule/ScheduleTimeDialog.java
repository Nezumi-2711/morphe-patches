package app.template.extension.zalo.schedule;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;
import java.util.TimeZone;

import app.template.extension.zalo.ui.ZaloForm;
import app.template.extension.zalo.ui.ZaloUi;

/** Asks when to send: a date, a time, and once, every day or on chosen weekdays. */
final class ScheduleTimeDialog {
    interface OnChosen {
        void chosen(long at, int days);
    }

    private enum Repeat { ONCE, DAILY, WEEKLY }

    private final Context context;
    private final boolean dark;
    private final boolean vi;
    private final Runnable close;
    private final OnChosen onChosen;
    /** The dialog's content. */
    final LinearLayout box;
    private final Calendar time = Calendar.getInstance();
    private Repeat repeat;
    private int weekdays;

    /** {@code at} 0: an hour from now. Backing out calls nothing. */
    static void show(Context context, long at, int days, OnChosen onChosen) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ZaloForm.showDialog(dialog, new ScheduleTimeDialog(context, ZaloUi.isDarkMode(context), ScheduleMessages.vi(context),
            at, days, dialog::dismiss, onChosen).box, context);
    }

    /** Only the content, for What's new. */
    ScheduleTimeDialog(Context context, boolean dark, boolean vi, long at, int days, Runnable close, OnChosen onChosen) {
        this.context = context;
        this.dark = dark;
        this.vi = vi;
        this.close = close;
        this.onChosen = onChosen;
        if (at != 0) time.setTimeInMillis(at);
        else time.add(Calendar.HOUR_OF_DAY, 1);
        time.set(Calendar.SECOND, 0);
        time.set(Calendar.MILLISECOND, 0);
        repeat = days == 0 ? Repeat.ONCE : days == ScheduleRules.EVERY_DAY ? Repeat.DAILY : Repeat.WEEKLY;
        weekdays = repeat == Repeat.WEEKLY ? days : 0;
        box = ZaloForm.box(context, dark);
        render();
    }

    private int days() {
        return repeat == Repeat.ONCE ? 0 : repeat == Repeat.DAILY ? ScheduleRules.EVERY_DAY : weekdays;
    }

    /** The first send, or 0 when the choice is not valid. */
    private long first() {
        long chosen = time.getTimeInMillis();
        long now = System.currentTimeMillis();
        if (repeat == Repeat.ONCE) return chosen > now ? chosen : 0;
        if (days() == 0) return 0;
        return ScheduleRules.next(Math.max(chosen - 1, now), time.get(Calendar.HOUR_OF_DAY), time.get(Calendar.MINUTE), days(),
            TimeZone.getDefault());
    }

    private void render() {
        box.removeAllViews();
        box.addView(ZaloForm.heading(context, dark, vi ? "Hẹn giờ gửi" : "Schedule"));

        LinearLayout when = line(12);
        TextView date = choice(ScheduleLabels.date(time.getTimeInMillis(), vi), false);
        date.setContentDescription((vi ? "Ngày: " : "Date: ") + date.getText());
        date.setOnClickListener(view -> pickDate());
        TextView clock = choice(ScheduleLabels.clock(context, time.getTimeInMillis()), false);
        clock.setContentDescription((vi ? "Giờ: " : "Time: ") + clock.getText());
        clock.setOnClickListener(view -> pickTime());
        addShared(when, date);
        addShared(when, clock);

        LinearLayout repeats = line(8);
        String[] names = vi ? new String[] { "Một lần", "Hằng ngày", "Hằng tuần" } : new String[] { "Once", "Daily", "Weekly" };
        for (Repeat option : Repeat.values()) {
            TextView button = choice(names[option.ordinal()], repeat == option);
            button.setSelected(repeat == option);
            button.setTag(option.name());
            button.setOnClickListener(view -> {
                repeat = option;
                if (weekdays == 0) weekdays = ScheduleRules.dayBit(time.get(Calendar.DAY_OF_WEEK));
                render();
            });
            addShared(repeats, button);
        }

        if (repeat == Repeat.WEEKLY) {
            LinearLayout week = line(8);
            for (int day : ScheduleLabels.WEEK) {
                int bit = ScheduleRules.dayBit(day);
                TextView button = choice(ScheduleLabels.day(day, vi), (weekdays & bit) != 0);
                button.setPadding(0, button.getPaddingTop(), 0, button.getPaddingBottom());
                button.setSelected((weekdays & bit) != 0);
                button.setTag(day);
                button.setOnClickListener(view -> {
                    weekdays ^= bit;
                    render();
                });
                addShared(week, button);
            }
        }

        long first = first();
        TextView summary = ZaloUi.text(context, summary(first), dark);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        summary.setTextColor(first == 0 ? 0xFFDB342E : ZaloUi.secondaryText(dark));
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = ZaloUi.px(context, 14);
        box.addView(summary, summaryParams);

        LinearLayout actions = line(16);
        actions.setGravity(Gravity.END);
        TextView cancel = ZaloUi.button(context, vi ? "Hủy" : "Cancel", false, dark);
        cancel.setOnClickListener(view -> close.run());
        actions.addView(cancel);
        TextView ok = ZaloUi.button(context, vi ? "Hẹn giờ" : "Schedule", true, dark);
        ok.setTag("ok");
        ok.setOnClickListener(view -> {
            // Checked again: the dialog may have been open past the chosen time.
            long at = first();
            if (at == 0) {
                render();
                return;
            }
            close.run();
            onChosen.chosen(at, days());
        });
        LinearLayout.LayoutParams okParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        okParams.leftMargin = ZaloUi.px(context, 8);
        actions.addView(ok, okParams);
    }

    private String summary(long first) {
        if (first == 0) {
            return repeat == Repeat.ONCE ? (vi ? "Thời gian này đã qua" : "This time has passed")
                : vi ? "Chọn ít nhất một ngày" : "Choose at least one day";
        }
        String time = ScheduleLabels.time(context, first, vi);
        String repeated = ScheduleLabels.repeat(days(), vi);
        return repeated == null ? (vi ? "Gửi lúc " : "Sent at ") + time
            : repeated + (vi ? ", lần đầu lúc " : ", first at ") + time;
    }

    private void pickDate() {
        DatePickerDialog picker = new DatePickerDialog(context, theme(), (view, year, month, day) -> {
            time.set(year, month, day);
            render();
        }, time.get(Calendar.YEAR), time.get(Calendar.MONTH), time.get(Calendar.DAY_OF_MONTH));
        picker.getDatePicker().setMinDate(System.currentTimeMillis() - 1000);
        picker.show();
    }

    private void pickTime() {
        new TimePickerDialog(context, theme(), (view, hour, minute) -> {
            time.set(Calendar.HOUR_OF_DAY, hour);
            time.set(Calendar.MINUTE, minute);
            render();
        }, time.get(Calendar.HOUR_OF_DAY), time.get(Calendar.MINUTE), DateFormat.is24HourFormat(context)).show();
    }

    private int theme() {
        return dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    private LinearLayout line(int topDp) {
        LinearLayout line = new LinearLayout(context);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = ZaloUi.px(context, topDp);
        box.addView(line, params);
        return line;
    }

    private TextView choice(String label, boolean selected) {
        TextView button = ZaloUi.button(context, label, selected, dark);
        button.setPadding(ZaloUi.px(context, 4), ZaloUi.px(context, 11), ZaloUi.px(context, 4), ZaloUi.px(context, 11));
        return button;
    }

    private void addShared(LinearLayout line, TextView button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (line.getChildCount() > 0) params.leftMargin = ZaloUi.px(context, 6);
        line.addView(button, params);
    }
}
