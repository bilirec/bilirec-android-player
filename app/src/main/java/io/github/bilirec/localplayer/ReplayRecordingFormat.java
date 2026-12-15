package io.github.bilirec.localplayer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Containers produced by the recorder; only an MP4 may be requested for online playback. */
enum ReplayRecordingFormat {
    MP4(".mp4", "video/mp4"), FLV(".flv", "video/x-flv"),
    FMP4(".fmp4", "video/mp4"), TS(".ts", "video/mp2t");

    final String extension;
    final String mime;
    private static final Pattern SIDECAR = Pattern.compile(".*\\.(?:jsonl|xml|vtt|srt|ass|ssa|json|lrc|txt)$", Pattern.DOTALL);

    ReplayRecordingFormat(String extension, String mime) {
        this.extension = extension;
        this.mime = mime;
    }

    static ReplayRecordingFormat of(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || SIDECAR.matcher(name.substring(0, dot)).matches()) return null;
        switch (name.substring(dot)) {
            case ".mp4": return MP4;
            case ".flv": return FLV;
            case ".fmp4": return FMP4;
            case ".ts": return TS;
            default: return null;
        }
    }

    String documentMime() {
        // DocumentsProvider can append its canonical extension when the MIME disagrees with the name.
        // For uncommon extensions use the device mapping, or preserve the supplied suffix as binary.
        if (this != FMP4 && this != TS) return mime;
        String registered = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.substring(1));
        return registered != null ? registered : "application/octet-stream";
    }

    boolean allowsMime(String value) {
        if (value == null) return true;
        String type = value.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (type.isEmpty() || type.equals("null") || type.startsWith("video/") ||
                type.equals("application/mp4") || type.equals("application/octet-stream") ||
                type.equals("binary/octet-stream")) return true;
        if (this == FLV) return type.equals("application/x-flv");
        // Some server OS MIME tables resolve the .ts extension as source code or a translation file.
        // The byte probe below still requires actual MPEG transport packets.
        return this == TS && (type.equals("application/typescript") || type.equals("text/typescript") ||
                type.equals("text/vnd.trolltech.linguist") || type.equals("text/plain"));
    }

    int probeLength() {
        return this == TS ? 413 : this == FLV ? 9 : 8;
    }

    void verifyHeader(InputStream input) throws IOException {
        byte[] bytes = new byte[probeLength()];
        int count = 0;
        while (count < bytes.length) {
            int n = input.read(bytes, count, bytes.length - count);
            if (n < 0) break;
            count += n;
        }
        boolean valid;
        if (this == TS) {
            valid = packets(bytes, count, 0, 188) || packets(bytes, count, 4, 192) || packets(bytes, count, 0, 204);
        } else if (this == FLV) {
            valid = count == 9 && bytes[0]=='F' && bytes[1]=='L' && bytes[2]=='V' && bytes[3]==1 &&
                    (bytes[4]==1 || bytes[4]==5) && bytes[5]==0 &&
                    (((bytes[6]&255)<<16)|((bytes[7]&255)<<8)|(bytes[8]&255))>=9;
        } else {
            String box = count == 8 ? new String(bytes,4,4,StandardCharsets.US_ASCII) : "";
            valid = box.equals("ftyp") || box.equals("moov") || box.equals("free") || box.equals("wide") ||
                    box.equals("mdat") || box.equals("skip") || (this == FMP4 && (box.equals("styp") ||
                    box.equals("sidx") || box.equals("moof")));
        }
        if (!valid) throw new IOException(this == MP4 ? "该条目没有有效的 MP4 文件头" :
                "该条目没有有效的 " + name() + " 视频文件头");
    }

    private static boolean packets(byte[] bytes, int count, int start, int stride) {
        if (start + 2*stride + 4 > count) return false;
        for (int packet = 0; packet < 3; packet++) {
            int offset = start + packet * stride;
            if (bytes[offset] != 0x47 || (bytes[offset+3] & 0x30) == 0) return false;
        }
        return true;
    }
}
