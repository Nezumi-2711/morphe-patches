package app.template.extension.zalo.navigation;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsetsController;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.template.extension.zalo.buglog.NezumiLog;
import app.template.extension.zalo.buglog.Patch;
import app.template.extension.zalo.navigation.liquidglass.LiquidGlassView;
import app.template.extension.zalo.settings.NezumiPrefs;
import app.template.extension.zalo.shared.ZaloEnv;
import app.template.extension.zalo.ui.ZaloUi;

/**
 * Modern main-screen header: flat theme background (or liquid glass), the Zalo wordmark on
 * Messages and the tab name elsewhere, and a search pill under the title row on Messages and
 * Contacts that folds away once the list scrolls and comes back at the top.
 *
 * <p>Hooks, all on the main thread:
 * <ul>
 *   <li>{@link #install} at the end of MainTabView's onCreateView: adds the background (below the
 *   ActionBar) and the search row (above it) to MainTabFrameLayout.</li>
 *   <li>{@link #pagerHeight} in MainTabFrameLayout.onMeasure (through {@link MainScreen}): the
 *   pager gets the action bar height back and is shifted up by it, so content can scroll behind the
 *   header; each page is padded down by the header height instead.</li>
 *   <li>{@link #defaultLightStatusBar} where the launcher picks the default status bar icons
 *   (through {@link MainScreen}): dark icons over the light header.</li>
 * </ul>
 * Zalo builds the title row itself (B5: search button + MainTabSearchBar in a LinearLayout); it is
 * rearranged on the first layout pass after it exists. The search pill and the moved search button
 * only call the original button's click, so search opens exactly as before. Whether a screen is
 * modernised is decided once, when it is created; every hook is a no-op for other screens.
 */
public final class ModernHeader {
    private ModernHeader() { }

    private static final String TAG = "ModernHeader";
    private static final int PILL_ROW_DP = 52;
    private static final int PILL_HEIGHT_DP = 36;
    private static final int TITLE_SIDE_DP = 16;
    private static final int LOGO_HEIGHT_DP = 20;
    private static final int ANIMATION_MS = 200;

    /** Page kinds: only Messages and Contacts get the search pill; Messages shows the wordmark. */
    static final int KIND_OTHER = 0;
    static final int KIND_MESSAGES = 1;
    static final int KIND_CONTACTS = 2;

    private static final Map<View, Screen> SCREENS = new WeakHashMap<>();
    private static Method currentItemGetter;
    private static Method scrollOffsetGetter;
    private static boolean scrollOffsetFailed;

    // ==================== pure logic ====================

    /** The pill shows on a pill page while its list is at the top (or the page does not scroll behind the header). */
    static boolean showPill(int kind, boolean listAtTop) {
        return kind != KIND_OTHER && listAtTop;
    }

    /** Header background height: the action bar plus the shown part ({@code 0..1}) of the pill row. */
    static int headerHeight(int bar, int pillRow, float shown) {
        return bar + Math.round(pillRow * Math.max(0f, Math.min(1f, shown)));
    }

    /** Top padding a page's content needs to start below the header. */
    static int overlap(int bar, int pillRow, int kind) {
        return bar + (kind == KIND_OTHER ? 0 : pillRow);
    }

    // ==================== hooks ====================

    /** Set once the main screen hook has run: the patch is in this build. */
    private static volatile boolean patched;

    /** Pages built by Nezumi (settings and its sub-pages) take the flat header too while it is on. */
    public static boolean pagesUseFlatHeader(Context context) {
        return patched && NezumiPrefs.bool(context, NezumiPrefs.MODERN_HEADER, true);
    }

    /** End of MainTabView.onCreateView; {@code root} is the inflated MainTabFrameLayout. */
    public static void install(View root) {
        try {
            patched = true;
            if (!(root instanceof ViewGroup) || SCREENS.containsKey(root)) return;
            Context context = root.getContext();
            if (!NezumiPrefs.bool(context, NezumiPrefs.MODERN_HEADER, true)) return;
            ViewGroup frame = (ViewGroup) root;
            View bar = directChild(frame, id(root, "zalo_action_bar"));
            View pager = directChild(frame, id(root, "pager"));
            if (!(bar instanceof ViewGroup) || pager == null) {
                NezumiLog.w(Patch.MODERN_HEADER, TAG, "action bar or pager not found, keeping the original header");
                return;
            }
            Screen screen = new Screen(frame, (ViewGroup) bar, pager,
                NezumiPrefs.bool(context, NezumiPrefs.MODERN_HEADER_GLASS, false));
            screen.install();
            SCREENS.put(root, screen);
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.e(Patch.MODERN_HEADER, TAG, "install failed, keeping the original header", failure);
        }
    }

