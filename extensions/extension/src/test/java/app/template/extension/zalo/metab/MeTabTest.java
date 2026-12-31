package app.template.extension.zalo.metab;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** The layout below is the Me tab body of Zalo 26.12.01, cut down to the nodes the search looks at. */
public class MeTabTest {
    static final class Rect { int left, top, right, bottom; }
    static final class Click { boolean mClickable = true; String mData; }
    static final class Span { String text; }
    static final class Button {
        final String a, f;
        Button(String data, String title) { a = data; f = title; }
    }
    static final class Node {
        Rect mBound = new Rect();
        int mVisibility;
        Click mClick;
        Span[] mParagraph;
        Node[] mChildren;
    }

    private static Node node(int left, int top, int right, int bottom, Node... children) {
        Node node = new Node();
        node.mBound.left = left;
        node.mBound.top = top;
        node.mBound.right = right;
        node.mBound.bottom = bottom;
        node.mChildren = children;
        return node;
    }

    private static Node text(String text, int left, int top, int right, int bottom) {
        Node node = node(left, top, right, bottom);
        node.mParagraph = new Span[] {new Span()};
        node.mParagraph[0].text = text;
        return node;
    }

    /** A row: icon, text column, and two hidden badges, closed by a 1px divider. */
    private static Node row(String title, int top) {
        Node column = node(210, top + 60, 1380, top + 230,
            node(210, top + 60, 1380, top + 144, text(title, 210, top + 60, 970, top + 144)),
            node(210, top + 163, 1380, top + 230));
        Node content = node(0, top, 1440, top + 290, node(60, top + 100, 150, top + 190), column, node(0, 0, 0, 0), node(0, 0, 0, 0));
        return node(0, top, 1440, top + 291, content, node(210, top + 290, 1650, top + 291));
    }

    private static Node body(Node... rows) {
        return node(0, 0, 1440, 1642, node(0, 0, 1440, 1642, node(0, 0, 1440, 1642, rows)));
    }

    private static void assertRow(Node root, Node list, int index) throws Exception {
        List<Object> path = new ArrayList<>();
        assertEquals(index, MeTab.findZStyleRow(root, path));
        assertSame(list, path.get(path.size() - 1));
    }

    @Test
    public void textGivesTheWholeRow() throws Exception {
        Node root = body(row("zStyle – Nổi bật trên Zalo", 0), node(0, 291, 1440, 321), row("My Documents", 321));
        assertRow(root, root.mChildren[0].mChildren[0], 0);
    }

    @Test
    public void linkInsideTheRowGivesTheWholeRow() throws Exception {
        Node style = row("Trang trí", 291);
        Click click = new Click();
        click.mData = "https://zalo.me/s/zstyle/fitting-room";
        style.mChildren[0].mChildren[1].mClick = click;
        Node root = body(row("My Documents", 0), style);
        assertRow(root, root.mChildren[0].mChildren[0], 1);
    }

    @Test
    public void rowInsideAGroupLeavesTheGroup() throws Exception {
        Node group = node(0, 0, 1440, 582, row("My Documents", 0), row("zStyle", 291));
        assertRow(body(group, row("QR", 600)), group, 1);
    }

    @Test
    public void noRowWithoutZStyle() throws Exception {
        assertEquals(-1, MeTab.findZStyleRow(body(row("My Documents", 0)), new ArrayList<>()));
    }

    @Test
    public void zStyleButtonIsFoundByLinkOrTitle() throws Exception {
        assertTrue(MeTab.isZStyleButton(new Button("{\"url\":\"https:\\/\\/zalo.me\\/s\\/zstyle\\/fitting-room\"}", "Trang trí")));
        assertTrue(MeTab.isZStyleButton(new Button("", "Cài zStyle")));
        assertFalse(MeTab.isZStyleButton(new Button("{\"user_id\":1}", "Ảnh của tôi")));
        assertFalse(MeTab.isZStyleButton(new Button(null, null)));
    }
}
