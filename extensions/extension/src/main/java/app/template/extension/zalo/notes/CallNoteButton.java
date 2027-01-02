package app.template.extension.zalo.notes;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.call.CallButtons;
import app.template.extension.zalo.lock.ChatLock;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.shared.ZaloEnv;

/**
 * The private note button on the call screens. On ZmInCallActivity it sits in Zalo's top-right button
 * cluster (floating there while the cluster is hidden during an incoming ring); on GroupCallActivity it
 * follows the flip-camera or minimise button, after the record button. It polls the call state, so a new
 * call in the same activity, the answer, PiP and the lock screen are all picked up. Main thread only.
 */
public final class CallNoteButton {
    private static final String TAG = "CallNoteButton";
    private static final String BUTTON_TAG = "nezumi-note-button";
    private static final String ICON_NOTE = "zds_ic_note_solid_24";
    private static final String ICON_EMPTY = "zds_ic_note_line_24";
    private static final long TICK_MS = 500;
    /** A tap on the button first closes the panel as an outside tap; it must not reopen it. */
    private static final long REOPEN_GUARD_MS = 500;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static CallNoteButton current;

    private final Activity activity;
    private final boolean group;
    private final CallNoteRules.Tracker tracker = new CallNoteRules.Tracker();
    private final Runnable tick = this::tick;
    private FrameLayout root;
    private View minimize;
    private ImageView button;
    private ViewTreeObserver.OnPreDrawListener groupSync;
    private Application.ActivityLifecycleCallbacks lifecycle;
    private BroadcastReceiver screenOff;
    private CallNoteCall call;
    private boolean enabled;
    private boolean disposed;
    private CallNotePanel panel;
    private Runnable editorCloser;
    private long outsideClosedAt;
    private String shownIcon;

    private CallNoteButton(Activity activity) {
        this.activity = activity;
        this.group = CallButtons.isGroupCallScreen(activity);
    }

