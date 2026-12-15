package io.github.bilirec.localplayer;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Reads ordinary MP4 audio chunk locations without opening any media payload. */
final class ReplayMp4AudioIndex {
    interface Reader {
        long size() throws IOException;
        byte[] read(long position, int length) throws IOException;
    }

    static Reader local(FileChannel channel, long start, long length) {
        return new Reader() {
            @Override public long size() { return length; }
            @Override public byte[] read(long position, int count) throws IOException {
                if (position < 0 || count > length - position) throw invalid();
                ByteBuffer data = ByteBuffer.allocate(count);
                while (data.hasRemaining()) {
                    if (channel.read(data, start + position + data.position()) <= 0) throw invalid();
                }
                return data.array();
            }
        };
    }

    // An fMP4 may have a .mp4 name and even advertise a positive but partial duration.
    // Walk box headers by offset so a large mdat is never read just to identify it.
    static boolean isFragmented(Reader reader) throws IOException {
        Scan scan = new Scan(reader);
        for (long at = 0; at < scan.size;) {
            Box box = scan.box(at, scan.size);
            if (box.type == MOOF) return true;
            if (box.type == MOOV) {
                scan.metadata = box;
                return scan.find(box, MVEX) != null;
            }
            at = box.end;
        }
        return false;
    }

    private static final int MOOV=0x6d6f6f76, MDAT=0x6d646174, MOOF=0x6d6f6f66, MVEX=0x6d766578,
            MVHD=0x6d766864, TRAK=0x7472616b, TKHD=0x746b6864, MDIA=0x6d646961, MDHD=0x6d646864,
            HDLR=0x68646c72, SOUN=0x736f756e, VIDE=0x76696465, MINF=0x6d696e66, DINF=0x64696e66, DREF=0x64726566,
            URL=0x75726c20, STBL=0x7374626c, STSD=0x73747364, STSC=0x73747363, STSZ=0x7374737a,
            STZ2=0x73747a32, STCO=0x7374636f, CO64=0x636f3634, STTS=0x73747473, MP4A=0x6d703461,
            ESDS=0x65736473, WAVE=0x77617665, EDTS=0x65647473, ELST=0x656c7374, CTTS=0x63747473;
    private static final int METADATA_WINDOW = 32 * 1024;
    private static final int MAX_TRACK_BYTES = 12 * 1024 * 1024;
    private static final int MAX_CHUNKS = 1_000_000;
    private static final int MAX_BOXES = 1024;

    final byte[] mvhd;
    final byte[] audioTrak;
    final long[] chunkOffsets;
    final long[] chunkLengths;
    final int audioTrackId;
    final long durationMillis;
    private final PlaybackLookup playbackLookup;

    private ReplayMp4AudioIndex(byte[] mvhd, byte[] audioTrak, long[] chunkOffsets,
                                long[] chunkLengths, int audioTrackId, long durationMillis,
                                PlaybackLookup playbackLookup) {
        this.mvhd = mvhd;
        this.audioTrak = audioTrak;
        this.chunkOffsets = chunkOffsets;
        this.chunkLengths = chunkLengths;
        this.audioTrackId = audioTrackId;
        this.durationMillis = durationMillis;
        this.playbackLookup = playbackLookup;
    }

    /** Returns the containing audio chunk, or -1 when the player must resolve the position. */
    int chunkAtPlaybackTime(long timeMs) {
        if (timeMs < 0 || playbackLookup == null) return -1;
        long ticks = playbackLookup.edit.mediaTicksAt(timeMs, playbackLookup.movieScale, playbackLookup.mediaScale);
        if (ticks < 0) return -1;
        long sample = 0;
        for (int at = playbackLookup.timingAt; at < playbackLookup.timingEnd; at += 8) {
            long count = u32(audioTrak, at);
            long delta = u32(audioTrak, at + 4);
            long duration = count * delta; // decodeDuration validated all durations.
            if (ticks < duration) {
                sample += ticks / delta;
                return playbackLookup.chunkForSample(audioTrak, sample, chunkOffsets.length);
            }
            ticks -= duration;
            sample += count;
        }
        return -1;
    }

