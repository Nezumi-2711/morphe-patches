package app.template.extension.zalo.glassbubbles;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import app.template.extension.zalo.appearance.AccentColorPage;
import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.ui.ZaloUi;

/**
 * "Customize glass bubbles": a live preview, background chips, presets, colours and sliders. Edits a
 * draft; Apply saves it and the chats use it when next drawn. Cancel, back and a tap outside discard
 * the draft.
 */
public final class GlassBubbleDialog {
    private static final String TAG = "GlassBubbleDialog";
    private static final float MAX_HEIGHT_FRACTION = 0.86f;
    private static final int[] SWATCHES = {
        0xFF0068FF, 0xFF0B7A5B, 0xFF7B4DD6, 0xFFD6336C, 0xFFE8590C, 0xFF5C6B82,
    };
    private static final int CUSTOM_START = 0xFF14B8A6;

    /** Name of the saved style, or "Custom". */
    public static String styleName(Context context, boolean vietnamese) {
        return name(GlassBubbleConfig.fromPrefs(context).preset(), vietnamese);
    }

    private static String name(int preset, boolean vietnamese) {
        switch (preset) {
            case GlassBubbleConfig.PRESET_CLEAR: return vietnamese ? "Trong" : "Clear";
            case GlassBubbleConfig.PRESET_BALANCED: return vietnamese ? "Cân bằng" : "Balanced";
            case GlassBubbleConfig.PRESET_FROSTED: return vietnamese ? "Mờ" : "Frosted";
            default: return vietnamese ? "Tuỳ chỉnh" : "Custom";
        }
    }

    /** Opens the dialog; {@code onApplied} runs after Apply saved. */
    public static void show(Context context, boolean darkMode, boolean vietnamese, Runnable onApplied) {
        try {
            new GlassBubbleDialog(context, darkMode, vietnamese, onApplied).open();
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.e(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "customize dialog failed", failure);
        }
    }

