package io.github.bilirec.localplayer;

import java.io.IOException;
import java.nio.ByteBuffer;

/** Header and audio-chunk layout for a seekable M4A view of an ordinary MP4. */
final class ReplayAudioM4a {
    private static final int FTYP_LENGTH = 28;
    private static final int BOX_HEADER = 8;
    private static final long UINT32_MAX = 0xffffffffL;
    private static final int STCO = fourcc("stco");
    private static final int CO64 = fourcc("co64");

    final byte[] header;
    final long[] chunkOffsets;
    final long fileSize;

    private ReplayAudioM4a(byte[] header, long[] chunkOffsets, long fileSize) {
        this.header = header;
        this.chunkOffsets = chunkOffsets;
        this.fileSize = fileSize;
    }

    static ReplayAudioM4a create(byte[] mvhd, byte[] audioTrak, long[] chunkLengths) throws IOException {
        ByteBuffer movieHeader = ByteBuffer.wrap(mvhd);
        Box movie = wholeBox(movieHeader, fourcc("mvhd"));
        if (movieHeader.getInt(movie.start) == 0) throw invalid();
        ByteBuffer track = ByteBuffer.wrap(audioTrak);
        Box trak = wholeBox(track, fourcc("trak"));
        Box trackHeader = child(track, trak, fourcc("tkhd"), true);
        Box edits = child(track, trak, fourcc("edts"), false);
        Box media = child(track, trak, fourcc("mdia"), true);
        Box handler = child(track, media, fourcc("hdlr"), true);
        if (handler.end - handler.payload < 12 || track.getInt(handler.payload + 8) != fourcc("soun")) {
            throw invalid();
        }
        Box mediaInfo = child(track, media, fourcc("minf"), true);
        Box samples = child(track, mediaInfo, fourcc("stbl"), true);
        Box stco = child(track, samples, STCO, false);
        Box co64 = child(track, samples, CO64, false);
        if ((stco == null) == (co64 == null) || chunkLengths.length == 0) throw invalid();
        Box offsets = stco != null ? stco : co64;
        int entryBytes = stco != null ? 4 : 8;
        if (offsets.end - offsets.payload != 8L + chunkLengths.length * (long)entryBytes ||
                track.getInt(offsets.payload) != 0 || track.getInt(offsets.payload + 4) != chunkLengths.length) {
            throw invalid();
        }

        try {
            long audioBytes = 0;
            for (long length : chunkLengths) {
                if (length <= 0) throw invalid();
                audioBytes = Math.addExact(audioBytes, length);
            }
            int mdatHeader = audioBytes <= UINT32_MAX - BOX_HEADER ? BOX_HEADER : 16;
            int co64Size = Math.addExact(16, Math.multiplyExact(chunkLengths.length, 8));
            int samplesSize = replacingSize(samples, offsets, co64Size);
            int infoSize = replacingSize(mediaInfo, samples, samplesSize);
            int mediaSize = replacingSize(media, mediaInfo, infoSize);
            int trackSize = Math.addExact(BOX_HEADER + trackHeader.length() +
                    (edits == null ? 0 : edits.length()), mediaSize);
            int moovSize = Math.addExact(BOX_HEADER + mvhd.length, trackSize);
            int headerSize = Math.addExact(FTYP_LENGTH + mdatHeader, moovSize);
            long fileSize = Math.addExact(headerSize, audioBytes);
            long[] virtualOffsets = new long[chunkLengths.length];
            long offset = headerSize;
            for (int i = 0; i < chunkLengths.length; i++) {
                virtualOffsets[i] = offset;
                offset += chunkLengths[i];
            }

            ByteBuffer out = ByteBuffer.allocate(headerSize);
            atomHeader(out, FTYP_LENGTH, fourcc("ftyp"));
            out.putInt(fourcc("M4A ")).putInt(0);
            out.putInt(fourcc("M4A ")).putInt(fourcc("isom")).putInt(fourcc("mp42"));
            atomHeader(out, moovSize, fourcc("moov"));
            out.put(mvhd);
            atomHeader(out, trackSize, fourcc("trak"));
            copyAtom(out, audioTrak, trackHeader);
            if (edits != null) copyAtom(out, audioTrak, edits);
            startReplacing(out, audioTrak, media, mediaInfo, mediaSize);
            startReplacing(out, audioTrak, mediaInfo, samples, infoSize);
            startReplacing(out, audioTrak, samples, offsets, samplesSize);
            atomHeader(out, co64Size, CO64);
            out.putInt(0).putInt(virtualOffsets.length);
            for (long position : virtualOffsets) out.putLong(position);
            finishReplacing(out, audioTrak, samples, offsets);
            finishReplacing(out, audioTrak, mediaInfo, samples);
            finishReplacing(out, audioTrak, media, mediaInfo);
            if (mdatHeader == BOX_HEADER) {
                atomHeader(out, (int)(audioBytes + mdatHeader), fourcc("mdat"));
            } else {
                atomHeader(out, 1, fourcc("mdat"));
                out.putLong(audioBytes + mdatHeader);
            }
            return new ReplayAudioM4a(out.array(), virtualOffsets, fileSize);
        } catch (ArithmeticException tooLarge) {
            throw new IOException("音轨索引超出可处理范围", tooLarge);
        }
    }