    static boolean hasAudioTrack(Reader reader) throws IOException {
        Scan scan = new Scan(reader);
        for (long at = 0; at < scan.size;) {
            Box movie = scan.box(at, scan.size);
            at = movie.end;
            if (movie.type != MOOV) continue;
            scan.metadata = movie;
            for (long child = movie.data; child < movie.end;) {
                Box track = scan.box(child, movie.end);
                child = track.end;
                if (track.type != TRAK) continue;
                Box handler = scan.find(scan.find(track, MDIA), HDLR);
                if (handler != null && handler.end - handler.data >= 12 &&
                        u32(scan.bytes(handler.data + 8, 4), 0) == SOUN) return true;
            }
            return false;
        }
        throw invalid();
    }

    static ReplayMp4AudioIndex parse(Reader reader) throws IOException {
        Scan scan = new Scan(reader);
        Box movie = null;
        List<Box> payloads = new ArrayList<>();
        for (long at = 0; at < scan.size;) {
            Box box = scan.box(at, scan.size);
            at = box.end;
            if (box.type == MOOV) {
                if (movie != null) throw invalid();
                movie = box;
            } else if (box.type == MDAT) {
                if (box.end > box.data) payloads.add(box);
            } else if (box.type == MOOF) throw unsupported("分片 MP4");
        }
        if (movie == null || payloads.isEmpty()) throw invalid();
        scan.metadata = movie;
        if (scan.find(movie, MVEX) != null) throw unsupported("分片 MP4");
        Box header = scan.find(movie, MVHD);
        if (header == null || header.end - header.start > 1024) throw invalid();
        byte[] mvhd = scan.bytes(header.start, (int)(header.end - header.start));
        long movieScale = scale(mvhd, localBox(mvhd, 0, mvhd.length));
        for (long at = movie.data; at < movie.end;) {
            Box track = scan.box(at, movie.end);
            at = track.end;
            if (track.type != TRAK) continue;
            Box media = scan.find(track, MDIA);
            Box handler = scan.find(media, HDLR);
            if (handler != null && handler.end - handler.data >= 12 &&
                    u32(scan.bytes(handler.data + 8, 4), 0) == SOUN) {
                if (track.end - track.start > MAX_TRACK_BYTES) throw unsupported("音轨索引过大");
                byte[] trak = scan.bytes(track.start, (int)(track.end - track.start));
                return track(mvhd, trak, movieScale, payloads);
            }
        }
        throw unsupported("录像没有音轨");
    }

    static final class VideoRate {
        final int bitrate, framesPerSecond;
        private final VideoEdit edit;

        VideoRate(int bitrate, int framesPerSecond, VideoEdit edit) {
            this.bitrate = bitrate;
            this.framesPerSecond = framesPerSecond;
            this.edit = edit;
        }

        long extractorShiftUs(long firstSampleUs) {
            return edit != null && edit.recognizes(firstSampleUs) ? firstSampleUs - edit.leadUs : 0;
        }

        long presentationDurationUs(long firstSampleUs, long probedDurationUs) {
            return edit != null && edit.leadUs > 0 && edit.recognizes(firstSampleUs)
                    ? edit.leadUs + edit.spanUs : probedDurationUs;
        }
        boolean hasLeadingEdit() { return edit != null && edit.leadUs > 0; }
    }

    private static final class VideoEdit {
        final long leadUs, spanUs, mediaStartUs;
        VideoEdit(long leadUs, long spanUs, long mediaStartUs) {
            this.leadUs = leadUs;
            this.spanUs = spanUs;
            this.mediaStartUs = mediaStartUs;
        }
        boolean recognizes(long firstUs) {
            // Extractors may apply both edits, neither edit, or just one of them.
            return firstUs >= 0 && (Math.abs(firstUs - leadUs) <= 1 || Math.abs(firstUs - mediaStartUs) <= 1
                    || firstUs <= 1 || Math.abs(firstUs - mediaStartUs - leadUs) <= 1);
        }
    }

    /** Measures the selected track from sample sizes and duration without reading the encoded frames. */
    static VideoRate videoRate(Reader reader, int trackId, long durationUs) throws IOException {
        return videoRate(reader,trackId,durationUs,false);
    }

