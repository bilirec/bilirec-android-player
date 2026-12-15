package io.github.bilirec.localplayer;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/** Converts one Bilirec segment to the BililiveRecorder-compatible XML format. */
final class DanmakuXml {
    private static final int MAX_LINE_LENGTH = 1024 * 1024;
    private static final Pattern POSITIVE_ID = Pattern.compile("[1-9][0-9]*");

    static final class Result {
        long events;
        long skipped;
    }

    private DanmakuXml() {}

    static Result convert(Reader source, Writer target) throws IOException {
        Result result = new Result();
        JSONObject metadata = null;
        JSONObject fields;
        LineReader input = new LineReader(source);
        String line;
        while ((line = input.read()) != null) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
            if (line.isEmpty()) continue;
            try {
                fields = new JSONObject(line);
            } catch (JSONException invalid) {
                result.skipped++;
                continue;
            }
            String type = text(fields, "type");
            if ("meta".equals(type)) {
                if (result.events == 0 && metadata == null) metadata = fields;
                continue;
            }
            double seconds = fields.optDouble("ts", -1);
            if (!Double.isFinite(seconds) || seconds < 0 || seconds >= Long.MAX_VALUE / 1000.0) {
                result.skipped++;
                continue;
            }
            String time = BigDecimal.valueOf(seconds).stripTrailingZeros().toPlainString();
            String row = event(fields, type, time, result.events + 1);
            if (row == null) {
                result.skipped++;
                continue;
            }
            if (result.events == 0) header(target, metadata == null ? new JSONObject() : metadata);
            target.write(row);
            result.events++;
        }
        if (result.events > 0) target.write("</i>\n");
        return result;
    }

    private static void header(Writer output, JSONObject meta) throws IOException {
        output.write("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<i>\n"
                + "<chatserver>chat.bilibili.com</chatserver>\n<chatid>0</chatid>\n"
                + "<mission>0</mission>\n<maxlimit>1000</maxlimit>\n<state>0</state>\n"
                + "<real_name>0</real_name>\n<source>0</source>\n"
                + "<BililiveRecorder version=\"Bilirec Player 1.1\"/>\n");
        StringBuilder info = new StringBuilder("<BililiveRecorderRecordInfo");
        attribute(info, "roomid", idOrZero(meta, "room_id"));
        attribute(info, "shortid", idOrZero(meta, "short_id"));
        attribute(info, "name", text(meta, "name"));
        attribute(info, "title", text(meta, "title"));
        attribute(info, "start_time", text(meta, "start_time"));
        output.write(info.append("/>\n").toString());
    }

    private static String event(JSONObject row, String type, String time, long index) {
        if (!("danmaku".equals(type) || "super_chat".equals(type)
                || "gift".equals(type) || "guard".equals(type))) return null;
        JSONObject info = row.optJSONObject("user_info");
        String user = firstText(row, "user", "uname", "username");
        if (user.isEmpty()) user = text(info, "uname");
        String uid = id(row, "uid");
        if (uid.isEmpty()) uid = id(row, "user_id");
        if (uid.isEmpty() && (text(info, "uname").isEmpty() || user.equals(text(info, "uname")))) {
            uid = id(info, "uid");
        }
        if (uid.isEmpty()) uid = "0";

        if ("danmaku".equals(type)) {
            String message = text(row, "text");
            if (message.isEmpty() && !text(row, "emoticon_url").isEmpty()) message = "[emoji]";
            if (message.isEmpty()) return null;
            int mode = row.optInt("mode", 1);
            if (mode != 4 && mode != 5 && mode != 6) mode = 1;
            int size = row.optInt("font_size", 25);
            if (size < 1 || size > Short.MAX_VALUE) size = 25;
            StringBuilder tag = new StringBuilder("<d");
            attribute(tag, "p", time + "," + mode + "," + size + "," + color(row)
                    + "," + Math.max(0, row.optLong("send_time", 0)) + ",0," + uid + "," + index);
            attribute(tag, "user", user);
            attribute(tag, "uid", uid);
            return body(tag, "d", message);
        }
        String node = "super_chat".equals(type) ? "sc" : type;
        StringBuilder tag = new StringBuilder("<").append(node);
        attribute(tag, "ts", time);
        attribute(tag, "user", user);
        attribute(tag, "uid", uid);
        if ("sc".equals(node)) {
            attribute(tag, "price", Math.max(0, row.optLong("price", 0)));
            attribute(tag, "time", duration(row));
            for (String key : new String[]{"background_color", "background_bottom_color",
                    "background_price_color", "message_font_color", "background_image", "name_color"}) {
                String value = text(row, key);
                if (value.isEmpty() && "name_color".equals(key)) value = text(info, key);
                if (!value.isEmpty()) attribute(tag, key, value);
            }
            return body(tag, node, firstText(row, "message", "text"));
        }
        if ("gift".equals(node)) {
            attribute(tag, "giftname", firstText(row, "gift_name", "giftName"));
            attribute(tag, "giftcount", Math.max(1, row.optLong("gift_count", row.optLong("num", 1))));
            long price = row.optLong("price", -1);
            if (price >= 0) attribute(tag, "price", price);
            // DanmakuFactory 1.70 needs a positive display time for its gift box.
            attribute(tag, "time", duration(row));
        } else {
            int level = row.optInt("level", row.optInt("guard_level", 0));
            attribute(tag, "level", row.has("level") || row.has("guard_level") ? level : 3);
            // DanmakuFactory uses level for timing and giftname for the guard label.
            String rank = level == 1 ? "总督" : level == 2 ? "提督" : level == 3 ? "舰长" : firstText(row, "gift_name", "giftName");
            if (!rank.isEmpty()) attribute(tag, "giftname", rank);
            attribute(tag, "count", Math.max(1, row.optLong("count", row.optLong("num", 1))));
        }
        return tag.append("/>\n").toString();
    }

    private static long duration(JSONObject row) {
        long seconds = row.optLong("time", 0);
        return seconds > 0 ? seconds : 5;
    }

    private static String body(StringBuilder tag, String element, String message) {
        tag.append('>');
        escape(tag, message, false);
        return tag.append("</").append(element).append(">\n").toString();
    }

    private static void attribute(StringBuilder tag, String name, long value) {
        attribute(tag, name, Long.toString(value));
    }

    private static void attribute(StringBuilder tag, String name, String value) {
        tag.append(' ').append(name).append("=\"");
        escape(tag, value, true);
        tag.append('"');
    }

    private static void escape(StringBuilder output, String text, boolean attribute) {
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            switch (c) {
                case '&': output.append("&amp;"); break;
                case '<': output.append("&lt;"); break;
                case '>': output.append("&gt;"); break;
                case '"': output.append("&quot;"); break;
                case '\t': output.append(attribute ? "&#9;" : "\t"); break;
                case '\n': output.append(attribute ? "&#10;" : "\n"); break;
                case '\r': output.append("&#13;"); break;
                default:
                    if ((c >= 0x20 && c <= 0xd7ff) || (c >= 0xe000 && c <= 0xfffd) || c >= 0x10000) {
                        output.appendCodePoint(c);
                    }
            }
        }
    }

    private static String text(JSONObject row, String key) {
        Object value = row == null ? null : row.opt(key);
        return value instanceof String ? (String)value : "";
    }

    private static String firstText(JSONObject row, String... keys) {
        for (String key : keys) {
            String value = text(row, key);
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static String id(JSONObject row, String key) {
        Object raw = row == null ? null : row.opt(key);
        if (raw == null) return "";
        String value = raw.toString();
        return POSITIVE_ID.matcher(value).matches() ? value : "";
    }

    private static String idOrZero(JSONObject row, String key) {
        String value = id(row, key);
        return value.isEmpty() ? "0" : value;
    }

    private static int color(JSONObject row) {
        String hex = text(row, "color");
        if (hex.length() == 7 && hex.charAt(0) == '#') {
            try { return Integer.parseInt(hex.substring(1), 16); }
            catch (NumberFormatException invalid) { return 0xffffff; }
        }
        return row.optInt("color", 0xffffff) & 0xffffff;
    }

    /** Bounds memory even when a selected non-JSONL file contains no line breaks. */
    private static final class LineReader {
        private final Reader input;
        private final char[] buffer = new char[16384];
        private int offset;
        private int size;
        private boolean first = true;

        LineReader(Reader input) { this.input = input; }

        String read() throws IOException {
            StringBuilder line = new StringBuilder();
            boolean tooLong = false;
            while (true) {
                if (offset == size) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
                    size = input.read(buffer);
                    offset = 0;
                    if (size < 0) {
                        size = 0;
                        if (line.length() == 0 && !tooLong) return null;
                        break;
                    }
                }
                int start = offset;
                while (offset < size && buffer[offset] != '\n') offset++;
                int length = offset - start;
                tooLong |= line.length() + length > MAX_LINE_LENGTH;
                if (!tooLong) line.append(buffer, start, length);
                if (offset < size) {
                    offset++;
                    break;
                }
            }
            if (first && line.length() > 0 && line.charAt(0) == '\ufeff') line.deleteCharAt(0);
            first = false;
            return tooLong ? "!" : line.toString().trim();
        }
    }
}
