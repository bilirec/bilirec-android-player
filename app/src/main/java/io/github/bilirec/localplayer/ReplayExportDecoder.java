package io.github.bilirec.localplayer;

import android.content.Context;
import android.media.MediaCodec;
import android.net.Uri;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.CancellationException;

/** Pulls pictures in presentation order without the clock, frame skipping or size limits of playback. */
final class ReplayExportDecoder implements AutoCloseable {
    private static final int MAX_PACKET = 32 * 1024 * 1024;
    private final ReplayVideoPackets packets;
    private ByteBuffer packet = ByteBuffer.allocateDirect(128 * 1024);
    private int pendingBytes;
    private boolean pending, draining;
    private long handle;

    ReplayExportDecoder(Context context, Uri input, Surface surface, long startUs) throws IOException {
        packets = ReplayVideoPackets.open(context, input, null, null, true);
        try {
            packets.seek(startUs);
            if (startUs > 0) {
                // An open GOP can have leading pictures that refer to the previous GOP.
                // Decode that preroll too and let the exporter's presentation-time window trim it.
                long sync = packets.peekSyncTime();
                if (sync > 0) packets.seek(Math.max(0, sync - 1000));
            }
            ByteBuffer config = packets.config;
            int workers = Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors()));
            handle = ReplaySoftwareVideo.nativeOpen(surface, packets.codec, config,
                    config == null ? 0 : config.remaining(), packets.width, workers);
            if (handle == 0) throw new IOException("软件解码器无法打开录像视频轨");
        } catch (IOException | RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    String name() { return packets.codec == 4 ? "dav1d (AV1)" : "FFmpeg (" + packets.codecName() + ")"; }

    int next(MediaCodec.BufferInfo frame, ReplayEncoder.Progress progress) throws IOException {
        while (true) {
            if (progress.cancelled() || Thread.currentThread().isInterrupted()) throw new CancellationException();
            long pts = ReplaySoftwareVideo.nativeReceive(handle);
            if (pts >= 0) {
                frame.set(0, 1, pts, 0);
                return 0;
            }
            if (pts == ReplaySoftwareVideo.END) {
                frame.set(0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                return 0;
            }
            if (pts != ReplaySoftwareVideo.TRY_AGAIN || draining) throw new IOException("软件解码器未能读取下一帧");
            if (!pending) {
                pendingBytes = packets.read(packet);
                if (pendingBytes > packet.capacity()) {
                    if (pendingBytes > MAX_PACKET) throw new IOException("录像单帧数据过大");
                    packet = ByteBuffer.allocateDirect(pendingBytes);
                    continue;
                }
                pending = true;
            }
            int sent = ReplaySoftwareVideo.nativeSend(handle, pendingBytes < 0 ? null : packet,
                    Math.max(0, pendingBytes), packets.timeUs);
            if (sent < 0) throw new IOException("软件解码器无法读取这段视频数据");
            if (sent == 1) continue;
            draining = pendingBytes < 0 || sent == 2;
            if (!draining) packets.advance();
            pending = false;
        }
    }

    void render() throws IOException {
        if (ReplaySoftwareVideo.nativeRenderExport(handle, packets.width, packets.height) != 0)
            throw new SurfaceFailure();
    }

    void copyPicture(byte[] destination, int width, int height, int rotation) throws IOException {
        if (ReplaySoftwareVideo.nativeCopyI420(handle, destination, width, height, rotation) != 0)
            throw new IOException("无法转换软件解码画面");
    }

    static final class SurfaceFailure extends IOException {
        SurfaceFailure() { super("无法将软件解码画面送入合成器"); }
    }

    @Override public void close() {
        if (handle != 0) ReplaySoftwareVideo.nativeClose(handle);
        handle = 0;
        packets.close();
    }
}