    static VideoRate videoRate(Reader reader, int trackId, long durationUs, boolean checkEdit) throws IOException {
        if (durationUs <= 0) return null;
        Scan scan = new Scan(reader);
        Box movie = null;
        for (long at = 0; at < scan.size;) {
            Box topLevel = scan.box(at, scan.size);
            at = topLevel.end;
            if (topLevel.type == MOOF) return null;
            if (topLevel.type == MOOV) {
                movie = topLevel;
                break;
            }
        }
        if (movie == null) return null;
        scan.metadata = movie;
        if (scan.find(movie, MVEX) != null) return null;
        Box selected = null, onlyVideo = null;
        boolean multipleVideoTracks = false;
        for (long at = movie.data; at < movie.end;) {
            Box track = scan.box(at, movie.end);
            at = track.end;
            if (track.type != TRAK) continue;
            Box media = scan.find(track, MDIA);
            Box handler = scan.find(media, HDLR);
            if (handler == null || handler.end - handler.data < 12 ||
                    u32(scan.bytes(handler.data + 8, 4), 0) != VIDE) continue;
            multipleVideoTracks |= onlyVideo != null;
            onlyVideo = track;
            if (trackId > 0) {
                Box header = scan.find(track, TKHD);
                if (header != null && header.end - header.data >= 16) {
                    int version = scan.bytes(header.data, 1)[0] & 255;
                    int idOffset = version == 1 ? 20 : 12;
                    if (version <= 1 && header.end - header.data >= idOffset + 4 &&
                            u32(scan.bytes(header.data + idOffset, 4), 0) == trackId) {
                        selected = track;
                        break;
                    }
                }
            }
        }
        if (selected == null && !multipleVideoTracks) selected = onlyVideo;
        Box media = scan.find(selected, MDIA);
        Box table = scan.find(scan.find(media, MINF), STBL);
        Box fullSizes = scan.find(table, STSZ);
        Box sizes = fullSizes != null ? fullSizes : scan.find(table, STZ2);
        if (sizes == null || sizes.end - sizes.start > MAX_TRACK_BYTES) return null;
        byte[] data = scan.bytes(sizes.start, (int)(sizes.end - sizes.start));
        Box box = localBox(data, 0, data.length);
        version(data, box, 0);
        int sizeAt = field(box, 4, 8);
        long constant = fullSizes != null ? u32(data, sizeAt) : 0;
        int bits = fullSizes != null ? 32 : data[sizeAt + 3] & 255;
        if (fullSizes == null && bits != 4 && bits != 8 && bits != 16) return null;
        int samples = positiveInt(u32(data, sizeAt + 4));
        long bytes = constant * samples;
        if (constant == 0) {
            int entries = field(box, 12, ((long)samples * bits + 7) / 8);
            for (int i = 0; i < samples; i++) {
                if ((i & 4095) == 0) checkInterrupted();
                bytes += sizeOf(data, entries, bits, i);
            }
        }
        if (bytes <= 0 || bytes > scan.size) return null;
        VideoEdit edit = checkEdit ? videoEdit(scan,movie,selected,media,table,durationUs) : null;
        long sampleSpanUs = edit != null && edit.leadUs > 0 ? edit.spanUs : durationUs;
        long bitrate = Math.round(bytes * 8_000_000d / sampleSpanUs);
        if (bitrate <= 0 || bitrate > Integer.MAX_VALUE) return null;
        int fps = (int)Math.min(240, Math.round(samples * 1_000_000d / sampleSpanUs));
        return new VideoRate((int)bitrate, fps, edit);
    }

