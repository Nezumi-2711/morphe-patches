package app.template.extension.zalo.export;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Text layout of an exported chat: file name, header, one line per message and the placeholders for
 * non-text messages. Android-free so it is unit tested on the JVM; {@link ExportMessages} fills {@link Entry}
 * from Zalo's message objects.
 */
final class ExportFormat {
    private ExportFormat() { }

    // vv3.p, Zalo's content type (r9g's message-type table and vv3's own checks); 0 is a plain text message.
    static final int TEXT = 0;
    static final int DOODLE = 2;
    static final int PHOTO = 3;
    static final int PHOTO_ALT = 4;
    static final int VOICE = 6;
    static final int STICKER = 10;
    /** "chat.recommended": links, contact cards and call records, told apart by {@link Entry#action}. */
    static final int RECOMMENDED = 12;
    static final int LIST_ACTION = 15;
    static final int LOCATION = 18;
    static final int VIDEO = 19;
    /** System / info notice (group changes, call ended, ...): {@code vv3.a4()}. */
    static final int SYSTEM = 20;
    static final int ECARD = 21;
    static final int FILE = 22;
    static final int GIF = 23;
    static final int WEB_CONTENT = 24;
    static final int LIVE_VIDEO = 25;
    static final int POLL = 26;
    static final int VIDEO_MEMO = 28;
    static final int THEME = 29;
    static final int PHOTO_GROUP = 31;
    static final int LIVE_LOCATION = 32;
    /** Recalled (deleted for everyone) message whose content is gone. */
    static final int RECALLED = 36;
    static final int MESSAGE_UPDATE = 44;
    static final int DECRYPT_FAILED_A = 51;
    static final int DECRYPT_FAILED_B = 52;
    static final int WEB_CONTENT_V2 = 53;

    private static final int QUOTE_LIMIT = 80;
    private static final int FILE_NAME_LIMIT = 60;
    private static final String CONTINUATION = "    ";

    /** One message, as read from Zalo. Null strings are treated as empty. */
    static final class Entry {
        int type;
        long timeMillis;
        boolean mine;
        String senderUid;
        /** Resolved display name of the sender, or null when unknown. */
        String senderName;
        /** Message text ({@code vv3.f}); for non-text messages Zalo's own localized summary. */
        String text;
        /** Content title (caption, file name, card title). */
        String title;
        String href;
        /** Action of a "recommended" message, for example {@code recommened.link}. */
        String action;
        boolean folder;
        /** Text of the quoted message when this one is a reply, else null. */
        String quote;
        /** Recalled by the other side but kept on this device. */
        boolean recalledKept;
    }

    static String sender(Entry entry, boolean vi) {
        if (entry.mine) return vi ? "Bạn" : "You";
        String name = clean(entry.senderName);
        if (!name.isEmpty()) return name;
        String uid = clean(entry.senderUid);
        return "uid:" + (uid.isEmpty() ? "?" : uid);
    }

    /** The content part of a line: text, or a placeholder; reply and recall prefixes included. */
    static String content(Entry entry, boolean vi) {
        String body = body(entry, vi);
        if (entry.recalledKept) body = (vi ? "[Đã thu hồi] " : "[Recalled] ") + body;
        String quote = quote(entry.quote);
        if (!quote.isEmpty()) body = "↪ \"" + quote + "\" " + body;
        return body;
    }

    private static String body(Entry entry, boolean vi) {
        String text = clean(entry.text);
        String title = clean(entry.title);
        switch (entry.type) {
            case TEXT:
                return text;
            case PHOTO:
            case PHOTO_ALT:
            case PHOTO_GROUP:
                return withNote(vi ? "[Ảnh]" : "[Photo]", title);
            case DOODLE:
                return vi ? "[Hình vẽ]" : "[Doodle]";
            case VOICE:
                return vi ? "[Tin nhắn thoại]" : "[Voice message]";
            case STICKER:
                return "[Sticker]";
            case GIF:
                return "[GIF]";
            case VIDEO:
            case VIDEO_MEMO:
                return withNote("[Video]", title);
            case LIVE_VIDEO:
                return vi ? "[Video trực tiếp]" : "[Live video]";
            case FILE:
                return (entry.folder ? (vi ? "[Thư mục: " : "[Folder: ") : "[File: ") + (title.isEmpty() ? "?" : title) + "]";
            case LOCATION:
                return withNote(vi ? "[Vị trí]" : "[Location]", title);
            case LIVE_LOCATION:
                return vi ? "[Vị trí trực tiếp]" : "[Live location]";
            case ECARD:
                return withNote(vi ? "[Thiệp]" : "[Card]", text);
            case POLL:
                return withNote(vi ? "[Bình chọn]" : "[Poll]", title);
            case WEB_CONTENT:
            case WEB_CONTENT_V2:
            case LIST_ACTION:
                return withNote(vi ? "[Nội dung đặc biệt]" : "[Rich message]", title.isEmpty() ? text : title);
            case THEME:
                return vi ? "[Đổi chủ đề trò chuyện]" : "[Chat theme changed]";
            case SYSTEM:
                return withNote(vi ? "[Thông báo]" : "[Notice]", text);
            case RECALLED:
                return vi ? "[Đã thu hồi]" : "[Recalled]";
            case DECRYPT_FAILED_A:
            case DECRYPT_FAILED_B:
                return vi ? "[Không đọc được tin nhắn]" : "[Unreadable message]";
            case RECOMMENDED:
                return recommended(entry, vi, text, title);
            default:
                String label = vi ? "[Tin nhắn loại " + entry.type + "]" : "[Message type " + entry.type + "]";
                return withNote(label, text);
        }
    }

