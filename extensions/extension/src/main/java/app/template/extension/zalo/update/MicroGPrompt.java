package app.template.extension.zalo.update;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.FileNotFoundException;
import java.lang.ref.WeakReference;

import app.template.extension.zalo.backup.DriveTokenRecovery;
import app.template.extension.zalo.backup.MicroG;
import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.shared.Browser;
import app.template.extension.zalo.shared.ZaloEnv;
import app.template.extension.zalo.ui.ZaloUi;

/**
 * Suggests installing microG when there is none, moving to microG 8 when only microG 7 is there, and updating
 * an outdated microG 8. Same rules as {@link StarPrompt}: Zalo's launcher Activity only, never during a call,
 * at most one Nezumi dialog per session; each dialog comes back after 7 days at the earliest.
 *
 * <p>The latest version is read at most once per 24 hours from the public release file of stable microG 8 and
 * later, and only while "New patch notifications" is on. That file does not exist before microG 8 is stable,
 * so nobody is sent to a version they cannot download yet. A new version is offered from the stored result,
 * which may be the next launch.
 */
public final class MicroGPrompt {
    private MicroGPrompt() { }

    private static final String TAG = "MicroGPrompt";
    private static final String DOWNLOAD_URL = "https://morphe.software/microg";
    private static final String RELEASE_URL =
        "https://raw.githubusercontent.com/MorpheApp/MicroG-RE/main/microg-release.json";
    private static final long CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000;
    private static final long REMIND_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000;
    /** After the update dialog (3 seconds), before the star prompt (5 seconds). */
    private static final long SHOW_DELAY_MS = 4000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    enum Kind { NONE, MISSING, OLD, OUTDATED }

    private static WeakReference<Activity> resumed = new WeakReference<>(null);
    private static boolean scheduled;
    private static boolean checkStarted;

    static void onResumed(Activity activity) {
        try {
            resumed = new WeakReference<>(activity);
            if (!checkStarted) {
                checkStarted = true;
                startCheck(activity.getApplicationContext());
            }
            if (scheduled || !eligible(activity)) return;
            scheduled = true;
            MAIN.postDelayed(() -> {
                scheduled = false;
                try {
                    if (resumed.get() == activity && eligible(activity)) showIfDue(activity);
                } catch (Throwable failure) {
                    NezumiLog.swallowed(Patch.CORE, TAG, "show failed", failure);
                }
            }, SHOW_DELAY_MS);
        } catch (Throwable failure) {
            NezumiLog.swallowed(Patch.CORE, TAG, "resume hook failed", failure);
        }
    }

    static void onPaused(Activity activity) {
        if (resumed.get() == activity) resumed = new WeakReference<>(null);
    }

    private static boolean eligible(Activity activity) {
        if (UpdateChecker.sessionBusy() || !UpdateChecker.isUsable(activity)) return false;
        long now = System.currentTimeMillis();
        long due = NezumiPrefs.of(activity).getLong(NezumiPrefs.MICROG_NEXT_DUE, 0);
        // A due date further away than one interval means the clock was moved back.
        if (now < due && due - now <= REMIND_INTERVAL_MS) return false;
        return StarPrompt.isLauncher(activity) && !StarPrompt.inCall(activity);
    }

    private static void showIfDue(Activity activity) {
        SharedPreferences prefs = NezumiPrefs.of(activity);
        boolean current = MicroG.isUsable(activity, MicroG.PACKAGE);
        boolean old = MicroG.isUsable(activity, MicroG.OLD_PACKAGE);
        String latest = UpdateChecker.isNotifyEnabled(activity) ? prefs.getString(NezumiPrefs.MICROG_LATEST, null) : null;
        Kind kind = decide(current, old, current ? versionOf(activity) : null, latest,
            prefs.getString(NezumiPrefs.MICROG_SKIPPED_VERSION, null));
        if (kind == Kind.NONE || kind == Kind.MISSING && prefs.getBoolean(NezumiPrefs.MICROG_INSTALL_DECLINED, false)) return;
        UpdateChecker.shownThisSession = true;
        // Moves forward at once, so a crash or a kill while it is open does not repeat it next launch.
        prefs.edit().putLong(NezumiPrefs.MICROG_NEXT_DUE, System.currentTimeMillis() + REMIND_INTERVAL_MS).apply();
        show(activity, kind, latest, true);
    }

    /** {@code installed} is the version of microG 8+; {@code latest} is null until a stable one is published. */
    static Kind decide(boolean current, boolean old, String installed, String latest, String skipped) {
        if (!current && !old) return Kind.MISSING;
        Version newest = Version.parse(latest);
        if (newest == null) return Kind.NONE;
        if (!current) return Kind.OLD;
        Version mine = Version.parse(installed);
        if (mine == null || newest.compareTo(mine) <= 0 || latest.equals(skipped)) return Kind.NONE;
        return Kind.OUTDATED;
    }

