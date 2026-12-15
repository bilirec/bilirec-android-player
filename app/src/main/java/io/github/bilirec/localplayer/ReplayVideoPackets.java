package io.github.bilirec.localplayer;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Collections;

/** A seekable video track in demux order, using the platform or bundled MP4/Matroska demuxer. */
final class ReplayVideoPackets implements AutoCloseable {
    // JNI codec numbers are shared with replay_software_video.c.
    private static final int HEVC = 1, AVC = 2, VP9 = 3, AV1 = 4, VP8 = 5;
    private static final ByteBuffer PEEK = ByteBuffer.allocateDirect(0);
    private final long[] metadata = new long[2];
    private MediaExtractor platform;
    private MediaDataSource data;
    private long demux;
    int width, height, codec, packetSize;
    long durationUs, audioLengthUs, timeUs;
    long videoEndUs;
    int averageFps, rotation;
    boolean hasAudio;
    ByteBuffer config;

    static ReplayVideoPackets open(Context context, Uri uri, String url, ReplayMediaGateway.Source source,
                                   boolean nativeOnly) throws IOException {
        boolean local = uri != null || source instanceof ReplayMediaGateway.LocalSource;
        if (nativeOnly) return openNative(context, uri, source);
        if (local || source!=null && source.playbackBuffer()!=null) {
            // Software video and system audio use independent readers even on older
            // devices whose media service serializes extraction of the same MP4.
            try { return openNative(context, uri, source); }
            catch (IOException | RuntimeException | LinkageError unsupported) {
                return openPlatform(context, uri, url, source);
            }
        }
        try { return openPlatform(context, uri, url, source); }
        catch (IOException | RuntimeException unsupported) { return openNative(context, uri, source); }
    }

    private static ReplayVideoPackets openPlatform(Context context, Uri uri, String url,
                                                    ReplayMediaGateway.Source source) throws IOException {
        ReplayVideoPackets track = new ReplayVideoPackets();
        try {
            track.platform = new MediaExtractor();
            if (uri != null) track.platform.setDataSource(context, uri, null);
            else if (source instanceof ReplayMediaGateway.FileSource) {
                track.platform.setDataSource(((ReplayMediaGateway.FileSource) source).file().getAbsolutePath());
            } else if (source instanceof ReplayMediaGateway.LocalSource && source.knownSize()>0) {
                track.data = openData(context, null, source);
                track.platform.setDataSource(track.data);
            } else track.platform.setDataSource(url, Collections.emptyMap());
            if (!track.selectPlatform()) throw new IOException("video_track");
            return track;
        } catch (IOException | RuntimeException problem) {
            track.close();
            throw problem;
        }
    }

    private static ReplayVideoPackets openNative(Context context, Uri uri,
                                                  ReplayMediaGateway.Source source) throws IOException {
        ReplayVideoPackets track = new ReplayVideoPackets();
        try {
            track.data = openData(context, uri, source);
            track.demux = ReplaySoftwareVideo.nativeDemuxOpen(track.data);
            if (track.demux == 0) throw new IOException("video_track");
            long[] info = ReplaySoftwareVideo.nativeDemuxInfo(track.demux);
            if (info == null || info.length < 6 || info[3] <= 0) throw new IOException("video_track");
            track.codec = (int) info[0];
            track.width = (int) info[1];
            track.height = (int) info[2];
            track.durationUs = info[3];
            track.hasAudio = info[4] != 0;
            track.audioLengthUs = info[5];
            if (info.length >= 10) {
                track.videoEndUs = info[6];
                track.averageFps = info[7] > 0 && info[8] > 0
                        ? (int)Math.min(240, Math.round((double)info[7] / info[8])) : 0;
                track.rotation = (int)info[9];
            }
            byte[] csd = ReplaySoftwareVideo.nativeDemuxConfig(track.demux);
            track.config = null;
            if (csd != null && csd.length > 0) {
                track.config = ByteBuffer.allocateDirect(csd.length);
                track.config.put(csd).flip();
            }
            return track;
        } catch (IOException | RuntimeException | LinkageError problem) {
            track.close();
            throw problem;
        }
    }

