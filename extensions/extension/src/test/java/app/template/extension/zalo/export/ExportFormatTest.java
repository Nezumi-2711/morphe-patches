package app.template.extension.zalo.export;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.TimeZone;

public class ExportFormatTest {
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    private static final TimeZone HCM = TimeZone.getTimeZone("Asia/Ho_Chi_Minh");
    /** 2026-12-10 03:04:05 UTC. */
    private static final long TIME = 1_796_871_845_000L;

    private static ExportFormat.Entry entry(int type, String text) {
        ExportFormat.Entry entry = new ExportFormat.Entry();
        entry.type = type;
        entry.text = text;
        entry.timeMillis = TIME;
        entry.senderUid = "123";
        entry.senderName = "An";
        return entry;
    }

    @Test
    public void textLineHasTimestampSenderAndText() {
        assertEquals("[2026-12-10 03:04] An: xin chào\n", ExportFormat.line(entry(0, "xin chào"), true, UTC));
    }

    @Test
    public void systemNoticeIsLabelled() {
        assertEquals("[2026-12-10 03:04] An: [Thông báo] Cuộc gọi nhóm đã kết thúc\n",
            ExportFormat.line(entry(20, "Cuộc gọi nhóm đã kết thúc"), true, UTC));
    }

    @Test
    public void timestampUsesTheGivenTimeZone() {
        assertEquals("[2026-12-10 10:04] An: hi\n", ExportFormat.line(entry(0, "hi"), false, HCM));
    }

    @Test
    public void ownMessagesAreYouOrBan() {
        ExportFormat.Entry mine = entry(0, "a");
        mine.mine = true;
        assertEquals("Bạn", ExportFormat.sender(mine, true));
        assertEquals("You", ExportFormat.sender(mine, false));
    }

    @Test
    public void unknownSenderFallsBackToUid() {
        ExportFormat.Entry unknown = entry(0, "a");
        unknown.senderName = "  ";
        assertEquals("uid:123", ExportFormat.sender(unknown, true));
        unknown.senderUid = null;
        assertEquals("uid:?", ExportFormat.sender(unknown, true));
    }

    @Test
    public void multiLineTextIsIndented() {
        assertEquals("[2026-12-10 03:04] An: a\n    b\n    c\n", ExportFormat.line(entry(0, "a\r\nb\nc"), true, UTC));
    }

    @Test
    public void mediaBecomesPlaceholders() {
        assertEquals("[Ảnh]", ExportFormat.content(entry(ExportFormat.PHOTO, "Hình ảnh"), true));
        assertEquals("[Photo] sunset", withTitle(entry(ExportFormat.PHOTO, ""), "sunset", false));
        assertEquals("[Sticker]", ExportFormat.content(entry(ExportFormat.STICKER, "x"), true));
        assertEquals("[Tin nhắn thoại]", ExportFormat.content(entry(ExportFormat.VOICE, ""), true));
        assertEquals("[Video]", ExportFormat.content(entry(ExportFormat.VIDEO, ""), false));
        assertEquals("[GIF]", ExportFormat.content(entry(ExportFormat.GIF, ""), true));
        assertEquals("[Location]", ExportFormat.content(entry(ExportFormat.LOCATION, ""), false));
    }

    private static String withTitle(ExportFormat.Entry entry, String title, boolean vi) {
        entry.title = title;
        return ExportFormat.content(entry, vi);
    }

    @Test
    public void fileShowsItsName() {
        ExportFormat.Entry file = entry(ExportFormat.FILE, "File report.pdf");
        file.title = "report.pdf";
        assertEquals("[File: report.pdf]", ExportFormat.content(file, true));
        file.folder = true;
        assertEquals("[Thư mục: report.pdf]", ExportFormat.content(file, true));
        assertEquals("[Folder: report.pdf]", ExportFormat.content(file, false));
    }

    @Test
    public void linkShowsUrlAndTitle() {
        ExportFormat.Entry link = entry(ExportFormat.RECOMMENDED, "https://example.com/a");
        link.action = "recommened.link";
        assertEquals("https://example.com/a", ExportFormat.content(link, true));
        link.title = "Example";
        assertEquals("Example (https://example.com/a)", ExportFormat.content(link, true));
        link.href = "https://example.com/b";
        assertEquals("Example (https://example.com/b)", ExportFormat.content(link, true));
    }

