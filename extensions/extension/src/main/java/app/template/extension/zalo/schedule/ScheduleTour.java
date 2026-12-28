package app.template.extension.zalo.schedule;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.Calendar;

import app.template.extension.zalo.ui.TourScreen;
import app.template.extension.zalo.ui.ZaloUi;

/** Scheduling a message playing by itself, for What's new: the real time dialog, then the row of the list page. */
public final class ScheduleTour extends TourScreen {
    private ScheduleTimeDialog dialog;
    private LinearLayout list;

    public ScheduleTour(Context context, boolean dark, boolean vi) {
        super(context, dark, vi, 440);
        build();
    }

    @Override
    protected void build() {
        screen.removeAllViews();
        screen.setBackgroundColor(ZaloUi.section(context, dark));
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        screen.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Calendar tomorrow = Calendar.getInstance();
        tomorrow.add(Calendar.DATE, 1);
        tomorrow.set(Calendar.HOUR_OF_DAY, 8);
        tomorrow.set(Calendar.MINUTE, 0);
        dialog = new ScheduleTimeDialog(context, dark, vi, tomorrow.getTimeInMillis(), 0, () -> { }, this::scheduled);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        params.setMargins(px(12), px(12), px(12), 0);
        screen.addView(dialog.box, params);
        addFinger();
    }

    @Override
    protected void play() {
        then(1300, () -> { });
        press("WEEKLY");
        then(700, () -> { });
        // Two days further than tomorrow, whatever day it is today.
        Calendar day = Calendar.getInstance();
        day.add(Calendar.DATE, 3);
        press(day.get(Calendar.DAY_OF_WEEK));
        then(1300, () -> { });
        press("ok");
        repeat(2800);
    }

    /** The finger, then the button's own action. */
    private void press(Object tag) {
        tap(() -> dialog.box.findViewWithTag(tag));
        then(0, () -> {
            View button = dialog.box.findViewWithTag(tag);
            if (button != null) button.performClick();
        });
    }

    private void scheduled(long at, int days) {
        dialog.box.animate().alpha(0).setDuration(200).start();
        String title = vi ? "Nhóm lớp" : "Class group";
        View row = ZaloUi.row(context, title, ZaloUi.icon(context, "retry", dark), true, dark, null);
        ZaloUi.setRowNote(ZaloUi.rowTitle(row), title, (vi ? "Nhớ mang sách nhé!" : "Remember your books!") + "\n"
            + ScheduleLabels.time(context, at, vi) + " · " + ScheduleLabels.repeat(days, vi), dark);
        list.addView(row);
    }
}