    private static String recommended(Entry entry, boolean vi, String text, String title) {
        String action = clean(entry.action);
        switch (action) {
            case "recommened.link": {
                String url = clean(entry.href);
                if (url.isEmpty()) url = text;
                if (url.isEmpty()) return title.isEmpty() ? (vi ? "[Liên kết]" : "[Link]") : title;
                return title.isEmpty() || title.equals(url) ? url : title + " (" + url + ")";
            }
            case "recommened.user":
            case "recommened.vip":
                return withNote(vi ? "[Danh thiếp]" : "[Contact card]", title);
            case "recommened.misscall":
                return vi ? "[Cuộc gọi nhỡ]" : "[Missed call]";
            case "recommened.calltime":
                return vi ? "[Cuộc gọi]" : "[Call]";
            case "recommened.groupcall":
                return vi ? "[Cuộc gọi nhóm]" : "[Group call]";
            default:
                return withNote(vi ? "[Tin nhắn loại " + RECOMMENDED + "]" : "[Message type " + RECOMMENDED + "]",
                    title.isEmpty() ? text : title);
        }
    }

    private static String withNote(String label, String note) {
        return note.isEmpty() ? label : label + " " + note;
    }

    /** One line: {@code [yyyy-MM-dd HH:mm] Name: content}; extra lines of a multi-line message are indented. */
    static String line(Entry entry, boolean vi, TimeZone zone) {
        SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        stamp.setTimeZone(zone);
        return line(entry, vi, stamp);
    }

    static String line(Entry entry, boolean vi, SimpleDateFormat stamp) {
        String content = content(entry, vi).replace("\r\n", "\n").replace('\r', '\n');
        content = content.replace("\n", "\n" + CONTINUATION);
        return "[" + stamp.format(new Date(entry.timeMillis)) + "] " + sender(entry, vi) + ": " + content + "\n";
    }

    static SimpleDateFormat stampFormat(TimeZone zone) {
        SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        stamp.setTimeZone(zone);
        return stamp;
    }

    /** @param count messages stored for the chat on this device, or a negative number when unknown */
    static String header(String chatName, boolean group, long exportTimeMillis, long count, boolean vi, TimeZone zone) {
        SimpleDateFormat stamp = stampFormat(zone);
        String when = stamp.format(new Date(exportTimeMillis)) + " (" + zone.getID() + ")";
        String total = count < 0 ? "?" : String.valueOf(count);
        StringBuilder out = new StringBuilder();
        if (vi) {
            out.append("Lịch sử chat Zalo\n");
            out.append("Cuộc trò chuyện: ").append(clean(chatName)).append('\n');
            out.append("Loại: ").append(group ? "Nhóm" : "1-1").append('\n');
            out.append("Thời gian xuất: ").append(when).append('\n');
            out.append("Số tin nhắn: ").append(total).append('\n');
            out.append("Lưu ý: Chỉ gồm tin nhắn đã đồng bộ trên thiết bị này\n");
        } else {
            out.append("Zalo chat history\n");
            out.append("Chat: ").append(clean(chatName)).append('\n');
            out.append("Type: ").append(group ? "Group" : "1-1").append('\n');
            out.append("Exported: ").append(when).append('\n');
            out.append("Messages: ").append(total).append('\n');
            out.append("Note: Only messages synced to this device are included\n");
        }
        out.append("----------------------------------------\n");
        return out.toString();
    }

    static String footer(long exported, boolean vi) {
        return "----------------------------------------\n"
            + (vi ? "Đã xuất " + exported + " tin nhắn\n" : "Exported " + exported + " messages\n");
    }

    /** {@code Zalo_<chat name>_<yyyyMMdd-HHmm>.txt}. */
    static String fileName(String chatName, long timeMillis, TimeZone zone) {
        SimpleDateFormat stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US);
        stamp.setTimeZone(zone);
        return "Zalo_" + sanitize(chatName) + "_" + stamp.format(new Date(timeMillis)) + ".txt";
    }

    /** A chat name made safe for a file name: no path or reserved characters, control characters or edge dots. */
    static String sanitize(String name) {
        String value = clean(name);
        StringBuilder out = new StringBuilder();
        int count = 0;
        boolean space = false;
        for (int index = 0; index < value.length() && count < FILE_NAME_LIMIT; ) {
            int point = value.codePointAt(index);
            index += Character.charCount(point);
            boolean blank = Character.isWhitespace(point) || Character.isISOControl(point);
            if (blank) {
                space = true;
                continue;
            }
            if (space && out.length() > 0) {
                out.append('_');
                count++;
            }
            space = false;
            boolean reserved = "\\/:*?\"<>|".indexOf(point) >= 0 || Character.isISOControl(point);
            out.appendCodePoint(reserved ? '_' : point);
            count++;
        }
        String result = out.toString();
        while (result.startsWith(".") || result.startsWith("_")) result = result.substring(1);
        while (result.endsWith(".") || result.endsWith("_")) result = result.substring(0, result.length() - 1);
        return result.isEmpty() ? "chat" : result;
    }

    private static String quote(String quote) {
        String value = clean(quote).replace('\n', ' ').replace('\r', ' ').replace("\"", "'");
        if (value.codePointCount(0, value.length()) > QUOTE_LIMIT) {
            value = value.substring(0, value.offsetByCodePoints(0, QUOTE_LIMIT)) + "…";
        }
        return value;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