    /**
     * Hook right after Zalo added the minimise button: at the end of ZmInCallActivity.k0() and in
     * GroupCallActivity.onCreate.
     */
    public static void attach(View minimize) {
        try {
            Activity activity = minimize == null ? null : ZaloEnv.activityOf(minimize.getContext());
            if (activity == null || !(minimize.getParent() instanceof FrameLayout)) return;
            if (current == null || current.activity != activity) {
                if (current != null) current.dispose();
                current = new CallNoteButton(activity);
                current.observe();
            }
            current.install(minimize);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "call note button failed", failure);
        }
    }

    private void install(View newMinimize) {
        removeButton();
        root = (FrameLayout) newMinimize.getParent();
        minimize = newMinimize;
        button = CallButtons.round(activity, BUTTON_TAG);
        button.setVisibility(View.GONE);
        button.setOnClickListener(view -> onTap());
        shownIcon = null;
        root.addOnLayoutChangeListener(resized);
        if (group) addFloating();
        // The cluster and the call model may not be ready yet.
        MAIN.removeCallbacks(tick);
        MAIN.post(tick);
    }

    /** Entering PiP resizes the screen: react without waiting for the next tick. */
    private final View.OnLayoutChangeListener resized = (view, l, t, r, b, ol, ot, or, ob) -> {
        if (r - l != or - ol || b - t != ob - ot) {
            MAIN.removeCallbacks(this.tick);
            MAIN.post(this.tick);
        }
    };

    private void tick() {
        if (disposed) return;
        try {
            if (activity.isDestroyed()) {
                dispose();
                return;
            }
            refresh();
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "call note refresh failed", failure);
        }
        MAIN.removeCallbacks(tick);
        MAIN.postDelayed(tick, TICK_MS);
    }

    /** Reads the call and brings button and panel up to date; returns what the button stands for. */
    private CallNoteRules.Button refresh() {
        call = CallNoteCall.read(activity, group);
        if (call != null && call.live) {
            String before = tracker.threadId();
            if (tracker.update(call.callId, call.threadId)) {
                enabled = NezumiPrefs.bool(activity, NezumiPrefs.CALL_NOTE_BUTTON, true);
            }
            // Another conversation: nothing of the previous one stays on screen (the editor saves first).
            if (before != null && !before.equals(tracker.threadId())) closeAll();
        }
        boolean pip = activity.isInPictureInPictureMode();
        if (pip || activity.isFinishing() || ((panel != null || editorCloser != null) && locked())) closeAll();

        String threadId = tracker.threadId();
        String key = enabled && threadId != null ? ConversationNotes.keyFor(threadId) : null;
        CallNoteRules.Button state = CallNoteRules.button(enabled && key != null, threadId,
            threadId != null && ChatLock.isLocked(threadId), key != null && ConversationNotes.has(activity, key));
        if (state == CallNoteRules.Button.HIDDEN) closePanel();
        if (panel != null) panel.setEditable(!ringing());
        show(state, pip);
        return state;
    }

    private boolean ringing() {
        return call != null && call.ringing;
    }

    private void show(CallNoteRules.Button state, boolean pip) {
        if (button == null) return;
        boolean visible = state != CallNoteRules.Button.HIDDEN && !pip;
        // The group screen has no cluster to hide the button with: follow the minimise button.
        if (group) visible &= (call != null && call.connecting) || minimize.getVisibility() == View.VISIBLE;
        else place();
        if (visible) setIcon(state == CallNoteRules.Button.NOTE);
        button.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void setIcon(boolean hasNote) {
        String name = hasNote ? ICON_NOTE : ICON_EMPTY;
        if (name.equals(shownIcon)) return;
        int id = activity.getResources().getIdentifier(name, "drawable", activity.getPackageName());
        if (id == 0) {
            NezumiLog.w(Patch.CONVERSATION_NOTES, TAG, "icon missing (" + name + ")");
            return;
        }
        Drawable icon = activity.getDrawable(id).mutate();
        icon.setTint(Color.WHITE);
        button.setImageDrawable(icon);
        boolean vi = vietnamese();
        button.setContentDescription(hasNote ? (vi ? "Xem ghi chú riêng" : "View private note")
            : (vi ? "Thêm ghi chú riêng" : "Add private note"));
        shownIcon = name;
    }

    // ---- placement ----

    private int size() {
        int width = minimize.getLayoutParams().width;
        return width > 0 ? width : CallButtons.dp(activity, 36);
    }

    /** 1-1: in the cluster next to the record button; floating at the same spot while it is hidden for a ring. */
    private void place() {
        int id = activity.getResources().getIdentifier("call_groupMiniButton", "id", activity.getPackageName());
        View cluster = id == 0 ? null : root.findViewById(id);
        boolean usable = cluster instanceof LinearLayout
            && (!ringing() || (cluster.getVisibility() == View.VISIBLE && cluster.getAlpha() > 0.01f));
        if (!usable) {
            if (button.getParent() != root) addFloating();
            return;
        }
        if (button.getParent() == cluster) return;
        detach();
        LinearLayout row = (LinearLayout) cluster;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size(), size());
        params.gravity = Gravity.CENTER_VERTICAL;
        params.rightMargin = CallButtons.dp(activity, 5);
        View record = row.findViewWithTag(CallButtons.RECORD_TAG);
        row.addView(button, record == null ? 0 : Math.max(0, row.indexOfChild(record)), params);
    }

    private void addFloating() {
        detach();
        FrameLayout.LayoutParams reference = (FrameLayout.LayoutParams) minimize.getLayoutParams();
        if (!group) {
            FrameLayout.LayoutParams params = CallButtons.topRight(activity, reference, size());
            View record = root.findViewWithTag(CallButtons.RECORD_TAG);
            // The record button floats there too when Zalo's cluster is missing.
            if (record != null && record.getParent() == root) {
                params.rightMargin += size() + CallButtons.dp(activity, 5);
                params.setMarginEnd(params.rightMargin);
            }
            root.addView(button, params);
            return;
        }
        // Right above the chevron, like the record button.
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size(), size(), Gravity.TOP | Gravity.START);
        params.topMargin = reference.topMargin;
        int index = root.indexOfChild(minimize);
        root.addView(button, index < 0 ? -1 : index + 1, params);
        followGroupControls();
    }

    /**
     * Group: right of the minimise button, or left of flip-camera once it is shown, one place further when the
     * record button is there. Moves and fades with its anchor. While ringing Zalo shows neither, so it takes
     * the top-right corner.
     */
    private void followGroupControls() {
        if (groupSync != null) return;
        Rect rect = new Rect();
        groupSync = () -> {
            try {
                if (button == null || button.getParent() != root) return true;
                int size = size();
                int gap = CallButtons.dp(activity, 5);
                FrameLayout.LayoutParams reference = (FrameLayout.LayoutParams) minimize.getLayoutParams();
                if (ringing()) {
                    button.setTranslationX(0);
                    button.setTranslationY(0);
                    button.setAlpha(1f);
                    int edge = Math.max(reference.leftMargin, CallButtons.dp(activity, 8));
                    return !CallButtons.move(button, reference.topMargin, root.getWidth() - edge - size);
                }
                View flip = CallButtons.byName(activity, "call_miniFlipCamBtn");
                boolean useFlip = flip != null && flip.getVisibility() == View.VISIBLE && flip.getWidth() > 0
                    && CallButtons.isUnder(flip, root);
                View anchor = useFlip ? flip : minimize;
                if (anchor.getWidth() <= 0 || !CallButtons.layoutRect(root, anchor, rect)) return true;
                int slot = root.findViewWithTag(CallButtons.RECORD_TAG) != null ? 1 : 0;
                int left = useFlip ? rect.left - (slot + 1) * (size + gap) : rect.right + gap + slot * (size + gap);
                boolean moved = CallButtons.move(button, rect.top + (anchor.getHeight() - size) / 2, left);
                CallButtons.mirror(button, anchor, root);
                return !moved;
            } catch (RuntimeException failure) {
                NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "group note button sync failed", failure);
                return true;
            }
        };
        root.getViewTreeObserver().addOnPreDrawListener(groupSync);
    }

    private void detach() {
        if (button != null && button.getParent() instanceof ViewGroup) ((ViewGroup) button.getParent()).removeView(button);
    }

    private void removeButton() {
        if (root != null) {
            root.removeOnLayoutChangeListener(resized);
            if (groupSync != null) root.getViewTreeObserver().removeOnPreDrawListener(groupSync);
        }
        groupSync = null;
        detach();
    }

    // ---- actions ----

    private void onTap() {
        try {
            if (SystemClock.uptimeMillis() - outsideClosedAt < REOPEN_GUARD_MS) return;
            CallNoteRules.Tap tap = CallNoteRules.tap(refresh(), ringing());
            if (tap == CallNoteRules.Tap.ANSWER_FIRST) {
                toast(vietnamese() ? "Nghe máy trước để thêm ghi chú" : "Answer first to add a note");
            } else if (tap != CallNoteRules.Tap.NOTHING) {
                String threadId = tracker.threadId();
                unlocked(() -> open(threadId));
            }
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "call note tap failed", failure);
        }
    }

    /** Opens the panel or the editor, re-checking everything (the unlock may have taken a while). */
    private void open(String threadId) {
        try {
            if (disposed || activity.isFinishing()) return;
            CallNoteRules.Tap tap = CallNoteRules.tap(refresh(), ringing());
            if (threadId == null || !threadId.equals(tracker.threadId())) return;
            if (tap == CallNoteRules.Tap.PANEL) openPanel();
            else if (tap == CallNoteRules.Tap.EDITOR) openEditor();
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "call note not opened", failure);
        }
    }

    private void openPanel() {
        closePanel();
        Note note = ConversationNotes.get(activity, ConversationNotes.keyFor(tracker.threadId()));
        if (note == null) return;
        CallNotePanel[] opened = new CallNotePanel[1];
        opened[0] = new CallNotePanel(activity, button, note, vietnamese(), () -> {
            if (ringing()) return;
            closePanel();
            openEditor();
        }, () -> outsideClosedAt = SystemClock.uptimeMillis(), () -> {
            if (panel == opened[0]) panel = null;
        });
        panel = opened[0];
        panel.setEditable(!ringing());
    }

    private void openEditor() {
        if (editorCloser != null) return;
        String name = call == null ? null : call.name;
        editorCloser = NoteEditor.open(activity, tracker.threadId(), name, () -> {
            editorCloser = null;
            if (!disposed) {
                MAIN.removeCallbacks(tick);
                MAIN.post(tick);
            }
        });
    }

    private void closePanel() {
        CallNotePanel open = panel;
        panel = null;
        if (open != null) open.dismiss();
    }

    private void closeAll() {
        closePanel();
        Runnable closer = editorCloser;
        editorCloser = null;
        if (closer != null) closer.run();
    }

    private boolean locked() {
        KeyguardManager keyguard = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard != null && keyguard.isKeyguardLocked();
    }

    private void unlocked(Runnable action) {
        if (!locked()) {
            action.run();
        } else if (Build.VERSION.SDK_INT >= 26) {
            KeyguardManager keyguard = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
            keyguard.requestDismissKeyguard(activity, new KeyguardManager.KeyguardDismissCallback() {
                @Override
                public void onDismissSucceeded() {
                    MAIN.post(action);
                }
            });
        } else {
            toast(vietnamese() ? "Mở khoá máy để xem ghi chú" : "Unlock the phone to see the note");
        }
    }

    private boolean vietnamese() {
        return ZaloEnv.isVietnamese(Patch.CONVERSATION_NOTES, activity);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    // ---- closing with the screen ----

    private void observe() {
        lifecycle = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPaused(Activity other) {
                if (other == activity && (other.isFinishing() || other.isInPictureInPictureMode())) closeSafely();
            }

            @Override public void onActivityStopped(Activity other) {
                if (other == activity && other.isFinishing()) closeSafely();
            }

            @Override public void onActivityDestroyed(Activity other) {
                if (other == activity) dispose();
            }

            @Override public void onActivityCreated(Activity other, Bundle state) { }
            @Override public void onActivityStarted(Activity other) { }
            @Override public void onActivityResumed(Activity other) { }
            @Override public void onActivitySaveInstanceState(Activity other, Bundle state) { }
        };
        activity.getApplication().registerActivityLifecycleCallbacks(lifecycle);
        // Sent when the phone goes to sleep, not when the proximity sensor blanks the display.
        screenOff = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent != null && Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) closeSafely();
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        Context app = activity.getApplicationContext();
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(screenOff, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(screenOff, filter);
    }

    private void closeSafely() {
        try {
            closeAll();
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "call note not closed", failure);
        }
    }

    private void dispose() {
        if (disposed) return;
        disposed = true;
        closeSafely();
        try {
            MAIN.removeCallbacks(tick);
            removeButton();
            if (lifecycle != null) activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
            if (screenOff != null) activity.getApplicationContext().unregisterReceiver(screenOff);
        } catch (Throwable failure) {
            NezumiLog.swallowedOnce(Patch.CONVERSATION_NOTES, TAG, "call note clean-up failed", failure);
        }
        if (current == this) current = null;
    }
}
