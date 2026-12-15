package io.github.bilirec.localplayer;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CancellationException;

/** Supplies one selected stream even if the device extractor cannot identify its MP4 sample entry. */
final class ReplayExportAudioPackets implements AutoCloseable {
    private final MediaExtractor platform;
    private final MediaDataSource data;
    private final long demux;
    private final long[] packet = new long[5];
    final MediaFormat format;
    final long startUs, endUs;
    private final boolean opus;
    private long firstPacketUs = Long.MIN_VALUE;
    private long firstPacketDurationUs;
    long timeUs;

    ReplayExportAudioPackets(MediaExtractor source, MediaFormat format) {
        this.platform = source;
        this.format = format;
        data = null;
        demux = 0;
        startUs = 0;
        endUs = -1;
        opus = false;
    }

    static ReplayExportAudioPackets open(Context context, Uri uri) throws IOException {
        if (!ReplaySoftwareVideo.available()) return null;
        MediaDataSource data = ReplayVideoPackets.openData(context,uri,null);
        long handle = 0;
        boolean taken = false;
        try {
            handle = ReplaySoftwareVideo.nativeAudioOpen(data);
            if (handle == 0) return null;
            long[] info = ReplaySoftwareVideo.nativeAudioInfo(handle);
            if (info == null || info.length < 8) throw new IOException("无法读取录像音轨");
            byte[] config = ReplaySoftwareVideo.nativeDemuxConfig(handle);
            ReplayExportAudioPackets source = new ReplayExportAudioPackets(data,handle,info,config);
            taken = true;
            return source;
        } finally {
            if (!taken) {
                if (handle != 0) ReplaySoftwareVideo.nativeDemuxClose(handle);
                data.close();
            }
        }
    }

    private ReplayExportAudioPackets(MediaDataSource data, long demux, long[] info, byte[] config)
            throws IOException {
        this.data = data;
        this.demux = demux;
        platform = null;
        int codec = (int)info[0], rate = (int)info[1], channels = (int)info[2];
        String mime;
        switch (codec) {
            case 1: mime = ReplayAudioCompatibility.AAC; break;
            case 2: mime = "audio/mpeg"; break;
            case 3: mime = "audio/opus"; rate = 48000; break;
            case 4: mime = "audio/flac"; break;
            case 5: mime = "audio/ac3"; break;
            case 6: mime = "audio/eac3"; break;
            case 7: mime = "audio/mpeg-L2"; break;
            default: throw new IOException("源音轨格式无法写入 MP4，压制未输出无声成片");
        }
        if (rate <= 0 || channels <= 0) throw new IOException("无法读取录像音轨");
        format = MediaFormat.createAudioFormat(mime,rate,channels);
        startUs = Math.max(0,info[3]);
        endUs = info[4];
        opus = codec == 3;
        if (opus) {
            if (config == null || config.length < 19) throw new IOException("无法读取录像音轨");
            long delay = info[5] > 0 ? info[5] : (config[10] & 255) | ((config[11] & 255) << 8);
            format.setByteBuffer("csd-0",ByteBuffer.wrap(config));
            format.setByteBuffer("csd-1",nanoseconds(Math.round(delay * 1000000000d / rate)));
            format.setByteBuffer("csd-2",nanoseconds(info[6] > 0
                    ? Math.round(info[6] * 1000000000d / rate) : 80000000L));
        } else if (codec == 4 && config != null && config.length == 34) {
            // Android's FLAC decoder expects the file marker and complete STREAMINFO metadata block.
            ByteBuffer csd = ByteBuffer.allocate(42);
            csd.putInt(0x664c6143).putInt(0x80000022).put(config).flip();
            format.setByteBuffer("csd-0",csd);
        } else if (codec == 1 || codec == 4) {
            if (config == null || config.length == 0) throw new IOException("无法读取录像音轨");
            format.setByteBuffer("csd-0",ByteBuffer.wrap(config));
        }
    }

    private static ByteBuffer nanoseconds(long value) {
        ByteBuffer buffer = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder());
        buffer.putLong(value).flip();
        return buffer;
    }

    int read(ByteBuffer into) throws IOException {
        if (platform != null) {
            if (platform.getSampleTrackIndex() < 0) return -1;
            if ((platform.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
                throw new IOException("音视频内容受保护");
            timeUs = platform.getSampleTime();
            int n = platform.readSampleData(into,0);
            if (n <= 0 || n > into.capacity()) throw new IOException("无法读取录像音轨");
            platform.advance();
            return n;
        }
        int n = ReplaySoftwareVideo.nativeDemuxRead(demux,into,packet);
        if (n == -1) return -1;
        if (n <= 0 || n > into.capacity()) throw new IOException("无法读取录像音轨");
        timeUs = packet[0];
        if (firstPacketUs == Long.MIN_VALUE) {
            firstPacketUs = timeUs;
            firstPacketDurationUs = packet[2];
        }
        return n;
    }

    long decoderTimeUs() {
        if (platform != null) return Math.max(0,timeUs);
        // Android Opus applies its codec delay on the packet timestamped zero. Subsequent
        // packet times are already on the audible movie clock, including its pre-skip edit.
        if (opus) return timeUs == firstPacketUs ? 0 : Math.max(1,timeUs - startUs);
        return Math.max(0,timeUs - firstPacketUs);
    }

    long movieTimeUs(long decodedUs, int decodedFrames, int rate, String decoderName) {
        if (platform != null) return decodedUs;
        // Stagefright's legacy PV MP3 decoder returns a shortened first PCM block with the
        // original packet PTS. Account for the samples *already* removed before trimming
        // the MOV edit. Later packet PTS already include that interval.
        if (decodedUs == 0 && "OMX.google.mp3.decoder".equalsIgnoreCase(decoderName)
                && firstPacketDurationUs > 0) {
            long packetFrames = Math.round(firstPacketDurationUs * (double)rate / 1000000d);
            long omitted = Math.max(0,packetFrames - decodedFrames);
            return firstPacketUs + Math.round(omitted * 1000000d / rate);
        }
        return decodedUs + (opus ? startUs : firstPacketUs);
    }

    long copyAac(File file, ReplayEncoder.Progress progress) throws IOException {
        MediaMuxer out = new MediaMuxer(file.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int track = out.addTrack(format);
            out.start();
            ByteBuffer bytes = ByteBuffer.allocateDirect(1024 * 1024);
            MediaCodec.BufferInfo sample = new MediaCodec.BufferInfo();
            long first = -1, last = -1;
            for (;;) {
                if (progress.cancelled() || Thread.currentThread().isInterrupted()) throw new CancellationException();
                bytes.clear();
                int n = read(bytes);
                if (n < 0) break;
                if (timeUs < 0 || endUs >= 0 && timeUs >= endUs) continue;
                if (first < 0) first = timeUs;
                last = Math.max(last + 1,timeUs - first);
                sample.set(0,n,last,MediaCodec.BUFFER_FLAG_KEY_FRAME);
                out.writeSampleData(track,bytes,sample);
            }
            if (first < 0) throw new IOException("无法读取录像音轨");
            out.stop();
            return first;
        } finally {
            out.release();
        }
    }

    @Override public void close() throws IOException {
        if (demux != 0) ReplaySoftwareVideo.nativeDemuxClose(demux);
        if (data != null) data.close();
    }
}