    // Accept only a single complete media span, optionally preceded by an empty edit (A/V lead).
    // Actual trims, repetitions and rate changes remain the extractor's responsibility.
    private static VideoEdit videoEdit(Scan scan, Box movie, Box track, Box media, Box table,
                                           long durationUs) throws IOException {
        Box edit = scan.find(scan.find(track,EDTS), ELST);
        if (edit == null || edit.end-edit.data < 20 || edit.end-edit.data > 48) return null;
        byte[] entry = scan.bytes(edit.data,(int)(edit.end-edit.data));
        boolean large = entry[0] == 1;
        int width = large ? 20 : 12;
        long count = u32(entry,4);
        if ((entry[0] != 0 && !large) || (count != 1 && count != 2) || entry.length != 8 + count * width
                || u32(entry,entry.length-4) != 0x10000) return null;
        int at = 8;
        long leading = 0;
        if (count == 2) {
            leading = large ? signed64(entry,at) : u32(entry,at);
            long emptyMediaTime = large ? signed64(entry,at+8) : (int)u32(entry,at+4);
            if (leading < 0 || emptyMediaTime != -1 || u32(entry,at+width-4) != 0x10000) return null;
            at += width;
        }
        long length = large ? signed64(entry,at) : u32(entry,at);
        long mediaTime = large ? signed64(entry,at+8) : (int)u32(entry,at+4);
        if (length <= 0 || mediaTime < 0) return null;
        Box offsets = scan.find(table, CTTS);
        long firstPts = 0;
        if (offsets != null) {
            if (offsets.end-offsets.data < 16) return null;
            byte[] first = scan.bytes(offsets.data,16);
            if ((first[0] != 0 && first[0] != 1) || u32(first,4) == 0 || u32(first,8) == 0) return null;
            firstPts = first[0] == 0 ? u32(first,12) : (int)u32(first,12);
        }
        if (firstPts != mediaTime) return null;
        long movieScale = headerScale(scan,scan.find(movie,MVHD));
        long mediaScale = headerScale(scan,scan.find(media,MDHD));
        if (movieScale == 0 || mediaScale == 0) return null;
        long leadUs = Math.round(leading * 1_000_000d / movieScale);
        long spanUs = Math.round(length * 1_000_000d / movieScale);
        if (spanUs <= 0 || leadUs > Long.MAX_VALUE - spanUs) return null;
        double toleranceUs = Math.max(2000d, 1_000_000d / movieScale);
        if (Math.abs(spanUs - durationUs) > toleranceUs && Math.abs(leadUs + spanUs - durationUs) > toleranceUs)
            return null;
        return new VideoEdit(leadUs, spanUs, Math.round(firstPts * 1_000_000d / mediaScale));
    }

    private static long headerScale(Scan scan, Box header) throws IOException {
        if (header == null || header.end-header.data < 16) return 0;
        int version=scan.bytes(header.data,1)[0] & 255;
        int at=version == 1 ? 20 : 12;
        return version > 1 || at + 4 > header.end-header.data ? 0 : u32(scan.bytes(header.data+at,4),0);
    }