    /** After the on/off switch changed. */
    public static void onToggled() {
        try {
            GlassBubbles.settingsChanged();
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "toggle not applied", failure);
        }
    }

    private final Context context;
    private final boolean dark;
    private final boolean vi;
    private final Runnable onApplied;
    private GlassBubbleConfig draft;
    private final int accent;
    private final int textColor;
    private final int subColor;
    private final int dividerColor;

    private Dialog dialog;
    private GlassPreviewView preview;
    private TextView flatNote;
    private final TextView[] backgroundChips = new TextView[3];
    private TextView runChip;
    private TextView styleHeader;
    private final TextView[] presetButtons = new TextView[3];
    private Swatches sentSwatches;
    private Swatches receivedSwatches;
    private View receivedBlock;
    private CompoundButton sameSwitch;
    private Slider blurSlider;
    private Slider tintSlider;
    private Slider rimSlider;
    private boolean binding;

    private GlassBubbleDialog(Context context, boolean darkMode, boolean vietnamese, Runnable onApplied) {
        this.context = context;
        this.dark = darkMode;
        this.vi = vietnamese;
        this.onApplied = onApplied;
        this.draft = GlassBubbleConfig.fromPrefs(context);
        accent = ZaloUi.accentColor(darkMode);
        textColor = ZaloUi.primaryText(context, darkMode);
        subColor = ZaloUi.secondaryText(darkMode);
        dividerColor = ZaloUi.divider(context, darkMode);
    }

    private String s(String vietnamese, String english) {
        return vi ? vietnamese : english;
    }

    private int dp(float value) {
        return ZaloUi.px(context, value);
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrapWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView label(String value, float size, int color) {
        TextView view = ZaloUi.text(context, value, dark);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        return view;
    }

    private static void bold(TextView view) {
        view.setTypeface(Typeface.create(view.getTypeface(), Typeface.BOLD));
    }

    private void open() {
        dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        int maxHeight = Math.round(context.getResources().getDisplayMetrics().heightPixels * MAX_HEIGHT_FRACTION);
        LinearLayout box = new MaxHeightLinearLayout(context, maxHeight);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(18), dp(16), dp(14));
        GradientDrawable background = new GradientDrawable();
        background.setColor(ZaloUi.dialogColor(context, dark));
        background.setCornerRadius(dp(12));
        box.setBackground(background);

        TextView title = label(s("Tuỳ chỉnh bong bóng kính", "Customize glass bubbles"), 18, textColor);
        bold(title);
        LinearLayout.LayoutParams titleParams = matchWrap();
        titleParams.bottomMargin = dp(10);
        box.addView(title, titleParams);

        // The preview stays above the scrolling controls, so every control is seen acting on it.
        FrameLayout frame = new FrameLayout(context);
        ZaloUi.clipRounded(frame, dp(12));
        preview = new GlassPreviewView(context, dark, vi, draft);
        preview.setContentDescription(s("Xem thử, cuộn để xem thêm", "Preview, scroll to see more"));
        frame.addView(preview, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(196));
        previewParams.bottomMargin = dp(10);
        box.addView(frame, previewParams);

        flatNote = label(s("Không có hình nền nên kính chỉ còn lớp màu và viền.",
            "Without a wallpaper the glass is only its tint and rim."), 12, subColor);
        LinearLayout.LayoutParams flatParams = matchWrap();
        flatParams.bottomMargin = dp(8);
        box.addView(flatNote, flatParams);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(controls, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        buildControls(controls);
        // Height 0 + weight: the scroller takes what is left once the box reaches its max height.
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout.LayoutParams actionsParams = matchWrap();
        actionsParams.topMargin = dp(10);
        box.addView(buildActions(), actionsParams);

        dialog.setContentView(box);
        Window window = dialog.getWindow();
        if (window != null) window.setBackgroundDrawable(new ColorDrawable(0x00000000));
        refresh();
        dialog.show();
        if (window != null) {
            int width = Math.min(context.getResources().getDisplayMetrics().widthPixels - dp(32), dp(360));
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void buildControls(LinearLayout list) {
        HorizontalScrollView chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout chips = new LinearLayout(context);
        String[] backgrounds = {
            s("Ảnh tối", "Dark photo"), s("Ảnh sáng rực", "Bright photo"), s("Không có hình nền", "No wallpaper"),
        };
        for (int index = 0; index < backgrounds.length; index++) {
            int kind = index;
            backgroundChips[index] = chip(backgrounds[index]);
            backgroundChips[index].setOnClickListener(view -> {
                preview.setBackgroundKind(kind);
                refresh();
            });
            chips.addView(backgroundChips[index], chipParams(index > 0));
        }
        runChip = chip(s("Nội dung chạy", "Moving content"));
        runChip.setOnClickListener(view -> {
            preview.setRunning(!preview.isRunning());
            refresh();
        });
        chips.addView(runChip, chipParams(true));
        chipScroll.addView(chips);
        list.addView(chipScroll, matchWrap());

        styleHeader = section(list, s("Kiểu", "Style"));
        LinearLayout segment = new LinearLayout(context);
        GradientDrawable border = new GradientDrawable();
        border.setStroke(Math.max(1, dp(1)), dividerColor);
        border.setCornerRadius(dp(10));
        segment.setBackground(border);
        segment.setClipToOutline(true);
        for (int index = 0; index < presetButtons.length; index++) {
            if (index > 0) {
                View line = new View(context);
                line.setBackgroundColor(dividerColor);
                segment.addView(line, new LinearLayout.LayoutParams(Math.max(1, dp(1)), ViewGroup.LayoutParams.MATCH_PARENT));
            }
            int preset = index;
            TextView button = label(name(index, vi), 13, textColor);
            button.setGravity(Gravity.CENTER);
            button.setSingleLine(true);
            button.setPadding(dp(4), dp(7), dp(4), dp(7));
            button.setOnClickListener(view -> {
                draft.applyPreset(preset);
                refresh();
            });
            presetButtons[index] = button;
            segment.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        list.addView(segment, matchWrap());

        section(list, s("Màu kính", "Glass colour"));
        sentSwatches = new Swatches(list, s("Tin bạn gửi", "Messages you send"), s("Theo màu nhấn", "Follow accent"),
            "A", color -> draft.sentColor = color);
        LinearLayout received = new LinearLayout(context);
        received.setOrientation(LinearLayout.VERTICAL);
        receivedSwatches = new Swatches(received, s("Tin nhận được", "Messages you receive"), s("Trung tính", "Neutral"),
            "", color -> draft.receivedColor = color);
        list.addView(received, matchWrap());
        receivedBlock = received;
        sameSwitch = toggle(list, s("Dùng chung một màu", "Use one colour for both"), checked -> draft.sameColor = checked);

        section(list, s("Thông số", "Look"));
        blurSlider = new Slider(list, s("Độ mờ", "Blur"), GlassBubbleConfig.MAX_BLUR_DP, " dp", value -> draft.blurDp = value);
        tintSlider = new Slider(list, dark ? s("Độ phủ màu (giao diện tối)", "Tint (dark theme)")
            : s("Độ phủ màu (giao diện sáng)", "Tint (light theme)"), GlassBubbleConfig.MAX_TINT, " %", value -> {
                if (dark) draft.tintDark = value;
                else draft.tintLight = value;
            });
        rimSlider = new Slider(list, s("Viền sáng", "Rim light"), GlassBubbleConfig.MAX_RIM, " %", value -> draft.rim = value);
    }

    private View buildActions() {
        LinearLayout actions = new LinearLayout(context);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        TextView reset = label(s("Mặc định", "Default"), 14, accent);
        reset.setSingleLine(true);
        reset.setPadding(dp(6), dp(9), dp(6), dp(9));
        reset.setOnClickListener(view -> {
            draft = GlassBubbleConfig.defaults();
            preview.setConfig(draft);
            refresh();
        });
        actions.addView(reset);
        actions.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView cancel = ZaloUi.button(context, s("Huỷ", "Cancel"), false, dark);
        cancel.setOnClickListener(view -> dialog.cancel());
        actions.addView(cancel);
        TextView apply = ZaloUi.button(context, s("Áp dụng", "Apply"), true, dark);
        apply.setOnClickListener(view -> apply());
        LinearLayout.LayoutParams applyParams = wrapWrap();
        applyParams.leftMargin = dp(8);
        actions.addView(apply, applyParams);
        return actions;
    }

    private void apply() {
        try {
            draft.save(context);
            GlassBubbles.settingsChanged();
            NezumiLog.i(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "look applied: preset=" + draft.preset()
                + " blur=" + draft.blurDp + " tint=" + draft.tintLight + "/" + draft.tintDark + " rim=" + draft.rim
                + " sameColor=" + draft.sameColor);
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.e(Patch.FROSTED_GLASS_CHAT_BUBBLES, TAG, "apply failed", failure);
            dialog.dismiss();
            return;
        }
        dialog.dismiss();
        if (onApplied != null) onApplied.run();
        Toast.makeText(context, s("Đã áp dụng kiểu ", "Style applied: ") + name(draft.preset(), vi), Toast.LENGTH_SHORT).show();
    }

    /** Pushes the draft into the preview and the controls. */
    private void refresh() {
        binding = true;
        try {
            preview.invalidate();
            flatNote.setVisibility(preview.background() == GlassPreviewView.BG_NONE ? View.VISIBLE : View.GONE);
            for (int index = 0; index < backgroundChips.length; index++) {
                setChip(backgroundChips[index], preview.background() == index);
            }
            setChip(runChip, preview.isRunning());
            int preset = draft.preset();
            String style = s("Kiểu", "Style");
            styleHeader.setText(preset >= 0 ? style : style + " · " + name(-1, vi));
            for (int index = 0; index < presetButtons.length; index++) {
                boolean on = index == preset;
                presetButtons[index].setBackgroundColor(on ? accent : 0x00000000);
                presetButtons[index].setTextColor(on ? ZaloUi.onAccentColor(dark) : textColor);
            }
            boolean amoled = dark && ZaloUi.attrColor(context, "layer_background", 0) == 0xFF000000;
            sentSwatches.show(draft.sentColor, ZaloUi.brand(0xFF0068FF));
            receivedSwatches.show(draft.receivedColor, GlassBubbleConfig.neutral(dark, amoled));
            receivedBlock.setVisibility(draft.sameColor ? View.GONE : View.VISIBLE);
            sameSwitch.setChecked(draft.sameColor);
            blurSlider.set(draft.blurDp);
            tintSlider.set(dark ? draft.tintDark : draft.tintLight);
            rimSlider.set(draft.rim);
        } finally {
            binding = false;
        }
    }

    // ==================== small builders ====================

    private TextView section(LinearLayout list, String title) {
        TextView heading = label(title, 12, ZaloUi.groupColor(dark));
        bold(heading);
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(14);
        params.bottomMargin = dp(6);
        list.addView(heading, params);
        return heading;
    }

    private TextView chip(String value) {
        TextView chip = label(value, 12, textColor);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        chip.setClickable(true);
        return chip;
    }

    private LinearLayout.LayoutParams chipParams(boolean gap) {
        LinearLayout.LayoutParams params = wrapWrap();
        if (gap) params.leftMargin = dp(6);
        return params;
    }

    private void setChip(TextView chip, boolean on) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(14));
        shape.setStroke(Math.max(1, dp(1)), on ? accent : dividerColor);
        shape.setColor(on ? (accent & 0x00FFFFFF) | 0x1A000000 : 0x00000000);
        chip.setBackground(shape);
        chip.setTextColor(on ? accent : textColor);
    }

    private interface IntSetter {
        void set(int value);
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    /** A row of colour dots: the default, the swatches and a custom colour. */
    private final class Swatches {
        private final FrameLayout[] rings = new FrameLayout[SWATCHES.length + 2];
        private final TextView[] dots = new TextView[SWATCHES.length + 2];
        private int selected;

        Swatches(LinearLayout list, String title, String defaultName, String defaultText, IntSetter setter) {
            TextView name = label(title, 13, textColor);
            LinearLayout.LayoutParams nameParams = matchWrap();
            nameParams.topMargin = dp(6);
            nameParams.bottomMargin = dp(4);
            list.addView(name, nameParams);
            LinearLayout row = new LinearLayout(context);
            String[] names = {
                s("Xanh dương", "Blue"), s("Xanh lá", "Green"), s("Tím", "Purple"), s("Hồng", "Pink"), s("Cam", "Orange"),
                s("Xám xanh", "Blue grey"),
            };
            for (int index = 0; index < dots.length; index++) {
                boolean standard = index == 0;
                boolean custom = index == dots.length - 1;
                int color = standard || custom ? 0 : SWATCHES[index - 1];
                TextView dot = label(standard ? defaultText : "", 12, textColor);
                dot.setGravity(Gravity.CENTER);
                bold(dot);
                dot.setContentDescription(standard ? defaultName
                    : custom ? s("Chọn màu khác", "Pick another colour") : names[index - 1]);
                dot.setClickable(true);
                dot.setOnClickListener(view -> {
                    if (custom) {
                        pickColor(selected != 0 ? selected : CUSTOM_START, picked -> {
                            setter.set(picked);
                            refresh();
                        });
                        return;
                    }
                    setter.set(color);
                    refresh();
                });
                dots[index] = dot;
                FrameLayout ring = new FrameLayout(context);
                ring.addView(dot, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
                rings[index] = ring;
                // Equal shares, so the eight dots fit a narrow dialog.
                FrameLayout share = new FrameLayout(context);
                share.addView(ring, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
                row.addView(share, new LinearLayout.LayoutParams(0, dp(34), 1f));
            }
            list.addView(row, matchWrap());
        }

        /** Marks {@code color}; 0 is the default, drawn in {@code defaultColor}. */
        void show(int color, int defaultColor) {
            selected = color;
            int marked = color == 0 ? 0 : dots.length - 1;
            for (int index = 1; index < dots.length - 1; index++) {
                if (SWATCHES[index - 1] == color) marked = index;
            }
            for (int index = 0; index < dots.length; index++) {
                GradientDrawable fill;
                if (index == dots.length - 1) {
                    fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[] { 0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF });
                } else {
                    fill = new GradientDrawable();
                    fill.setColor(index == 0 ? defaultColor : SWATCHES[index - 1]);
                }
                fill.setShape(GradientDrawable.OVAL);
                fill.setStroke(Math.max(1, dp(1)), dividerColor);
                dots[index].setBackground(fill);
                if (index == 0) {
                    dots[index].setTextColor(BubbleContrast.luminance(defaultColor) > 0.4 ? 0xFF000000 : 0xFFFFFFFF);
                }
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                if (index == marked) ring.setStroke(dp(2), accent);
                rings[index].setBackground(ring);
                dots[index].setSelected(index == marked);
            }
        }
    }

    /** A small saturation, value and hue picker, built from the accent page's views. */
    private void pickColor(int initial, IntSetter onPicked) {
        Dialog picker = new Dialog(context);
        picker.requestWindowFeature(Window.FEATURE_NO_TITLE);
        float[] hsv = new float[3];
        Color.colorToHSV(initial, hsv);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        GradientDrawable background = new GradientDrawable();
        background.setColor(ZaloUi.dialogColor(context, dark));
        background.setCornerRadius(dp(12));
        box.setBackground(background);

        View current = new View(context);
        GradientDrawable currentFill = new GradientDrawable();
        currentFill.setCornerRadius(dp(8));
        current.setBackground(currentFill);
        box.addView(current, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)));
        AccentColorPage.SaturationValueView square = new AccentColorPage.SaturationValueView(context);
        LinearLayout.LayoutParams squareParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160));
        squareParams.topMargin = dp(14);
        box.addView(square, squareParams);
        AccentColorPage.HueView hue = new AccentColorPage.HueView(context);
        LinearLayout.LayoutParams hueParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28));
        hueParams.topMargin = dp(12);
        box.addView(hue, hueParams);

        Runnable update = () -> {
            currentFill.setColor(Color.HSVToColor(hsv));
            square.set(hsv);
            hue.set(hsv[0]);
        };
        square.listener = (saturation, value) -> {
            hsv[1] = saturation;
            hsv[2] = value;
            update.run();
        };
        hue.listener = degrees -> {
            hsv[0] = degrees;
            update.run();
        };
        update.run();

        LinearLayout actions = new LinearLayout(context);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView cancel = ZaloUi.button(context, s("Huỷ", "Cancel"), false, dark);
        cancel.setOnClickListener(view -> picker.dismiss());
        actions.addView(cancel);
        TextView save = ZaloUi.button(context, s("Lưu", "Save"), true, dark);
        save.setOnClickListener(view -> {
            picker.dismiss();
            onPicked.set(0xFF000000 | Color.HSVToColor(hsv));
        });
        LinearLayout.LayoutParams saveParams = wrapWrap();
        saveParams.leftMargin = dp(8);
        actions.addView(save, saveParams);
        LinearLayout.LayoutParams actionsParams = matchWrap();
        actionsParams.topMargin = dp(16);
        box.addView(actions, actionsParams);

        picker.setContentView(box);
        Window window = picker.getWindow();
        if (window != null) window.setBackgroundDrawable(new ColorDrawable(0x00000000));
        picker.show();
        if (window != null) {
            int width = Math.min(context.getResources().getDisplayMetrics().widthPixels - dp(32), dp(360));
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private CompoundButton toggle(LinearLayout list, String title, BoolSetter setter) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));
        row.addView(label(title, 14, textColor), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        CompoundButton toggle = ZaloUi.switchButton(context, dark);
        toggle.setContentDescription(title);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            setter.set(checked);
            refresh();
        });
        LinearLayout.LayoutParams toggleParams = wrapWrap();
        toggleParams.leftMargin = dp(8);
        row.addView(toggle, toggleParams);
        row.setOnClickListener(view -> toggle.setChecked(!toggle.isChecked()));
        LinearLayout.LayoutParams rowParams = matchWrap();
        rowParams.topMargin = dp(6);
        list.addView(row, rowParams);
        return toggle;
    }

    /** Label and value on one line over a SeekBar. */
    private final class Slider {
        private final SeekBar seek;
        private final TextView value;
        private final String unit;

        Slider(LinearLayout list, String title, int max, String unit, IntSetter setter) {
            this.unit = unit;
            LinearLayout header = new LinearLayout(context);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = label(title, 14, textColor);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            header.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            value = label("", 12, subColor);
            LinearLayout.LayoutParams valueParams = wrapWrap();
            valueParams.leftMargin = dp(8);
            header.addView(value, valueParams);
            LinearLayout.LayoutParams headerParams = matchWrap();
            headerParams.topMargin = dp(8);
            list.addView(header, headerParams);

            seek = new SeekBar(context);
            seek.setMax(max);
            seek.setContentDescription(title);
            seek.setProgressTintList(ColorStateList.valueOf(accent));
            seek.setThumbTintList(ColorStateList.valueOf(accent));
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(dark ? 0xFF4A4D52 : 0xFFC4C9CF));
            seek.setPadding(dp(8), dp(6), dp(8), dp(6));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser || binding) return;
                    setter.set(progress);
                    refresh();
                }

                @Override
                public void onStartTrackingTouch(SeekBar bar) { }

                @Override
                public void onStopTrackingTouch(SeekBar bar) { }
            });
            list.addView(seek, matchWrap());
        }

        void set(int progress) {
            seek.setProgress(progress);
            value.setText(progress + unit);
        }
    }

    /** Vertical box that never grows past {@code maxHeight}; weighted children shrink to fit. */
    private static final class MaxHeightLinearLayout extends LinearLayout {
        private final int maxHeight;

        MaxHeightLinearLayout(Context context, int maxHeight) {
            super(context);
            this.maxHeight = maxHeight;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            int limit = mode == MeasureSpec.UNSPECIFIED ? maxHeight : Math.min(size, maxHeight);
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
        }
    }
}
