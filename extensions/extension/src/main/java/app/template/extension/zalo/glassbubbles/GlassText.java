package app.template.extension.zalo.glassbubbles;

import android.graphics.Paint;
import android.text.Layout;
import android.text.TextPaint;
import android.view.View;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Keeps secondary text readable on the glass. The paints a row draws its content with are found by
 * field type; each one that is too faint is moved towards the primary colour and remembered with its
 * stock colour, so it can be given back (most of them are shared by every row). A colour Zalo sets
 * later is taken as the new stock. Main thread only.
 */
final class GlassText {
    private GlassText() { }

    private static final String CHAT_ROW = "com.zing.zalo.ui.chat.chatrow.ChatRow";

    /**
     * Paints that draw on their own coloured surface, not on the bubble (26.12.01 names): SIM badge,
     * group call button, file thumbnail overlays, contact card header, thumbnail badges.
     */
    private static final Map<String, String[]> OWN_SURFACE = new HashMap<>();

    static {
        OWN_SURFACE.put("ChatRowCallTime", new String[] { "S7" });
        OWN_SURFACE.put("ChatRowGroupCall", new String[] { "x7" });
        OWN_SURFACE.put("ChatRowFile", new String[] { "C8", "D8", "E8", "F8", "G8" });
        OWN_SURFACE.put("ChatRowRecommendContact", new String[] { "J9", "K9" });
        OWN_SURFACE.put("ChatRowRecommendLinkMp3", new String[] { "p9" });
        OWN_SURFACE.put("ChatRowVideo", new String[] { "n8" });
        OWN_SURFACE.put("ChatRowVideoInline", new String[] { "H8" });
        OWN_SURFACE.put("ChatRowVideoMask", new String[] { "I8", "J8", "G8" });
    }

    /** What was changed on a paint: the stock value and the one this class gave it. */
    private static final class Saved {
        boolean color;
        int stockColor;
        int givenColor;
        boolean link;
        int stockLink;
        int givenLink;
    }

    private static final WeakHashMap<Paint, Saved> SAVED = new WeakHashMap<>();

    /** The paint and layout fields of one row class, below ChatRow. */
    private static final class Fields {
        final List<Field> text = new ArrayList<>();
        final List<Field> excluded = new ArrayList<>();
        /** ChatRow's own: the reply card's title and line, and the footer line under the content. */
        final List<Field> quote = new ArrayList<>();
        final List<Field> footer = new ArrayList<>();
    }

    private static final Map<Class<?>, Fields> FIELDS = new HashMap<>();

    /** Adjusts the content paints of {@code row} for text on {@code background}. */
    static void apply(View row, int background, int primary) {
        Fields fields = fields(row.getClass());
        List<Paint> excluded = new ArrayList<>(fields.excluded.size());
        for (Field field : fields.excluded) {
            Paint paint = paint(value(field, row));
            if (paint != null) excluded.add(paint);
        }
        for (Field field : fields.text) tint(paint(value(field, row)), background, primary, excluded);
        for (Field field : fields.footer) tint(paint(value(field, row)), background, primary, excluded);
    }

    /** Adjusts the paints of the reply card above the bubble. */
    static void applyQuote(View row, int background, int primary) {
        for (Field field : fields(row.getClass()).quote) tint(paint(value(field, row)), background, primary, null);
    }

    static void restoreQuote(View row) {
        if (SAVED.isEmpty()) return;
        for (Field field : fields(row.getClass()).quote) restore(paint(value(field, row)));
    }

    /** Gives the content paints of a row that is not drawn as glass their stock colours. */
    static void restore(View row) {
        if (SAVED.isEmpty()) return;
        Fields fields = fields(row.getClass());
        for (Field field : fields.text) restore(paint(value(field, row)));
        for (Field field : fields.footer) restore(paint(value(field, row)));
    }

    static void restoreAll() {
        for (Paint paint : new ArrayList<>(SAVED.keySet())) restore(paint);
    }

    static void tint(Paint paint, int background, int primary) {
        tint(paint, background, primary, null);
    }

    private static void tint(Paint paint, int background, int primary, List<Paint> excluded) {
        if (paint == null) return;
        if (excluded != null) {
            for (Paint other : excluded) {
                if (other == paint) return;
            }
        }
        Saved saved = SAVED.get(paint);
        int current = paint.getColor();
        int stock = saved != null && saved.color && current == saved.givenColor ? saved.stockColor : current;
        int wanted = BubbleContrast.adjust(stock, background, primary);
        if (wanted != current) paint.setColor(wanted);
        if (wanted != stock) {
            if (saved == null) saved = new Saved();
            saved.color = true;
            saved.stockColor = stock;
            saved.givenColor = wanted;
            SAVED.put(paint, saved);
        } else if (saved != null) {
            saved.color = false;
        }
        if (!(paint instanceof TextPaint)) return;
        TextPaint text = (TextPaint) paint;
        int link = text.linkColor;
        if (link == 0) return;
        int stockLink = saved != null && saved.link && link == saved.givenLink ? saved.stockLink : link;
        int wantedLink = BubbleContrast.adjust(stockLink, background, primary);
        text.linkColor = wantedLink;
        if (wantedLink != stockLink) {
            if (saved == null) saved = new Saved();
            saved.link = true;
            saved.stockLink = stockLink;
            saved.givenLink = wantedLink;
            SAVED.put(paint, saved);
        } else if (saved != null) {
            saved.link = false;
        }
    }

    static void restore(Paint paint) {
        if (paint == null) return;
        Saved saved = SAVED.remove(paint);
        if (saved == null) return;
        if (saved.color && paint.getColor() == saved.givenColor) paint.setColor(saved.stockColor);
        if (saved.link && paint instanceof TextPaint && ((TextPaint) paint).linkColor == saved.givenLink) {
            ((TextPaint) paint).linkColor = saved.stockLink;
        }
    }

    private static Paint paint(Object value) {
        if (value instanceof Layout) return ((Layout) value).getPaint();
        return value instanceof Paint ? (Paint) value : null;
    }

    private static Object value(Field field, View row) {
        try {
            return field.get(row);
        } catch (IllegalAccessException failure) {
            return null;
        }
    }

    private static Fields fields(Class<?> rowClass) {
        Fields fields = FIELDS.get(rowClass);
        if (fields != null) return fields;
        fields = new Fields();
        Class<?> type = rowClass;
        for (; type != null && type != View.class && !CHAT_ROW.equals(type.getName()); type = type.getSuperclass()) {
            String[] excluded = OWN_SURFACE.get(type.getSimpleName());
            for (Field field : type.getDeclaredFields()) {
                Class<?> kind = field.getType();
                if (!TextPaint.class.isAssignableFrom(kind) && !Layout.class.isAssignableFrom(kind)) continue;
                field.setAccessible(true);
                if (contains(excluded, field.getName())) fields.excluded.add(field);
                else fields.text.add(field);
            }
        }
        if (type != null && CHAT_ROW.equals(type.getName())) {
            add(fields.quote, type, "Y4");
            add(fields.quote, type, "c5");
            add(fields.footer, type, "L4");
        }
        FIELDS.put(rowClass, fields);
        return fields;
    }

    private static boolean contains(String[] names, String name) {
        if (names == null) return false;
        for (String candidate : names) {
            if (candidate.equals(name)) return true;
        }
        return false;
    }

    private static void add(List<Field> list, Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            list.add(field);
        } catch (NoSuchFieldException ignored) {
            // A row without this part keeps its stock colours.
        }
    }
}