    private static ReplayMp4AudioIndex track(byte[] mvhd, byte[] data, long movieScale, List<Box> payloads)
            throws IOException {
        Box trak = localBox(data, 0, data.length);
        Box tkhd = required(data, trak, TKHD);
        int trackVersion = version(data, tkhd, 1);
        int idAt = field(tkhd, trackVersion == 1 ? 20 : 12, trackVersion == 1 ? 16 : 12);
        int trackId = positiveInt(u32(data, idAt));
        long trackDuration = trackVersion == 1 ? signed64(data, idAt + 8) : u32(data, idAt + 8);
        Box mdia = required(data, trak, MDIA);
        long mediaScale = scale(data, required(data, mdia, MDHD));
        Box minf = required(data, mdia, MINF);
        validateDataReference(data, required(data, required(data, minf, DINF), DREF));
        Box table = required(data, minf, STBL);
        validateAudioEntry(data, required(data, table, STSD));

        Box fullSizes = find(data, table, STSZ), compactSizes = find(data, table, STZ2);
        if ((fullSizes == null) == (compactSizes == null)) throw invalid();
        Box sizes = fullSizes != null ? fullSizes : compactSizes;
        version(data, sizes, 0);
        int sizeAt = field(sizes, 4, 8);
        long constant = fullSizes != null ? u32(data, sizeAt) : 0;
        int bits = fullSizes != null ? 32 : data[sizeAt + 3] & 255;
        if (bits != 4 && bits != 8 && bits != 16 && bits != 32) throw invalid();
        if (compactSizes != null && bits == 32) throw invalid();
        int samples = positiveInt(u32(data, sizeAt + 4));
        int sampleAt = field(sizes, 12, constant != 0 ? 0 : ((long)samples * bits + 7) / 8);
        Box timing = required(data, table, STTS);
        long mediaDuration = decodeDuration(data, timing, samples);

        Box offsets32 = find(data, table, STCO), offsets64 = find(data, table, CO64);
        if ((offsets32 == null) == (offsets64 == null)) throw invalid();
        int offsetBytes = offsets32 != null ? 4 : 8;
        Box offsets = offsets32 != null ? offsets32 : offsets64;
        int chunks = count(data, offsets);
        if (chunks > MAX_CHUNKS) throw unsupported("音轨分块过多");
        int offsetAt = field(offsets, 8, (long)chunks * offsetBytes);
        Box mapping = required(data, table, STSC);
        int runs = count(data, mapping);
        int mappingAt = field(mapping, 8, (long)runs * 12);
        int mappingEnd = mappingAt + runs * 12;
        if (runs > chunks) throw invalid();

        long[] starts = new long[chunks], lengths = new long[chunks];
        int nextRun = 1, chunkSamples = 0, used = 0, span = 0, runAt = mappingAt;
        long previousEnd = -1;
        for (int chunk = 1; chunk <= chunks; chunk++) {
            if ((chunk & 4095) == 0) checkInterrupted();
            if (chunk == nextRun) {
                if (runs == 0 || u32(data, runAt) != chunk || u32(data, runAt + 8) != 1) throw invalid();
                chunkSamples = positiveInt(u32(data, runAt + 4));
                runAt += 12;
                nextRun = --runs == 0 ? chunks + 1 : positiveInt(u32(data, runAt));
                if (nextRun <= chunk || nextRun > chunks && runs != 0) throw invalid();
            }
            if (chunkSamples > samples - used) throw invalid();
            long length = constant * chunkSamples;
            if (constant == 0) {
                for (int sample = used; sample < used + chunkSamples; sample++)
                    length += sizeOf(data, sampleAt, bits, sample);
            }
            used += chunkSamples;
            long offset = offsetBytes == 4 ? u32(data, offsetAt) : signed64(data, offsetAt);
            offsetAt += offsetBytes;
            if (offset < previousEnd || length <= 0) throw invalid();
            while (span < payloads.size() && offset >= payloads.get(span).end) span++;
            if (span == payloads.size() || offset < payloads.get(span).data ||
                    length > payloads.get(span).end - offset) throw invalid();
            starts[chunk - 1] = offset;
            lengths[chunk - 1] = length;
            previousEnd = offset + length;
        }
        if (used != samples) throw invalid();
        if (trackVersion == 0 && trackDuration == 0xffffffffL) trackDuration = 0;
        long duration = trackDuration > 0 ? millis(trackDuration, movieScale) : millis(mediaDuration, mediaScale);
        PlaybackEdit edit = playbackEdit(data, trak, table);
        int timingAt = field(timing, 8, 0);
        int timingEnd = timingAt + count(data, timing) * 8;
        PlaybackLookup lookup = edit == null ? null :
                new PlaybackLookup(edit, movieScale, mediaScale, timingAt, timingEnd, mappingAt, mappingEnd);
        return new ReplayMp4AudioIndex(mvhd, data, starts, lengths, trackId, duration, lookup);
    }

    private static PlaybackEdit playbackEdit(byte[] data, Box trak, Box table) {
        try {
            if (find(data, table, CTTS) != null) return null;
            Box edits = find(data, trak, EDTS);
            if (edits == null) return PlaybackEdit.NONE;
            Box list = find(data, edits, ELST);
            if (list == null) return null;
            int v = version(data, list, 1);
            int count = positiveInt(u32(data, field(list, 4, 4)));
            if (count > MAX_BOXES) return null;
            int width = v == 0 ? 12 : 20;
            int at = field(list, 8, (long) count * width);
            long leading = 0;
            for (int i = 0; i < count; i++, at += width) {
                long length = v == 0 ? u32(data, at) : signed64(data, at);
                long mediaTime = v == 0 ? (int) u32(data, at + 4) : signed64(data, at + 8);
                long rate = u32(data, at + width - 4);
                if (length < 0 || rate != 0x00010000) return null;
                if (mediaTime >= 0)
                    return i == count - 1 ? new PlaybackEdit(leading, length, mediaTime) : null;
                if (mediaTime != -1 || length > Long.MAX_VALUE - leading) return null;
                leading += length;
            }
        } catch (IOException invalidEdit) {
            // An edit we cannot map may still be playable using the platform seek.
        }
        return null;
    }