    /**
     * MessagesView.G7: Zalo re-pads its list to the label tab height on every tab update. A list this
     * header pads keeps the header's share on top, so it does not jump up for a frame and back.
     */
    public static void messagesListPadding(View list, int left, int top, int right, int bottom) {
        try {
            for (Screen screen : SCREENS.values()) {
                if (screen.repad(list, left, top, right, bottom)) return;
            }
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "list padding passthrough failed", failure);
        }
        list.setPadding(left, top, right, bottom);
    }

    /** MainTabFrameLayout.onMeasure: a modernised screen's pager also covers the action bar. */
    public static int pagerHeight(View frame, int height) {
        Screen screen = SCREENS.get(frame);
        return screen == null ? height : height + screen.pagerExtra();
    }

    /** Launcher default (no explicit request): dark status bar icons while a light modern header is shown. */
    public static boolean defaultLightStatusBar(boolean original) {
        try {
            for (Screen screen : new ArrayList<>(SCREENS.values())) {
                if (screen.wantsLightStatusBar()) return true;
            }
        } catch (RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "status bar default failed", failure);
        }
        return original;
    }

    // ==================== secondary-screen headers ====================

    /** ZdsActionBar backgroundType / actionbarType enum values (a2w.BLUE, b2w.WEB_TYPE). */
    private static final int ZDS_BLUE_BACKGROUND = 0;
    private static final int ZDS_WEB_TYPE = 1;

    /**
     * End of ZdsActionBar(Context, AttributeSet): Zalo's own white header style for a blue header
     * inflated from a layout (settings, profile and other sub-screens), or 0 to keep it. Headers built
     * in code pass no attributes and stay as they are: the chat screen's header is left alone for now.
     * The patch applies the style with ZdsActionBar's restyle method, then calls {@link #restyleZdsButtons}.
     */
    public static int zdsHeaderStyle(View bar, AttributeSet attrs) {
        try {
            if (attrs == null) return 0;
            Context context = bar.getContext();
            if (!NezumiPrefs.bool(context, NezumiPrefs.MODERN_HEADER, true)) return 0;
            if ((Integer) bar.getClass().getMethod("getBackgroundType").invoke(bar) != ZDS_BLUE_BACKGROUND) return 0;
            int actionBarType = (Integer) bar.getClass().getMethod("getActionBarType").invoke(bar);
            String name = actionBarType == ZDS_WEB_TYPE ? "WhiteZdsActionBar.WebType" : "WhiteZdsActionBar.AppType";
            return context.getResources().getIdentifier(name, "style", context.getPackageName());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "sub-screen header style failed", failure);
            return 0;
        }
    }

    /**
     * The back and trailing buttons already made from the blue style keep its white icons; they take
     * the white header's button styles here. Only existing buttons: the getters create missing ones.
     */
    public static void restyleZdsButtons(View bar) {
        try {
            Context context = bar.getContext();
            String[][] buttons = {
                { "actionbar_btn_leading", "setLeadingButtonStyle" },
                { "actionbar_btn_trailing_1", "setTrailingButton1Style" },
                { "actionbar_btn_trailing_2", "setTrailingButton2Style" },
                { "actionbar_btn_trailing_3", "setTrailingButton3Style" },
            };
            for (String[] button : buttons) {
                View view = bar.findViewById(id(bar, button[0]));
                if (view == null) continue;
                boolean text = view instanceof TextView && !TextUtils.isEmpty(((TextView) view).getText());
                int style = context.getResources().getIdentifier(
                    text ? "ButtonLarge.Tertiary" : "ButtonLarge.TertiaryNeutral", "style", context.getPackageName());
                if (style != 0) bar.getClass().getMethod(button[1], int.class).invoke(bar, style);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "sub-screen header buttons failed", failure);
        }
    }

    // ==================== screen state ====================

    private static final class Screen implements ViewTreeObserver.OnGlobalLayoutListener,
            ViewTreeObserver.OnScrollChangedListener {
        private final ViewGroup frame;
        private final ViewGroup bar;
        private final View pager;
        private final boolean glass;
        private final boolean dark;
        private final int pillRow;
        private final int searchButtonId;
        private final int messagesListId;
        private final int contactsListId;
        private final int textColor;

        private View background;
        private View divider;
        private FrameLayout searchRow;
        private ImageView logo;
        private TextView title;
        private View searchButton;
        private View stockSearchBar;
        private ViewTreeObserver observer;
        private ValueAnimator animator;
        private float shown = -1f;
        private float target = -1f;
        private View lastPage;

        /** Page -> the view that carries its top padding (a scroller behind the header, or the page itself). */
        private final Map<View, View> padTargets = new WeakHashMap<>();
        /** Padded view -> {original top padding, applied top padding}. */
        private final Map<View, int[]> padded = new WeakHashMap<>();
        private final Map<View, Integer> kinds = new WeakHashMap<>();
        /** Overlays pinned to the page top (folders bar, Timeline tabs) -> {original top margin, page kind}. */
        private final Map<View, int[]> lifted = new WeakHashMap<>();
        /** Pull-to-refresh spinners -> page kind; moved with translationY (the layout offsets them itself). */
        private final Map<View, Integer> spinners = new WeakHashMap<>();
        private final int[] location = new int[2];

        Screen(ViewGroup frame, ViewGroup bar, View pager, boolean glass) {
            this.frame = frame;
            this.bar = bar;
            this.pager = pager;
            this.glass = glass;
            Context themed = bar.getContext();
            dark = ZaloUi.isDarkMode(themed);
            pillRow = LiquidGlassNav.dp(frame, PILL_ROW_DP);
            searchButtonId = id(frame, "action_bar_search_btn");
            messagesListId = id(frame, "recycler_view_msgList");
            contactsListId = id(frame, "recycler_contacts");
            textColor = ZaloUi.attrColor(themed, "TextColor1", dark ? 0xFFE9EAEC : 0xFF081B3A);
        }

        void install() {
            Context context = bar.getContext();
            int index = frame.indexOfChild(bar);
            background = glass ? glassBackground(context) : flatBackground(context);
            FrameLayout.LayoutParams backgroundParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.TOP);
            searchRow = searchRow(context);
            FrameLayout.LayoutParams rowParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pillRow, Gravity.TOP);
            frame.addView(background, index, backgroundParams);
            frame.addView(searchRow, index + 2, rowParams);
            bar.setBackground(null);
            frame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View attached) {
                    ViewTreeObserver current = frame.getViewTreeObserver();
                    if (observer != current && current.isAlive()) {
                        current.addOnGlobalLayoutListener(Screen.this);
                        current.addOnScrollChangedListener(Screen.this);
                        observer = current;
                    }
                    applyStatusBar();
                }

                @Override
                public void onViewDetachedFromWindow(View detached) {
                    if (observer != null && observer.isAlive()) {
                        observer.removeOnGlobalLayoutListener(Screen.this);
                        observer.removeOnScrollChangedListener(Screen.this);
                    }
                    observer = null;
                }
            });
        }

        private View flatBackground(Context context) {
            FrameLayout view = new FrameLayout(context);
            view.setBackgroundColor(surfaceColor(context, dark));
            addDivider(view, context);
            return view;
        }

        private View glassBackground(Context context) {
            LiquidGlassView view = new LiquidGlassView(context);
            view.setElevation(0f);
            view.setCornerRadius(0f);
            view.setBackdropSource(pager);
            view.setBackdropBaseColor(LiquidGlassNav.baseColor(frame, context));
            view.setDynamicBackground(true);
            LiquidGlassNav.applyLook(view, context, LiquidGlassNav.GlassConfig.fromPrefs(context), dark);
            // The whole header is not a button.
            view.setPressEffect(false);
            addDivider(view, context);
            return view;
        }

        private void addDivider(FrameLayout parent, Context context) {
            divider = new View(context);
            divider.setBackgroundColor(ZaloUi.divider(context, dark));
            parent.addView(divider, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, LiquidGlassNav.dp(frame, 1) / 2), Gravity.BOTTOM));
        }

        private FrameLayout searchRow(Context context) {
            FrameLayout row = new FrameLayout(context);
            LinearLayout pill = new LinearLayout(context);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            int side = LiquidGlassNav.dp(frame, 12);
            pill.setPadding(side, 0, side, 0);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(dark ? 0x1FFFFFFF : 0xFFF1F3F5);
            shape.setCornerRadius(LiquidGlassNav.dp(frame, PILL_HEIGHT_DP) / 2f);
            pill.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x33FFFFFF : 0x1F000000), shape, shape));
            int hint = ZaloUi.secondaryText(dark);
            Drawable icon = ZaloUi.zdsIcon(context, "search", dark);
            if (icon != null) {
                icon.setTint(hint);
                ImageView image = new ImageView(context);
                image.setImageDrawable(icon);
                int size = LiquidGlassNav.dp(frame, 20);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(size, size);
                iconParams.rightMargin = LiquidGlassNav.dp(frame, 8);
                pill.addView(image, iconParams);
            }
            TextView text = new TextView(context);
            text.setText(ZaloEnv.isVietnamese(Patch.MODERN_HEADER, context) ? "Tìm kiếm" : "Search");
            text.setTextColor(hint);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            text.setSingleLine(true);
            pill.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            pill.setOnClickListener(view -> openSearch());
            FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                LiquidGlassNav.dp(frame, PILL_HEIGHT_DP), Gravity.CENTER_VERTICAL);
            pillParams.leftMargin = side;
            pillParams.rightMargin = side;
            row.addView(pill, pillParams);
            return row;
        }

        /** Same click as Zalo's own search button: MainTabView.onClick opens global search. */
        private void openSearch() {
            View button = searchButton != null ? searchButton : bar.findViewById(searchButtonId);
            if (button != null) button.performClick();
        }

        int pagerExtra() {
            return bar.getVisibility() == View.GONE ? 0 : bar.getMeasuredHeight();
        }

        boolean wantsLightStatusBar() {
            return !dark && frame.isAttachedToWindow() && bar.getVisibility() == View.VISIBLE;
        }

        @SuppressWarnings("deprecation")
        private void applyStatusBar() {
            try {
                if (!wantsLightStatusBar()) return;
                Activity activity = ZaloEnv.activityOf(frame.getContext());
                if (activity == null || activity.getWindow() == null) return;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowInsetsController controller = activity.getWindow().getInsetsController();
                    int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
                    if (controller != null) controller.setSystemBarsAppearance(light, light);
                } else {
                    View decor = activity.getWindow().getDecorView();
                    decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                }
            } catch (RuntimeException | LinkageError failure) {
                NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "status bar update failed", failure);
            }
        }

        @Override
        public void onGlobalLayout() {
            try {
                if (searchButton == null) buildTitleRow();
                syncFrame();
                walkPages();
                update(shown < 0f);
            } catch (RuntimeException | LinkageError failure) {
                NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "layout sync failed", failure);
            }
        }

        @Override
        public void onScrollChanged() {
            try {
                update(false);
            } catch (RuntimeException | LinkageError failure) {
                NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "scroll update failed", failure);
            }
        }

        /**
         * Title row: [wordmark or tab name][search button] instead of [search button][rotating search bar],
         * once Zalo has built it. The stock bar stays in the tree, hidden, so MainTabView keeps its references.
         */
        private void buildTitleRow() {
            View button = searchButtonId == 0 ? null : bar.findViewById(searchButtonId);
            if (button == null || !(button.getParent() instanceof LinearLayout)) return;
            LinearLayout row = (LinearLayout) button.getParent();
            for (int index = 0; index < row.getChildCount(); index++) {
                View child = row.getChildAt(index);
                if (child != button && child.getClass().getName().endsWith("MainTabSearchBar")) stockSearchBar = child;
            }
            Context context = bar.getContext();
            FrameLayout titleBox = new FrameLayout(context);
            int logoId = context.getResources().getIdentifier("logo_zalo", "drawable", context.getPackageName());
            logo = new ImageView(context);
            if (logoId != 0) {
                Drawable wordmark = context.getDrawable(logoId);
                if (wordmark != null) {
                    wordmark = wordmark.mutate();
                    wordmark.setTint(ZaloUi.accentColor(dark));
                    logo.setImageDrawable(trimmed(context, wordmark, LiquidGlassNav.dp(frame, LOGO_HEIGHT_DP)));
                }
            }
            logo.setScaleType(ImageView.ScaleType.FIT_START);
            // Sized from the wordmark's aspect ratio: wrap_content measured it as a square here.
            int logoHeight = LiquidGlassNav.dp(frame, LOGO_HEIGHT_DP);
            Drawable mark = logo.getDrawable();
            int logoWidth = mark != null && mark.getIntrinsicHeight() > 0
                ? Math.round(logoHeight * mark.getIntrinsicWidth() / (float) mark.getIntrinsicHeight()) : logoHeight * 3;
            titleBox.addView(logo, new FrameLayout.LayoutParams(logoWidth, logoHeight,
                Gravity.CENTER_VERTICAL | Gravity.START));
            title = new TextView(context);
            title.setTextColor(textColor);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setVisibility(View.GONE);
            titleBox.addView(title, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.START));
            LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            boxParams.leftMargin = LiquidGlassNav.dp(frame, TITLE_SIDE_DP);
            row.removeView(button);
            row.addView(titleBox, 0, boxParams);
            row.addView(button);
            searchButton = button;
            lastPage = null;
        }

        /** Re-applied every layout pass: Zalo may reset the bar's background, the stock search bar or icon colours. */
        private void syncFrame() {
            boolean visible = bar.getVisibility() == View.VISIBLE;
            int barHeight = bar.getHeight();
            setVisibility(background, visible ? View.VISIBLE : View.GONE);
            if (!visible) setVisibility(searchRow, View.GONE);
            if (bar.getBackground() != null) bar.setBackground(null);
            if (stockSearchBar != null) setVisibility(stockSearchBar, View.GONE);
            ViewGroup.MarginLayoutParams rowParams = (ViewGroup.MarginLayoutParams) searchRow.getLayoutParams();
            if (rowParams.topMargin != barHeight) {
                rowParams.topMargin = barHeight;
                searchRow.setLayoutParams(rowParams);
            }
            float translation = visible ? -pager.getTop() : 0f;
            if (pager.getTranslationY() != translation) pager.setTranslationY(translation);
            tintIcons(bar);
            if (shown >= 0f) applyShown(shown);
        }

        private void tintIcons(View view) {
            if (view == logo) return;
            if (view instanceof ImageView) {
                ImageView image = (ImageView) view;
                ColorStateList tint = image.getImageTintList();
                if (tint == null || tint.getDefaultColor() != textColor) image.setImageTintList(ColorStateList.valueOf(textColor));
                return;
            }
            if (!(view instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) tintIcons(group.getChildAt(index));
        }

        // ==================== collapse ====================

        private void update(boolean immediate) {
            View page = currentPage();
            if (page == null) return;
            int kind = kindOf(page);
            if (page != lastPage) {
                lastPage = page;
                updateTitle(kind);
            }
            View padTarget = padTargets.get(page);
            // Folded only once the list has scrolled past the pill, so no gap opens where it was.
            boolean atTop = padTarget == null || padTarget == page || scrollOffset(padTarget) < pillRow;
            boolean visible = bar.getVisibility() == View.VISIBLE;
            float wanted = visible && showPill(kind, atTop) ? 1f : 0f;
            animateTo(wanted, immediate || shown < 0f);
        }

        private void updateTitle(int kind) {
            if (logo == null || title == null) return;
            boolean wordmark = kind == KIND_MESSAGES && logo.getDrawable() != null;
            String label = wordmark ? null : tabLabel();
            if (!wordmark && label == null && logo.getDrawable() != null) wordmark = true;
            logo.setVisibility(wordmark ? View.VISIBLE : View.GONE);
            title.setVisibility(wordmark ? View.GONE : View.VISIBLE);
            if (!wordmark) title.setText(label);
        }

        private void animateTo(float wanted, boolean immediate) {
            if (wanted == target && (animator != null || shown == wanted)) return;
            target = wanted;
            if (animator != null) animator.cancel();
            animator = null;
            if (immediate || shown < 0f) {
                applyShown(wanted);
                return;
            }
            ValueAnimator next = ValueAnimator.ofFloat(shown, wanted);
            next.setDuration(ANIMATION_MS);
            next.addUpdateListener(animation -> applyShown((Float) animation.getAnimatedValue()));
            animator = next;
            next.start();
        }

        private void applyShown(float value) {
            if (animator != null && value == target) animator = null;
            shown = value;
            int barHeight = bar.getHeight();
            ViewGroup.LayoutParams params = background.getLayoutParams();
            int height = headerHeight(barHeight, pillRow, value);
            if (params.height != height) {
                params.height = height;
                background.setLayoutParams(params);
            }
            boolean visible = bar.getVisibility() == View.VISIBLE;
            searchRow.setAlpha(value);
            searchRow.setTranslationY(-(1f - value) * pillRow / 2f);
            setVisibility(searchRow, visible && value > 0f ? View.VISIBLE : View.INVISIBLE);
            if (divider != null) divider.setAlpha(1f - value);
            liftOverlays();
            if (searchButton != null) {
                searchButton.setAlpha(1f - value);
                setVisibility(searchButton, value < 1f ? View.VISIBLE : View.INVISIBLE);
            }
        }

        // ==================== pages ====================

        /** The page the pager shows: the child whose left edge is closest to the scroll position. */
        private View currentPage() {
            if (!(pager instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) pager;
            int scroll = pager.getScrollX();
            View best = null;
            int bestDistance = Integer.MAX_VALUE;
            for (int index = 0; index < group.getChildCount(); index++) {
                View child = group.getChildAt(index);
                int distance = Math.abs(child.getLeft() - scroll);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = child;
                }
            }
            return best;
        }

        /** Pages show a loading view first, so only a found list is remembered. */
        private int kindOf(View page) {
            Integer known = kinds.get(page);
            if (known != null) return known;
            int kind = KIND_OTHER;
            if (messagesListId != 0 && page.findViewById(messagesListId) != null) kind = KIND_MESSAGES;
            else if (contactsListId != 0 && page.findViewById(contactsListId) != null) kind = KIND_CONTACTS;
            if (kind != KIND_OTHER) kinds.put(page, kind);
            return kind;
        }

        /**
         * Pads every page down by the header: a tall scroller at the page top slides behind the
         * header (top padding, clipToPadding off) and overlays pinned above it move down with the
         * header; a page with no such scroller (server-driven layouts) is padded itself.
         */
        private void walkPages() {
            if (!(pager instanceof ViewGroup) || pager.getHeight() <= 0) return;
            boolean visible = bar.getVisibility() == View.VISIBLE;
            int barHeight = bar.getHeight();
            ViewGroup group = (ViewGroup) pager;
            for (int index = 0; index < group.getChildCount(); index++) {
                View page = group.getChildAt(index);
                View previous = padTargets.get(page);
                if (!visible) {
                    if (previous != null) restore(previous);
                    padTargets.remove(page);
                    continue;
                }
                page.getLocationOnScreen(location);
                View scroller = topScroller(page, location[1], page.getHeight() / 3, 0);
                View wanted = scroller != null ? scroller : page;
                if (previous != null && previous != wanted) restore(previous);
                padTargets.put(page, wanted);
                int kind = kindOf(page);
                padTop(wanted, overlap(barHeight, pillRow, kind));
                if (scroller != null) liftSiblings(scroller, page, location[1], page.getHeight() / 3, kind);
            }
        }

        /**
         * Overlays pinned to the page top on the way from the scroller up to the page (Conversation
         * folders' bar, Timeline's tab strip) move down with the header, by top margin so the app's
         * own translation animations still apply; a pull-to-refresh spinner moves by translation.
         */
        private void liftSiblings(View scroller, View page, int pageTop, int maxHeight, int kind) {
            View node = scroller;
            for (int depth = 0; node != page && node.getParent() instanceof ViewGroup && depth < 24; depth++) {
                ViewGroup parent = (ViewGroup) node.getParent();
                for (int index = 0; index < parent.getChildCount(); index++) {
                    View child = parent.getChildAt(index);
                    if (child == node || lifted.containsKey(child) || spinners.containsKey(child)) continue;
                    if (isSwipeRefresh(parent)) {
                        spinners.put(child, kind);
                        continue;
                    }
                    if (!(parent instanceof FrameLayout) || child.getVisibility() != View.VISIBLE) continue;
                    if (!(child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) continue;
                    if (child.getHeight() <= 0 || child.getHeight() >= maxHeight) continue;
                    child.getLocationOnScreen(location);
                    if (Math.abs(location[1] - child.getTranslationY() - pageTop) > LiquidGlassNav.dp(child, 2)) continue;
                    lifted.put(child, new int[] { ((ViewGroup.MarginLayoutParams) child.getLayoutParams()).topMargin, kind });
                    if (kind == KIND_MESSAGES) pinInPlace(child);
                }
                node = parent;
            }
            liftOverlays();
        }

        /**
         * Zalo slides the Conversation folders bar up while the list scrolls (MessagesView.Q6), which
         * now hides it behind the header; it stays put instead. Its animator keeps
         * running, so the offset is undone right before every draw.
         */
        private void pinInPlace(View view) {
            view.getViewTreeObserver().addOnPreDrawListener(() -> {
                if (view.getTranslationY() != 0f) view.setTranslationY(0f);
                return true;
            });
        }

        private void liftOverlays() {
            int barHeight = bar.getHeight();
            for (Map.Entry<View, int[]> entry : lifted.entrySet()) {
                View view = entry.getKey();
                int[] state = entry.getValue();
                if (!(view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) continue;
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
                int wanted = state[0] + headerHeight(barHeight, pillRow, state[1] == KIND_OTHER ? 0f : Math.max(0f, shown));
                if (params.topMargin != wanted) {
                    params.topMargin = wanted;
                    view.setLayoutParams(params);
                }
            }
            for (Map.Entry<View, Integer> entry : spinners.entrySet()) {
                float wanted = headerHeight(barHeight, pillRow, entry.getValue() == KIND_OTHER ? 0f : Math.max(0f, shown));
                if (entry.getKey().getTranslationY() != wanted) entry.getKey().setTranslationY(wanted);
            }
        }

        private View topScroller(View view, int pageTop, int minHeight, int depth) {
            if (view.getVisibility() == View.GONE || depth > 24) return null;
            if (depth > 0 && isScroller(view)) {
                if (view.getHeight() < minHeight) return null;
                view.getLocationOnScreen(location);
                return Math.abs(location[1] - pageTop) <= LiquidGlassNav.dp(view, 2) ? view : null;
            }
            if (!(view instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = topScroller(group.getChildAt(index), pageTop, minHeight, depth + 1);
                if (found != null) return found;
            }
            return null;
        }

        /** Top padding = its own padding + overlap; ScrollView pads its child (see LiquidGlassNav.visit). */
        private void padTop(View view, int overlap) {
            View target = view instanceof ScrollView && ((ScrollView) view).getChildCount() == 1
                ? ((ScrollView) view).getChildAt(0) : view;
            int current = target.getPaddingTop();
            int[] state = padded.get(target);
            int original = state != null && current == state[1] ? state[0] : current;
            int wanted = original + overlap;
            if (state != null && current == wanted && state[1] == wanted) return;
            padded.put(target, new int[] { original, wanted });
            boolean atTop = target == view && isScroller(view) && !view.canScrollVertically(-1);
            target.setPadding(target.getPaddingLeft(), wanted, target.getPaddingRight(), target.getPaddingBottom());
            // A list keeps its first item in place when the padding grows, which reads as scrolled; put it back at the top.
            if (atTop) view.post(() -> view.scrollBy(0, -view.getHeight() * 4));
            if (target != view && view instanceof ViewGroup) ((ViewGroup) view).setClipToPadding(false);
            if (target instanceof ViewGroup) ((ViewGroup) target).setClipToPadding(false);
        }

        /** A new base padding from the app for a view this header padded: keep the header's share on top of it. */
        boolean repad(View view, int left, int top, int right, int bottom) {
            int[] state = padded.get(view);
            if (state == null || view.getPaddingTop() != state[1]) return false;
            int wanted = top + state[1] - state[0];
            padded.put(view, new int[] { top, wanted });
            if (view.getPaddingTop() != wanted || view.getPaddingLeft() != left
                    || view.getPaddingRight() != right || view.getPaddingBottom() != bottom) {
                view.setPadding(left, wanted, right, bottom);
            }
            return true;
        }

        private void restore(View view) {
            View target = view instanceof ScrollView && ((ScrollView) view).getChildCount() == 1
                ? ((ScrollView) view).getChildAt(0) : view;
            int[] state = padded.remove(target);
            if (state != null && target.getPaddingTop() == state[1]) {
                target.setPadding(target.getPaddingLeft(), state[0], target.getPaddingRight(), target.getPaddingBottom());
            }
        }

        /** Name of the selected tab from the tab bar's labels, or null. */
        private String tabLabel() {
            View tabs = frame.findViewById(id(frame, "sliding_tabs"));
            int item = currentItem();
            if (tabs == null || item < 0) return null;
            List<View> tabViews = new ArrayList<>();
            collectTabViews(tabs, tabViews, 0);
            if (item >= tabViews.size()) return null;
            tabViews.sort((left, right) -> {
                left.getLocationOnScreen(location);
                int leftX = location[0];
                right.getLocationOnScreen(location);
                return Integer.compare(leftX, location[0]);
            });
            return firstText(tabViews.get(item), id(frame, "numnotification"), 0);
        }

        private int currentItem() {
            try {
                if (currentItemGetter == null) currentItemGetter = pager.getClass().getMethod("getCurrentItem");
                return (Integer) currentItemGetter.invoke(pager);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "pager position unavailable", failure);
                return -1;
            }
        }
    }

    // ==================== helpers ====================

    private static final Map<Class<?>, Boolean> SCROLLER_CLASSES = new HashMap<>();
    private static final Map<Class<?>, Boolean> REFRESH_CLASSES = new HashMap<>();

    /** ListView/GridView, ScrollView, and (by class name) RecyclerView and NestedScrollView. */
    private static boolean isScroller(View view) {
        if (view instanceof AbsListView || view instanceof ScrollView) return true;
        return extendsAny(view, SCROLLER_CLASSES,
            "androidx.recyclerview.widget.RecyclerView", "androidx.core.widget.NestedScrollView");
    }

    /** Pull-to-refresh: its spinner is moved below the header with the overlays. */
    private static boolean isSwipeRefresh(View view) {
        return extendsAny(view, REFRESH_CLASSES, "androidx.swiperefreshlayout.widget.SwipeRefreshLayout");
    }

    /** Whether the view's class or a superclass has one of {@code names}; cached per class (main thread only). */
    private static boolean extendsAny(View view, Map<Class<?>, Boolean> cache, String... names) {
        Class<?> type = view.getClass();
        Boolean known = cache.get(type);
        if (known != null) return known;
        boolean found = false;
        for (Class<?> current = type; current != null && current != View.class && !found; current = current.getSuperclass()) {
            for (String name : names) found |= name.equals(current.getName());
        }
        cache.put(type, found);
        return found;
    }

    private static void collectTabViews(View view, List<View> out, int depth) {
        if (depth > 8) return;
        if (view.getClass().getName().endsWith("$TabMainView")) {
            out.add(view);
            return;
        }
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) collectTabViews(group.getChildAt(index), out, depth + 1);
    }

    private static String firstText(View view, int skipId, int depth) {
        if (depth > 8 || (skipId != 0 && view.getId() == skipId)) return null;
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            return text == null || text.length() == 0 ? null : text.toString();
        }
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            String text = firstText(group.getChildAt(index), skipId, depth + 1);
            if (text != null) return text;
        }
        return null;
    }

    /**
     * The drawable cropped to its opaque pixels: on Android 12+ logo_zalo is a 130dp square
     * (launch-screen variant) with the wordmark small in the middle.
     */
    static Drawable trimmed(Context context, Drawable source, int height) {
        int intrinsicWidth = source.getIntrinsicWidth();
        int intrinsicHeight = source.getIntrinsicHeight();
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) return source;
        // Render large enough that the cropped wordmark is still at least `height` tall.
        float scale = Math.max(1f, height * 4f / intrinsicHeight);
        int width = Math.round(intrinsicWidth * scale);
        int tall = Math.round(intrinsicHeight * scale);
        Bitmap bitmap = Bitmap.createBitmap(width, tall, Bitmap.Config.ARGB_8888);
        source.setBounds(0, 0, width, tall);
        source.draw(new Canvas(bitmap));
        int left = width, top = tall, right = -1, bottom = -1;
        int[] row = new int[width];
        for (int y = 0; y < tall; y++) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                if ((row[x] >>> 24) < 16) continue;
                if (x < left) left = x;
                if (x > right) right = x;
                if (y < top) top = y;
                bottom = y;
            }
        }
        if (right < left || bottom < top) return source;
        Bitmap cropped = Bitmap.createBitmap(bitmap, left, top, right - left + 1, bottom - top + 1);
        return new BitmapDrawable(context.getResources(), cropped);
    }

    /** View.computeVerticalScrollOffset (protected; RecyclerView's estimate near the top is exact). */
    private static int scrollOffset(View view) {
        if (!scrollOffsetFailed) {
            try {
                if (scrollOffsetGetter == null) {
                    Method method = View.class.getDeclaredMethod("computeVerticalScrollOffset");
                    method.setAccessible(true);
                    scrollOffsetGetter = method;
                }
                return (Integer) scrollOffsetGetter.invoke(view);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                scrollOffsetFailed = true;
                NezumiLog.swallowedOnce(Patch.MODERN_HEADER, TAG, "scroll offset unavailable, folding at any scroll", failure);
            }
        }
        return view.canScrollVertically(-1) ? Integer.MAX_VALUE : 0;
    }

    private static int surfaceColor(Context context, boolean dark) {
        return ZaloUi.attrColor(context, "PrimaryBackgroundColor", dark ? 0xFF121212 : 0xFFFFFFFF) | 0xFF000000;
    }

    private static void setVisibility(View view, int visibility) {
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
    }

    private static View directChild(ViewGroup parent, int childId) {
        if (childId == 0) return null;
        for (int index = 0; index < parent.getChildCount(); index++) {
            View child = parent.getChildAt(index);
            if (child.getId() == childId) return child;
        }
        return null;
    }

    private static int id(View view, String name) {
        Context context = view.getContext();
        return context.getResources().getIdentifier(name, "id", context.getPackageName());
    }
}