    private static int replacingSize(Box parent, Box replaced, int replacementSize) {
        return Math.addExact(BOX_HEADER + parent.end - parent.payload - replaced.length(), replacementSize);
    }

    private static void startReplacing(ByteBuffer out, byte[] original, Box parent, Box replaced, int size) {
        atomHeader(out, size, parent.type);
        out.put(original, parent.payload, replaced.start - parent.payload);
    }

    private static void finishReplacing(ByteBuffer out, byte[] original, Box parent, Box replaced) {
        out.put(original, replaced.end, parent.end - replaced.end);
    }

    private static void copyAtom(ByteBuffer out, byte[] original, Box box) {
        if (ByteBuffer.wrap(original).getInt(box.start) == 0) {
            atomHeader(out, box.length(), box.type);
            out.put(original, box.payload, box.end - box.payload);
        } else {
            out.put(original, box.start, box.length());
        }
    }

    private static void atomHeader(ByteBuffer buffer, int length, int type) {
        buffer.putInt(length).putInt(type);
    }

    private static Box wholeBox(ByteBuffer data, int type) throws IOException {
        Box box = boxAt(data, 0, data.limit());
        if (box.type != type || box.end != data.limit()) throw invalid();
        return box;
    }

    private static Box child(ByteBuffer data, Box parent, int type, boolean required) throws IOException {
        Box found = null;
        for (int at = parent.payload; at < parent.end;) {
            Box box = boxAt(data, at, parent.end);
            if (box.type == type) {
                if (found != null) throw invalid();
                found = box;
            }
            at = box.end;
        }
        if (required && found == null) throw invalid();
        return found;
    }

    private static Box boxAt(ByteBuffer data, int at, int limit) throws IOException {
        if (limit - at < BOX_HEADER) throw invalid();
        int header = BOX_HEADER;
        long length = Integer.toUnsignedLong(data.getInt(at));
        if (length == 1) {
            header = 16;
            if (limit - at < header) throw invalid();
            length = data.getLong(at + BOX_HEADER);
        } else if (length == 0) {
            length = limit - at;
        }
        if (length < header || length > limit - at) throw invalid();
        return new Box(data.getInt(at + 4), at, at + header, at + (int)length);
    }

    private static int fourcc(String code) {
        return code.charAt(0) << 24 | code.charAt(1) << 16 | code.charAt(2) << 8 | code.charAt(3);
    }

    private static IOException invalid() {
        return new IOException("录像的音轨索引无效");
    }

    private static final class Box {
        final int type, start, payload, end;

        Box(int type, int start, int payload, int end) {
            this.type = type;
            this.start = start;
            this.payload = payload;
            this.end = end;
        }

        int length() { return end - start; }
    }
}