    private static final class PlaybackLookup {
        final PlaybackEdit edit;
        final long movieScale, mediaScale;
        final int timingAt, timingEnd, mappingAt, mappingEnd;

        PlaybackLookup(PlaybackEdit edit, long movieScale, long mediaScale, int timingAt, int timingEnd,
                       int mappingAt, int mappingEnd) {
            this.edit = edit;
            this.movieScale = movieScale;
            this.mediaScale = mediaScale;
            this.timingAt = timingAt;
            this.timingEnd = timingEnd;
            this.mappingAt = mappingAt;
            this.mappingEnd = mappingEnd;
        }

        int chunkForSample(byte[] data, long sample, int chunks) {
            for (int at = mappingAt; at < mappingEnd; at += 12) {
                int start = (int) u32(data, at) - 1;
                int end = at + 12 == mappingEnd ? chunks : (int) u32(data, at + 12) - 1;
                long samplesPerChunk = u32(data, at + 4);
                long count = (end - start) * samplesPerChunk;
                if (sample < count) return start + (int) (sample / samplesPerChunk);
                sample -= count;
            }
            return -1;
        }
    }

    private static final class PlaybackEdit {
        private static final BigInteger MILLIS_PER_SECOND = BigInteger.valueOf(1000);
        static final PlaybackEdit NONE = new PlaybackEdit(0, 0, 0);
        final long leading, length, mediaTime;

        PlaybackEdit(long leading, long length, long mediaTime) {
            this.leading = leading;
            this.length = length;
            this.mediaTime = mediaTime;
        }

        long mediaTicksAt(long timeMs, long movieScale, long mediaScale) {
            BigInteger movieTicksPerSecond = BigInteger.valueOf(movieScale);
            BigInteger elapsed = BigInteger.valueOf(timeMs).multiply(movieTicksPerSecond)
                    .subtract(BigInteger.valueOf(leading).multiply(MILLIS_PER_SECOND)).max(BigInteger.ZERO);
            if (length > 0 && elapsed.compareTo(BigInteger.valueOf(length).multiply(MILLIS_PER_SECOND)) >= 0)
                return -1;
            BigInteger time = elapsed.multiply(BigInteger.valueOf(mediaScale))
                    .divide(movieTicksPerSecond.multiply(MILLIS_PER_SECOND)).add(BigInteger.valueOf(mediaTime));
            return time.bitLength() > 63 ? -1 : time.longValue();
        }
    }

    private static long sizeOf(byte[] data, int at, int bits, int sample) {
        switch (bits) {
            case 4: return ((data[at + (sample >>> 1)] & 255) >>> ((sample & 1) == 0 ? 4 : 0)) & 15;
            case 8: return data[at + sample] & 255;
            case 16: return u16(data, at + sample * 2);
            default: return u32(data, at + sample * 4);
        }
    }

    private static long decodeDuration(byte[] data, Box stts, int expected) throws IOException {
        int entries = count(data, stts);
        int at = field(stts, 8, (long)entries * 8);
        long samples = 0, duration = 0;
        for (int i = 0; i < entries; i++, at += 8) {
            long count = u32(data, at), delta = u32(data, at + 4);
            if (count <= 0 || count > expected - samples ||
                    (delta != 0 && count > (Long.MAX_VALUE - duration) / delta)) throw invalid();
            samples += count;
            duration += count * delta;
        }
        if (samples != expected || duration <= 0) throw invalid();
        return duration;
    }