    private static String versionOf(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(MicroG.PACKAGE, 0).versionName;
        } catch (PackageManager.NameNotFoundException | RuntimeException failure) {
            return null;
        }
    }

    private static void startCheck(Context app) {
        if (app == null || !UpdateChecker.isNotifyEnabled(app)) return;
        if (!MicroG.isUsable(app, MicroG.PACKAGE) && !MicroG.isUsable(app, MicroG.OLD_PACKAGE)) return;
        SharedPreferences prefs = NezumiPrefs.of(app);
        long last = prefs.getLong(NezumiPrefs.MICROG_LAST_CHECK, 0);
        long now = System.currentTimeMillis();
        if (last > 0 && now >= last && now - last < CHECK_INTERVAL_MS) return;
        UpdateChecker.startThread(() -> {
            SharedPreferences.Editor edit = prefs.edit();
            try {
                UpdateChecker.Release release = UpdateChecker.fetch(RELEASE_URL);
                if (!release.preview) edit.putString(NezumiPrefs.MICROG_LATEST, release.version);
                NezumiLog.i(Patch.CORE, TAG, "latest microG " + release.version);
            } catch (FileNotFoundException notPublished) {
                NezumiLog.i(Patch.CORE, TAG, "no stable microG 8 yet");
            } catch (Exception failure) {
                NezumiLog.w(Patch.CORE, TAG, "microG update check failed", failure);
                return;
            }
            edit.putLong(NezumiPrefs.MICROG_LAST_CHECK, System.currentTimeMillis()).apply();
        }, null);
    }

    /** The user started something that needs microG and there is none: shown every time, whatever they chose before. */
    public static void showMissing(Activity activity) {
        if (UpdateChecker.isUsable(activity)) show(activity, Kind.MISSING, null, false);
    }

    private static void show(Activity context, Kind kind, String latest, boolean automatic) {
        boolean vi = ZaloEnv.isVietnamese(Patch.CORE, context);
        String title;
        String body;
        String optOut = null;
        if (kind == Kind.MISSING) {
            boolean drive = DriveTokenRecovery.isPatched();
            title = vi ? "Nên cài MicroG" : "Install MicroG";
            body = vi
                ? "Bản Zalo này cần MicroG để " + (drive ? "hiển thị Google Maps và sao lưu ảnh lên Google Drive" : "hiển thị Google Maps")
                    + ".\n\nCài xong, hãy buộc dừng rồi mở lại Zalo."
                : "This Zalo needs MicroG to " + (drive ? "show Google Maps and back up photos to Google Drive" : "show Google Maps")
                    + ".\n\nAfter installing it, force stop Zalo and open it again.";
            if (automatic) optOut = vi ? "Không nhắc nữa" : "Don't remind me";
        } else if (kind == Kind.OLD) {
            title = vi ? "Đã có MicroG " + latest : "MicroG " + latest + " is available";
            body = vi
                ? "Bạn đang dùng MicroG 7, sẽ ngừng được hỗ trợ trong bản sau.\n\nĐừng gỡ MicroG 7 trước: "
                    + "MicroG mới được cài song song và tự chép tài khoản sang. Cài xong, hãy buộc dừng rồi mở lại Zalo."
                : "You are using MicroG 7, which a later version will stop supporting.\n\nDo not uninstall MicroG 7 first: "
                    + "the new MicroG installs next to it and copies your accounts. Then force stop Zalo and open it again.";
        } else {
            title = vi ? "Có bản MicroG mới" : "New MicroG version";
            body = (vi ? "Bạn đang dùng " : "You are on ") + versionOf(context) + " → " + latest;
            optOut = vi ? "Bỏ qua bản này" : "Skip this version";
        }

        boolean dark = ZaloUi.isDarkMode(context);
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ZaloUi.px(context, 20), ZaloUi.px(context, 22), ZaloUi.px(context, 20), ZaloUi.px(context, 16));
        GradientDrawable background = new GradientDrawable();
        background.setColor(ZaloUi.dialogColor(context, dark));
        background.setCornerRadius(ZaloUi.px(context, 12));
        box.setBackground(background);

        TextView titleView = ZaloUi.text(context, title, dark);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        titleView.setTypeface(Typeface.create(titleView.getTypeface(), Typeface.BOLD));
        box.addView(titleView, row(context, 0));
        TextView bodyView = ZaloUi.text(context, body, dark);
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        bodyView.setTextColor(ZaloUi.secondaryText(dark));
        box.addView(bodyView, row(context, 8));

        TextView primary = ZaloUi.button(context, kind == Kind.MISSING ? (vi ? "Cài đặt" : "Install")
            : (vi ? "Cập nhật" : "Update"), true, dark);
        primary.setOnClickListener(clicked -> {
            dialog.dismiss();
            Browser.open(context, DOWNLOAD_URL, Patch.CORE);
        });
        box.addView(primary, row(context, 18));

        LinearLayout actions = new LinearLayout(context);
        actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        if (optOut != null) {
            TextView never = ZaloUi.text(context, optOut, dark);
            never.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            never.setTextColor(ZaloUi.accentColor(dark));
            never.setSingleLine(true);
            never.setPadding(ZaloUi.px(context, 4), ZaloUi.px(context, 9), ZaloUi.px(context, 4), ZaloUi.px(context, 9));
            never.setOnClickListener(clicked -> {
                dialog.dismiss();
                SharedPreferences.Editor edit = NezumiPrefs.of(context).edit();
                if (kind == Kind.MISSING) edit.putBoolean(NezumiPrefs.MICROG_INSTALL_DECLINED, true);
                // No wait after a skip: a version newer than this one is offered as soon as it is found.
                else edit.putString(NezumiPrefs.MICROG_SKIPPED_VERSION, latest).remove(NezumiPrefs.MICROG_NEXT_DUE);
                edit.apply();
            });
            actions.addView(never, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        TextView later = ZaloUi.button(context, vi ? "Để sau" : "Later", false, dark);
        later.setOnClickListener(clicked -> dialog.dismiss());
        actions.addView(later, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(actions, row(context, 8));

        dialog.setContentView(box);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0x00000000));
            dialog.setOnShowListener(shown -> window.setLayout(
                Math.min(context.getResources().getDisplayMetrics().widthPixels - ZaloUi.px(context, 48), ZaloUi.px(context, 340)),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        dialog.show();
    }

    private static LinearLayout.LayoutParams row(Context context, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = ZaloUi.px(context, topMargin);
        return params;
    }
}