    private boolean selectPlatform() throws IOException {
        MediaFormat video = null;
        int selected = -1;
        long selectedArea = 0;
        boolean selectedTimed = false;
        for (int i = 0; i < platform.getTrackCount(); i++) {
            MediaFormat track = platform.getTrackFormat(i);
            String mime = track.getString(MediaFormat.KEY_MIME);
            if (mime == null) continue;
            long length = track.containsKey(MediaFormat.KEY_DURATION) ? track.getLong(MediaFormat.KEY_DURATION) : 0;
            durationUs = Math.max(durationUs, length);
            if (!hasAudio && mime.startsWith("audio/")) {
                hasAudio = true;
                audioLengthUs = length;
            }
            int candidate = codecFor(mime);
            if (candidate == 0 || !track.containsKey(MediaFormat.KEY_WIDTH) || !track.containsKey(MediaFormat.KEY_HEIGHT)) continue;
            int w = track.getInteger(MediaFormat.KEY_WIDTH), h = track.getInteger(MediaFormat.KEY_HEIGHT);
            long area = (long) w * h;
            boolean timed = length > 0;
            if (w > 0 && h > 0 && w <= 8192 && h <= 8192 && area <= 4096L * 2304 &&
                    (video == null || (timed && !selectedTimed) || (timed == selectedTimed && area > selectedArea))) {
                selected = i;
                video = track;
                codec = candidate;
                width = w;
                height = h;
                selectedTimed = timed;
                selectedArea = area;
            }
        }
        if (video == null || durationUs <= 0) return false;
        config = codecConfig(video, codec);
        packetSize = video.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) ? video.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0;
        platform.selectTrack(selected);
        return true;
    }

    boolean nativeDemux() { return demux != 0; }

    String codecName() {
        switch (codec) {
            case AV1: return "AV1";
            case AVC: return "H.264";
            case HEVC: return "HEVC";
            case VP9: return "VP9";
            case VP8: return "VP8";
            default: return "video";
        }
    }

    void seek(long targetUs) throws IOException {
        if (platform != null) platform.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        else if (!ReplaySoftwareVideo.nativeDemuxSeek(demux, targetUs)) throw new IOException("video_seek");
    }

    long peekSyncTime() throws IOException {
        if (platform != null) {
            return (platform.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? platform.getSampleTime() : -1;
        }
        int bytes = ReplaySoftwareVideo.nativeDemuxRead(demux, PEEK, metadata);
        if (bytes < -1) throw new IOException("video_packet");
        return bytes > 0 && metadata[1] != 0 ? metadata[0] : -1;
    }

    int read(ByteBuffer buffer) throws IOException {
        buffer.clear();
        if (platform != null) {
            if (Build.VERSION.SDK_INT >= 28) {
                long required = platform.getSampleSize();
                if (required > Integer.MAX_VALUE) throw new IOException("video_packet");
                if (required > buffer.capacity()) return (int) required;
            }
            int bytes = platform.readSampleData(buffer, 0);
            timeUs = platform.getSampleTime();
            return bytes;
        }
        int bytes = ReplaySoftwareVideo.nativeDemuxRead(demux, buffer, metadata);
        if (bytes < -1) throw new IOException("video_packet");
        timeUs = metadata[0];
        return bytes;
    }

    void advance() { if (platform != null) platform.advance(); }

    @Override public void close() {
        if (demux != 0) ReplaySoftwareVideo.nativeDemuxClose(demux);
        demux = 0;
        if (data != null) {
            try { data.close(); } catch (IOException ignored) {}
            data = null;
        }
        if (platform != null) platform.release();
        platform = null;
    }

    static int codecFor(String mime) {
        switch (mime) {
            case "video/hevc": return HEVC;
            case "video/avc": return AVC;
            case "video/x-vnd.on2.vp9": return VP9;
            case "video/av01": return AV1;
            case "video/x-vnd.on2.vp8": return VP8;
            default: return 0;
        }
    }

    private static ByteBuffer codecConfig(MediaFormat track, int codec) throws IOException {
        ByteBuffer first = track.getByteBuffer("csd-0");
        if (first == null || !first.hasRemaining()) return null;
        first = first.duplicate();
        // AVC: MediaExtractor commonly supplies separate Annex B SPS and PPS. An
        // AVCDecoderConfigurationRecord already contains both, including their sizes.
        boolean avcParts = codec == AVC && first.get(first.position()) != 1;
        ByteBuffer second = avcParts ? track.getByteBuffer("csd-1") : null;
        if (second != null) second = second.duplicate();
        long capacity = (long) first.remaining() + (second == null ? 0 : second.remaining()) + 8;
        if (capacity > 1024 * 1024) throw new IOException("codec_config");
        ByteBuffer config = ByteBuffer.allocateDirect((int) capacity);
        appendConfig(config, first, avcParts);
        if (second != null && second.hasRemaining()) appendConfig(config, second, true);
        config.flip();
        return config;
    }

    private static void appendConfig(ByteBuffer result, ByteBuffer data, boolean annexB) {
        if (annexB) {
            int i = data.position();
            boolean prefix = data.remaining() >= 3 && data.get(i) == 0 && data.get(i + 1) == 0 &&
                    (data.get(i + 2) == 1 || (data.remaining() >= 4 && data.get(i + 2) == 0 && data.get(i + 3) == 1));
            if (!prefix) result.putInt(1);
        }
        result.put(data);
    }

    static MediaDataSource openData(Context context, Uri uri, ReplayMediaGateway.Source source) throws IOException {
        if (uri != null) {
            AssetFileDescriptor descriptor = context.getContentResolver().openAssetFileDescriptor(uri, "r");
            if (descriptor == null) throw new IOException("video_source");
            try {
                long offset = descriptor.getStartOffset();
                long size = descriptor.getLength();
                return localData(new ParcelFileDescriptor.AutoCloseInputStream(descriptor.getParcelFileDescriptor()), offset, size);
            } catch (IOException | RuntimeException error) {
                descriptor.close();
                throw error;
            }
        }
        if (source instanceof ReplayMediaGateway.FileSource) {
            return localData(new FileInputStream(((ReplayMediaGateway.FileSource)source).file()),0,-1);
        }
        if (source == null) throw new IOException("video_source");
        if (source.playbackBuffer()!=null) return new ReplayDecoderInput(source);
        long known = source.knownSize();
        if (known <= 0) {
            try (ReplayMediaGateway.Reply head = source.open("bytes=0-0", false)) { known = head.representationSize(); }
        }
        if (known <= 0) throw new IOException("video_source_size");
        final long length = known;
        return new MediaDataSource() {
            private final byte[] window = new byte[256 * 1024];
            private long begin = -1;
            private int count;
            @Override public long getSize() { return length; }
            @Override public int readAt(long pos, byte[] buffer, int off, int size) throws IOException {
                if (size == 0) return 0;
                if (pos >= length) return -1;
                if (pos < 0) throw new IOException("video_range");
                if (begin < 0 || pos < begin || pos - begin >= count) {
                    int requested = (int)Math.min(window.length, length - pos);
                    long end = pos + requested - 1;
                    String expected = "bytes " + pos + "-" + end + "/" + length;
                    try (ReplayMediaGateway.Reply reply = source.open("bytes=" + pos + "-" + end, false)) {
                        if (reply.status != 206 || !expected.equals(reply.contentRange) || reply.length != requested || reply.body == null)
                            throw new IOException("video_range");
                        new DataInputStream(reply.body).readFully(window, 0, requested);
                    }
                    begin = pos;
                    count = requested;
                }
                int delta = (int)(pos - begin);
                int n = Math.min(size, count - delta);
                System.arraycopy(window, delta, buffer, off, n);
                return n;
            }
            @Override public void close() {}
        };
    }

    private static MediaDataSource localData(FileInputStream file, long offset, long known) throws IOException {
        final FileChannel channel = file.getChannel();
        final long length;
        try {
            length = known >= 0 ? known : channel.size() - offset;
            if (length <= 0) throw new IOException("video_source_size");
        } catch (IOException | RuntimeException failure) {
            file.close();
            throw failure;
        }
        return new MediaDataSource() {
            @Override public long getSize() { return length; }
            @Override public int readAt(long pos, byte[] bytes, int off, int count) throws IOException {
                if (count == 0) return 0;
                if (pos >= length) return -1;
                if (pos < 0) throw new IOException("video_range");
                int n = (int)Math.min(count, length - pos);
                return channel.read(ByteBuffer.wrap(bytes,off,n),offset + pos);
            }
            @Override public void close() throws IOException { file.close(); }
        };
    }
}