    private static void validateDataReference(byte[] data, Box references) throws IOException {
        if (count(data, references) != 1) throw unsupported("音轨使用外部数据");
        Box link = localBox(data, field(references, 8, 8), (int)references.end);
        if (link.type != URL || u32(data, field(link, 0, 4)) != 1 || link.end != references.end)
            throw unsupported("音轨使用外部数据");
    }

    private static void validateAudioEntry(byte[] data, Box descriptions) throws IOException {
        if (count(data, descriptions) != 1) throw unsupported("录像含多种音轨编码设置");
        Box entry = localBox(data, field(descriptions, 8, 8), (int)descriptions.end);
        if (entry.type != MP4A || entry.end != descriptions.end) throw unsupported("录像音轨不是 AAC");
        if (u16(data, field(entry, 6, 2)) != 1) throw unsupported("音轨使用外部数据");
        int version = u16(data, field(entry, 8, 2));
        if (version > 1) throw unsupported("音轨描述版本不受支持");
        int children = field(entry, version == 0 ? 28 : 44, 0);
        Box esds = find(data, children, (int)entry.end, ESDS);
        if (esds == null) {
            Box wave = find(data, children, (int)entry.end, WAVE);
            if (wave != null) esds = find(data, wave, ESDS);
        }
        if (esds == null) throw unsupported("录像缺少 AAC 音轨配置");
        version(data, esds, 0);
        Descriptor stream = descriptor(data, field(esds, 4, 2), (int)esds.end);
        if (stream.tag != 3 || stream.end - stream.data < 3) throw invalid();
        int flags = data[stream.data + 2] & 255;
        int cursor = stream.data + 3 + ((flags & 128) != 0 ? 2 : 0);
        if ((flags & 64) != 0) {
            if (cursor >= stream.end) throw invalid();
            cursor += 1 + (data[cursor] & 255);
        }
        if ((flags & 32) != 0) cursor += 2;
        Descriptor decoder = descriptor(data, cursor, stream.end);
        if (decoder.tag != 4 || decoder.end - decoder.data < 13 || ((data[decoder.data + 1] & 255) >>> 2) != 5)
            throw invalid();
        int objectType = data[decoder.data] & 255;
        if (objectType != 0x40 && (objectType < 0x66 || objectType > 0x68))
            throw unsupported("录像音轨不是 AAC");
        for (int pos = decoder.data + 13; pos < decoder.end;) {
            Descriptor specific = descriptor(data, pos, decoder.end);
            if (specific.tag == 5 && specific.end - specific.data >= 2) return;
            pos = specific.end;
        }
        throw unsupported("录像缺少 AAC 音轨配置");
    }

    private static final class Descriptor {
        final int tag, data, end;
        Descriptor(int tag, int data, int end) {
            this.tag = tag;
            this.data = data;
            this.end = end;
        }
    }

    private static Descriptor descriptor(byte[] data, int cursor, int end) throws IOException {
        if (cursor > end - 2) throw invalid();
        int tag = data[cursor++] & 255, length = 0;
        for (int i = 0; i < 4 && cursor < end; i++) {
            int part = data[cursor++] & 255;
            length = (length << 7) | (part & 127);
            if ((part & 128) == 0) {
                if (length > end - cursor) throw invalid();
                return new Descriptor(tag, cursor, cursor + length);
            }
        }
        throw invalid();
    }

    private static long scale(byte[] data, Box header) throws IOException {
        long scale = u32(data, field(header, version(data, header, 1) == 1 ? 20 : 12, 4));
        if (scale == 0) throw invalid();
        return scale;
    }

    private static long millis(long ticks, long scale) throws IOException {
        long whole = ticks / scale, rest = (ticks % scale) * 1000 / scale;
        if (whole > (Long.MAX_VALUE - rest) / 1000) throw invalid();
        return whole * 1000 + rest;
    }

    private static int count(byte[] data, Box box) throws IOException {
        version(data, box, 0);
        return positiveInt(u32(data, field(box, 4, 4)));
    }

    private static int version(byte[] data, Box box, int maximum) throws IOException {
        int version = data[field(box, 0, 4)] & 255;
        if (version > maximum) throw invalid();
        return version;
    }