    @Test
    public void recommendedActionsAreToldApart() {
        ExportFormat.Entry card = entry(ExportFormat.RECOMMENDED, "");
        card.action = "recommened.user";
        card.title = "Bình";
        assertEquals("[Danh thiếp] Bình", ExportFormat.content(card, true));
        card.action = "recommened.misscall";
        assertEquals("[Missed call]", ExportFormat.content(card, false));
        card.action = "recommened.calltime";
        assertEquals("[Cuộc gọi]", ExportFormat.content(card, true));
        card.action = "recommened.other";
        card.title = "";
        assertEquals("[Tin nhắn loại 12]", ExportFormat.content(card, true));
    }

    @Test
    public void replyGetsQuotePrefix() {
        ExportFormat.Entry reply = entry(0, "ok");
        reply.quote = "gặp\nlúc 5h \"nhé\"";
        assertEquals("↪ \"gặp lúc 5h 'nhé'\" ok", ExportFormat.content(reply, true));
    }

    @Test
    public void longQuoteIsCut() {
        ExportFormat.Entry reply = entry(0, "ok");
        StringBuilder quote = new StringBuilder();
        for (int index = 0; index < 100; index++) quote.append('x');
        reply.quote = quote.toString();
        String content = ExportFormat.content(reply, true);
        assertTrue(content.startsWith("↪ \"" + quote.substring(0, 80) + "…\" "));
    }

    @Test
    public void recalledMessages() {
        assertEquals("[Đã thu hồi]", ExportFormat.content(entry(ExportFormat.RECALLED, "x"), true));
        ExportFormat.Entry kept = entry(0, "bí mật");
        kept.recalledKept = true;
        assertEquals("[Đã thu hồi] bí mật", ExportFormat.content(kept, true));
        assertEquals("[Recalled] bí mật", ExportFormat.content(kept, false));
    }

    @Test
    public void unknownTypeKeepsItsNumberAndText() {
        assertEquals("[Tin nhắn loại 99]", ExportFormat.content(entry(99, ""), true));
        assertEquals("[Message type 99] hello", ExportFormat.content(entry(99, "hello"), false));
    }

    @Test
    public void headerListsNameTypeTimeCountAndNote() {
        String vi = ExportFormat.header("Nhóm A", true, TIME, 42, true, UTC);
        assertTrue(vi.contains("Cuộc trò chuyện: Nhóm A\n"));
        assertTrue(vi.contains("Loại: Nhóm\n"));
        assertTrue(vi.contains("Thời gian xuất: 2026-12-10 03:04 (UTC)\n"));
        assertTrue(vi.contains("Số tin nhắn: 42\n"));
        assertTrue(vi.contains("Chỉ gồm tin nhắn đã đồng bộ trên thiết bị này"));
        String en = ExportFormat.header("An", false, TIME, -1, false, UTC);
        assertTrue(en.contains("Type: 1-1\n"));
        assertTrue(en.contains("Messages: ?\n"));
        assertTrue(en.contains("Only messages synced to this device are included"));
    }

    @Test
    public void fileNameHasChatNameAndLocalTimestamp() {
        assertEquals("Zalo_An_20261210-0304.txt", ExportFormat.fileName("An", TIME, UTC));
        assertEquals("Zalo_An_20261210-1004.txt", ExportFormat.fileName("An", TIME, HCM));
    }

    @Test
    public void sanitizeRemovesPathAndReservedCharacters() {
        assertEquals("a_b_c", ExportFormat.sanitize("a/b\\c"));
        assertEquals("Nhóm_học_tập", ExportFormat.sanitize("  Nhóm   học tập "));
        assertEquals("chat", ExportFormat.sanitize("???"));
        assertEquals("chat", ExportFormat.sanitize(null));
        assertEquals("chat", ExportFormat.sanitize("..."));
        assertFalse(ExportFormat.sanitize("a:b*c?d\"e<f>g|h\ni").matches(".*[:*?\"<>|\n].*"));
    }

    @Test
    public void sanitizeLimitsLengthWithoutSplittingEmoji() {
        StringBuilder name = new StringBuilder();
        for (int index = 0; index < 100; index++) name.append("😀");
        String result = ExportFormat.sanitize(name.toString());
        assertEquals(60, result.codePointCount(0, result.length()));
        assertTrue(Character.isHighSurrogate(result.charAt(0)) && Character.isLowSurrogate(result.charAt(1)));
    }
}