    private static int field(Box box, int offset, long length) throws IOException {
        if (offset + length > box.end - box.data) throw invalid();
        return (int)box.data + offset;
    }

    private static int positiveInt(long value) throws IOException {
        if (value <= 0 || value > Integer.MAX_VALUE) throw invalid();
        return (int)value;
    }

    private static int u16(byte[] data, int at) {
        return ((data[at] & 255) << 8) | (data[at + 1] & 255);
    }

    private static long u32(byte[] data, int at) {
        return ((long)u16(data, at) << 16) | u16(data, at + 2);
    }

    private static long signed64(byte[] data, int at) {
        return (u32(data, at) << 32) | u32(data, at + 4);
    }

    private static final class Box {
        final long start, data, end;
        final int type;
        Box(long start, long data, long end, int type) {
            this.start = start;
            this.data = data;
            this.end = end;
            this.type = type;
        }
    }

    private static Box localBox(byte[] data, int at, int end) throws IOException {
        if (end - at < 8) throw invalid();
        long length = u32(data, at), header = 8;
        if (length == 1) {
            if (end - at < 16) throw invalid();
            length = signed64(data, at + 8);
            header = 16;
        }
        return extent(at, end, (int)u32(data, at + 4), length, header);
    }

    private static Box extent(long at, long end, int type, long length, long header) throws IOException {
        if (length == 0 && header == 8) length = end - at;
        if (length < header || length > end - at) throw invalid();
        return new Box(at, at + header, at + length, type);
    }

    private static Box required(byte[] data, Box parent, int type) throws IOException {
        Box found = find(data, parent, type);
        if (found == null) throw invalid();
        return found;
    }

    private static Box find(byte[] data, Box parent, int type) throws IOException {
        return find(data, (int)parent.data, (int)parent.end, type);
    }

    private static Box find(byte[] data, int first, int end, int type) throws IOException {
        int count = 0;
        for (int at = first; at < end;) {
            if (++count > MAX_BOXES) throw invalid();
            Box current = localBox(data, at, end);
            if (current.type == type) return current;
            at = (int)current.end;
        }
        return null;
    }

    private static final class Scan {
        final Reader reader;
        final long size;
        Box metadata;
        int scannedBoxes;
        long windowStart;
        byte[] window;

        Scan(Reader reader) throws IOException {
            this.reader = reader;
            size = reader.size();
            if (size < 8) throw invalid();
        }

        byte[] bytes(long position, int length) throws IOException {
            checkInterrupted();
            if (position < 0 || length <= 0 || length > size - position) throw invalid();
            if (metadata != null && position >= metadata.start && length <= metadata.end - position &&
                    length <= METADATA_WINDOW) {
                if (window == null || position < windowStart || length > window.length - (position - windowStart)) {
                    windowStart = position;
                    window = exact(position, (int)Math.min(METADATA_WINDOW, metadata.end - position));
                }
                int offset = (int)(position - windowStart);
                return Arrays.copyOfRange(window, offset, offset + length);
            }
            return exact(position, length);
        }

        private byte[] exact(long position, int length) throws IOException {
            byte[] value = reader.read(position, length);
            if (value == null || value.length != length) throw invalid();
            return value;
        }

        Box box(long at, long end) throws IOException {
            if (++scannedBoxes > MAX_BOXES || end - at < 8) throw invalid();
            byte[] header = bytes(at, 8);
            long length = u32(header, 0), prefix = 8;
            if (length == 1) {
                if (end - at < 16) throw invalid();
                length = signed64(bytes(at + 8, 8), 0);
                prefix = 16;
            }
            return extent(at, end, (int)u32(header, 4), length, prefix);
        }

        Box find(Box parent, int type) throws IOException {
            if (parent == null) return null;
            for (long at = parent.data; at < parent.end;) {
                Box current = box(at, parent.end);
                if (current.type == type) return current;
                at = current.end;
            }
            return null;
        }
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已取消读取音轨索引");
    }

    private static IOException invalid() { return new IOException("录像的 MP4 音轨索引不完整或无效"); }
    private static IOException unsupported(String reason) { return new IOException(reason + "，无法仅下载音频"); }
}
