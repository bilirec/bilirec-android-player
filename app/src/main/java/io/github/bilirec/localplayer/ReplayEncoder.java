package io.github.bilirec.localplayer;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.util.Range;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;

/** Encodes independently decodable AVC segments and assembles them with the original audio. */
public final class ReplayEncoder {
    private static final String AVC = "video/avc";
    private static final String TAG = "ReplayEncoder";
    private static final long CODEC_STALL_MS = 20000;
    private static final int MAX_SAMPLE_SIZE = 16 * 1024 * 1024;
    private static final int SURFACE = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface;
    private static final int PLANAR = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar;
    private static final int FLEXIBLE = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible;
    private static final int SEMIPLANAR = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar;

    private enum FormatMode {
        THROUGHPUT, STANDARD, COMPATIBLE, COMPATIBLE_THROUGHPUT, DETAIL_THROUGHPUT, DETAIL;

        boolean detail() { return this == DETAIL_THROUGHPUT || this == DETAIL; }
    }

    public interface Progress {
        boolean cancelled();
        void update(float fraction);
        default void codec(String encoder, String decoder, String compositor,
                           boolean hardwareEncoder, boolean hardwareDecoder) {}
        default void negotiated(String mode, int color) {}
        default void outputFormat(int width, int height, int fps, int bitrate) {}
        default void outputPolicy(String bitrateMode, int sourceFps, int fpsLimit) {}
        default void scheduling(boolean parallel) {}
        default void convertingAudio() {}
        default void pipelineFailure(String stage, String codec, String reason) {}
    }

    public static final class Info {
        public final long durationUs;
        public final int width, height, rotation, frameRate, videoBitrateBps;
        private final int measuredRate;
        final long extractorShiftUs;
        final boolean bundledDecoder;

        Info(long durationUs, int width, int height, int rotation, int frameRate, int measuredRate,
             int videoBitrateBps) {
            this(durationUs,width,height,rotation,frameRate,measuredRate,videoBitrateBps,0);
        }

        private Info(long durationUs, int width, int height, int rotation, int frameRate, int measuredRate,
                     int videoBitrateBps, long extractorShiftUs) {
            this(durationUs,width,height,rotation,frameRate,measuredRate,videoBitrateBps,extractorShiftUs,false);
        }

        private Info(long durationUs, int width, int height, int rotation, int frameRate, int measuredRate,
                     int videoBitrateBps, long extractorShiftUs, boolean bundledDecoder) {
            this.durationUs = durationUs;
            this.width = width;
            this.height = height;
            this.rotation = rotation;
            this.frameRate = frameRate;
            this.measuredRate = measuredRate;
            this.videoBitrateBps = videoBitrateBps;
            this.extractorShiftUs = extractorShiftUs;
            this.bundledDecoder = bundledDecoder;
        }
    }

    private ReplayEncoder() {}

    static final class CodecTimeout extends IOException {
        CodecTimeout(String message) { super(message); }
    }

    private static final class DetailProfileRejected extends IOException {
        final String codec;

        DetailProfileRejected(String codec, String message) {
            super(message);
            this.codec = codec;
        }
    }

    static final class FrameCountMismatch extends IOException {
        final boolean surface;
        FrameCountMismatch(String codec, boolean surface, int submitted, int written) {
            super(codec + " 没有保留提交的视频帧数（提交 " + submitted + "，写入 " + written + "）");
            this.surface = surface;
        }
    }

    static boolean canRetrySerial(Throwable failure) {
        for (Throwable e = failure; e != null; e = e.getCause()) {
            if (e instanceof CodecTimeout || e instanceof SurfacePrefetchFailure || e instanceof EncoderStateFailure) return true;
            if (e instanceof MediaCodec.CodecException) {
                MediaCodec.CodecException codec = (MediaCodec.CodecException) e;
                return codec.isRecoverable() || codec.isTransient();
            }
        }
        return false;
    }

    private static MediaExtractor open(Context context, Uri uri) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(context, uri, null);
            return extractor;
        } catch (IOException | RuntimeException e) {
            extractor.release();
            throw e;
        }
    }

    private static int findTrack(MediaExtractor extractor, String prefix) {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            String type = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (type != null && type.startsWith(prefix)) return i;
        }
        return -1;
    }

    private static int getInt(MediaFormat format, String key, int otherwise) {
        try {
            return format.containsKey(key) ? format.getInteger(key) : otherwise;
        } catch (ClassCastException e) {
            return otherwise;
        }
    }

    public static Info probe(Context context, Uri video) throws IOException {
        return probe(context, video, false);
    }

    public static Info probe(Context context, Uri video, boolean measureVideoRate) throws IOException {
        return probe(context, video, measureVideoRate, false);
    }

    static Info probe(Context context, Uri video, boolean measureVideoRate, boolean surveyCadence) throws IOException {
        return probe(context, video, measureVideoRate, surveyCadence, true);
    }

    static Info probe(Context context, Uri video, boolean measureVideoRate, boolean surveyCadence,
                      boolean applyLeadingEdits) throws IOException {
        try {
            return probePlatform(context, video, measureVideoRate, surveyCadence, applyLeadingEdits);
        } catch (IOException | IllegalArgumentException | IllegalStateException platformError) {
            if (Thread.currentThread().isInterrupted() || !ReplaySoftwareVideo.available())
                throw new IOException(platformError.getMessage(), platformError);
            try (ReplayVideoPackets packets = ReplayVideoPackets.open(context, video, null, null, true)) {
                long duration = packets.videoEndUs > 0 ? packets.videoEndUs : packets.durationUs;
                if (packets.width < 16 || packets.height < 16 || duration <= 0)
                    throw new IOException("无法确定这段录像的大小或时长");
                // A platform extractor can expose valid compressed samples and codec configuration
                // but omit the track geometry or duration. Keep that device's decoder usable.
                long first = platformSampleTime(context, video, packets.codec);
                ReplayMp4AudioIndex.VideoRate rate = measureVideoRate
                        ? mp4VideoRate(context, video, 0, duration, first >= 0 && surveyCadence) : null;
                long shift = 0;
                if (first >= 0 && rate != null && (!rate.hasLeadingEdit() || applyLeadingEdits)) {
                    shift = rate.extractorShiftUs(first);
                    duration = rate.presentationDurationUs(first, duration);
                }
                int fps = packets.averageFps > 0 ? packets.averageFps : rate == null ? 0 : rate.framesPerSecond;
                return new Info(duration, packets.width, packets.height, packets.rotation, fps, fps,
                        rate == null ? 0 : rate.bitrate, shift, first < 0);
            } catch (IOException | RuntimeException | LinkageError unavailable) {
                platformError.addSuppressed(unavailable);
                throw new IOException(platformError.getMessage(), platformError);
            }
        }
    }

    private static long platformSampleTime(Context context, Uri video, int packetCodec) {
        MediaExtractor extractor = null;
        try {
            extractor = open(context, video);
            int track = findTrack(extractor, "video/");
            if (track < 0) return -1;
            String mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME);
            if (mime == null || ReplayVideoPackets.codecFor(mime) != packetCodec ||
                    supportedCodecs(mime, false, true, "").isEmpty()) return -1;
            extractor.selectTrack(track);
            return extractor.getSampleTime();
        } catch (IOException | RuntimeException unavailable) {
            return -1;
        } finally {
            if (extractor != null) extractor.release();
        }
    }

    private static Info probePlatform(Context context, Uri video, boolean measureVideoRate, boolean surveyCadence,
                                      boolean applyLeadingEdits) throws IOException {
        MediaExtractor extractor = open(context, video);
        try {
            int track = findTrack(extractor, "video/");
            if (track < 0) throw new IOException("录制文件里没有视频轨");
            MediaFormat format = extractor.getTrackFormat(track);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime == null || supportedCodecs(mime, false, true, "").isEmpty())
                throw new IOException("本机没有能够打开该视频的解码器");
            long duration = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0;
            int width = getInt(format, MediaFormat.KEY_WIDTH, 0);
            int height = getInt(format, MediaFormat.KEY_HEIGHT, 0);
            int rotation = getInt(format, MediaFormat.KEY_ROTATION, 0);
            int rate = getInt(format, MediaFormat.KEY_FRAME_RATE, 0);
            if (width < 16 || height < 16 || duration <= 0) {
                throw new IOException("无法确定这段录像的大小或时长");
            }
            // Preserve the common cadence across a VFR hold. The sample-table average
            // also resolves near-integer rates whose timestamp gaps alternate by a millisecond.
            extractor.selectTrack(track);
            long firstSampleUs = extractor.getSampleTime(), extractorShiftUs = 0;
            if (firstSampleUs < 0) throw new IOException("此录像分段没有可解码的视频画面");
            int sampled = estimateFrameRate(extractor, duration, surveyCadence);
            int measured = surveyCadence && sampled > 0 ? sampled : Math.max(rate, sampled);
            int bitrate = 0;
            if (measureVideoRate) {
                ReplayMp4AudioIndex.VideoRate exact = mp4VideoRate(context, video,
                        getInt(format, MediaFormat.KEY_TRACK_ID, 0), duration, surveyCadence);
                if (exact != null) {
                    bitrate = exact.bitrate;
                    measured = Math.max(measured, exact.framesPerSecond);
                    if (applyLeadingEdits || !exact.hasLeadingEdit()) {
                        extractorShiftUs = exact.extractorShiftUs(firstSampleUs);
                        duration = exact.presentationDurationUs(firstSampleUs, duration);
                    }
                } else {
                    bitrate = getInt(format, MediaFormat.KEY_BIT_RATE, 0);
                    if (bitrate <= 0 && Build.VERSION.SDK_INT >= 28) bitrate = sampleVideoRate(extractor, duration);
                }
            }
            return new Info(duration, width, height, (rotation % 360 + 360) % 360, rate, measured, bitrate, extractorShiftUs);
        } finally {
            extractor.release();
        }
    }

    private static ReplayMp4AudioIndex.VideoRate mp4VideoRate(Context context, Uri video,
                                                            int trackId, long duration, boolean checkEdit) throws IOException {
        try (AssetFileDescriptor descriptor = context.getContentResolver().openAssetFileDescriptor(video, "r")) {
            if (descriptor == null) return null;
            try (FileInputStream input = descriptor.createInputStream()) {
                FileChannel channel = input.getChannel();
                long start = descriptor.getStartOffset();
                long declared = descriptor.getDeclaredLength();
                long length = declared >= 0 ? declared : channel.size() - start;
                return ReplayMp4AudioIndex.videoRate(ReplayMp4AudioIndex.local(channel, start, length),
                        trackId, duration, checkEdit);
            }
        } catch (IOException | RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("压制已暂停");
            return null;
        }
    }

    // The video track is already selected by estimateFrameRate. For containers without
    // a usable sample table, measure short windows instead of scanning the whole movie.
    private static int sampleVideoRate(MediaExtractor extractor, long duration) {
        long totalBytes = 0;
        double totalUs = 0;
        try {
            for (int window = 1; window <= 3; window++) {
                extractor.seekTo(duration / 4 * window, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                long start = Long.MAX_VALUE, end = -1, bytes = 0;
                int samples = 0;
                for (; samples < 120 && !Thread.currentThread().isInterrupted(); samples++) {
                    long time = extractor.getSampleTime(), size = extractor.getSampleSize();
                    if (time < 0 || size < 0) break;
                    start = Math.min(start, time);
                    end = Math.max(end, time);
                    bytes += size;
                    if (!extractor.advance()) {
                        samples++;
                        break;
                    }
                }
                if (samples > 1 && end > start) {
                    totalBytes += bytes;
                    totalUs += (end - start) * ((double)samples / (samples - 1));
                }
            }
        } catch (RuntimeException failure) {
            return 0;
        }
        long bitrate = totalUs == 0 ? 0 : Math.round(totalBytes * 8_000_000d / totalUs);
        return bitrate > 0 && bitrate <= Integer.MAX_VALUE ? (int)bitrate : 0;
    }

    // Some recording stations omit the nominal rate. Sort presentation times to handle B-frames,
    // then use the median interval so an opening pause does not halve the estimate.
    private static int estimateFrameRate(MediaExtractor extractor, long duration, boolean surveyCadence) {
        int rate = cadenceWindow(extractor, surveyCadence);
        if (surveyCadence && duration > 5_000_000) {
            // A still opening can conceal the main recording's cadence.
            for (long point : new long[]{duration / 2, duration * 3 / 4}) {
                extractor.seekTo(point, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                rate = Math.max(rate, cadenceWindow(extractor, true));
            }
        }
        return rate;
    }

    private static int cadenceWindow(MediaExtractor extractor, boolean surveyCadence) {
        long[] times = new long[96];
        int count = 0;
        while (count < times.length && extractor.getSampleTime() >= 0) {
            times[count++] = extractor.getSampleTime();
            if (!extractor.advance()) break;
        }
        if (count < 3) return 0;
        Arrays.sort(times, 0, count);
        int gaps = 0;
        for (int i = 1; i < count; i++) {
            long gap = times[i] - times[i - 1];
            if (gap > 0) times[gaps++] = gap;
        }
        if (gaps == 0) return 0;
        Arrays.sort(times, 0, gaps);
        long median = times[gaps / 2];
        if (!surveyCadence) return Math.max(1, Math.min(240, (int) Math.round(1_000_000d / median)));
        // Millisecond time bases alternate 16/17 ms at 60 fps. Average the normal
        // intervals around the median without folding long holds or jitter spikes into it.
        long normalUs = 0;
        int normal = 0;
        for (int i = 0; i < gaps; i++) {
            if (times[i] >= median * .75 && times[i] <= median * 1.25) {
                normalUs += times[i];
                normal++;
            }
        }
        return normal < 4 ? 0 : Math.max(1, Math.min(240, (int)Math.round(normal * 1_000_000d / normalUs)));
    }

    private static JSONObject options(JSONObject overlay) {
        JSONObject options = overlay == null ? null : overlay.optJSONObject("options");
        return options == null ? new JSONObject() : options;
    }

    private static boolean originalVideo(JSONObject options) {
        return options.optInt("engineVersion") >= 11 && "original".equals(options.optString("quality"));
    }

    private static int frameRateLimit(JSONObject options) {
        int engine = options.optInt("engineVersion");
        String quality = options.optString("quality", engine >= 4 ? "high" : "balanced");
        if ("fast".equals(quality)) return 24;
        if (!"high".equals(quality)) return 30;
        return engine < 4 ? 60 : Math.max(1, Math.min(240, options.optInt("maxFps", engine == 4 ? 120 : 60)));
    }

    private static final class PictureFormat {
        final int width, height, fps;

        PictureFormat(int width, int height, int fps) {
            this.width = width;
            this.height = height;
            this.fps = fps;
        }
    }

    // Stay inside the selected codec's advertised dimensions and rates.
    private static MediaFormat encoderFormat(MediaCodec codec, Info info, JSONObject options,
                                             boolean useSurface)
            throws IOException {
        return encoderFormat(codec, info, options, useSurface ? SURFACE : PLANAR, FormatMode.STANDARD);
    }

    private static MediaFormat encoderFormat(MediaCodec codec, Info info, JSONObject options,
                                             int color, FormatMode mode) throws IOException {
        MediaCodecInfo.CodecCapabilities caps = codec.getCodecInfo().getCapabilitiesForType(AVC);
        return encoderFormat(caps, info, options, color, mode,
                pictureFormat(caps.getVideoCapabilities(), info, options, color == SURFACE));
    }

    private static PictureFormat pictureFormat(MediaCodecInfo.VideoCapabilities video, Info info,
                                               JSONObject options, boolean useSurface) throws IOException {
        boolean swap = info.rotation == 90 || info.rotation == 270;
        int sourceWidth = swap ? info.height : info.width;
        int sourceHeight = swap ? info.width : info.height;
        int engine = options.optInt("engineVersion");
        boolean modern = engine >= 4;
        if (engine >= 15 && options.has("codecFps")) {
            int w = options.optInt("codecWidth"), h = options.optInt("codecHeight"), fps = options.optInt("codecFps");
            if (!video.areSizeAndRateSupported(w,h,fps)) throw new IOException("编码器无法沿用已完成分段的尺寸和帧率");
            return new PictureFormat(w,h,fps);
        }
        if (originalVideo(options)) {
            if (info.measuredRate <= 0) throw new IOException("无法确认原视频的帧率");
            if (!video.areSizeAndRateSupported(sourceWidth, sourceHeight, info.measuredRate)) {
                throw new IOException("此编码器无法保留原分辨率和帧率");
            }
            return new PictureFormat(sourceWidth, sourceHeight, info.measuredRate);
        }
        int sizeSetting = options.optInt("maxHeight", modern ? 0 : 1080);
        int maximumHeight = sizeSetting == 0 ? sourceHeight : Math.min(1440, Math.max(240, sizeSetting));
        int ceiling = frameRateLimit(options);
        if (!useSurface) {
            maximumHeight = Math.min(720, maximumHeight);
            if (engine < 15) ceiling = Math.min(30, ceiling);
        }
        int inputRate = modern ? info.measuredRate : info.frameRate;
        int frameRate = inputRate > 0 ? Math.min(inputRate, ceiling) : modern ? Math.min(30, ceiling) : ceiling;
        double scale = Math.min(1, (double) maximumHeight / sourceHeight);
        // Preserve both sides of unusual aspect ratios within mobile encoder limits.
        if (!useSurface) scale = Math.min(scale, 1280.0 / sourceWidth);
        else if (sizeSetting != 0) scale = Math.min(scale, 2560.0 / sourceWidth);
        for (int attempt = 0; attempt < 12; attempt++, scale *= .82) {
            int w = aligned(sourceWidth * scale, Math.max(2, video.getWidthAlignment()));
            int h = aligned(sourceHeight * scale, Math.max(2, video.getHeightAlignment()));
            if (w < 16 || h < 16) break;
            if (!video.isSizeSupported(w, h)) continue;
            if (modern) {
                int limit = video.getSupportedFrameRatesFor(w, h).getUpper().intValue();
                int candidate = Math.min(frameRate, limit);
                if (candidate > 0 && video.areSizeAndRateSupported(w, h, candidate)) {
                    return new PictureFormat(w, h, candidate);
                }
            }
            for (int rate : new int[]{frameRate, Math.min(frameRate,30),
                    Math.min(frameRate,24), Math.min(frameRate,15)}) {
                if (video.areSizeAndRateSupported(w, h, rate)) {
                    return new PictureFormat(w, h, rate);
                }
            }
        }
        throw new IOException("本机的 AVC 编码器不支持这段录像的尺寸");
    }

    private static MediaFormat encoderFormat(MediaCodecInfo.CodecCapabilities caps, Info info, JSONObject options,
                                             int color, FormatMode mode, PictureFormat picture) throws IOException {
        boolean compatible = mode == FormatMode.COMPATIBLE || mode == FormatMode.COMPATIBLE_THROUGHPUT;
        boolean swap = info.rotation == 90 || info.rotation == 270;
        int sourceWidth = swap ? info.height : info.width, sourceHeight = swap ? info.width : info.height;
        int engine = options.optInt("engineVersion");
        boolean modern = engine >= 4;
        int inputRate = modern ? info.measuredRate : info.frameRate;
        int width = picture.width, height = picture.height, actualRate = picture.fps;
        String quality = options.optString("quality", modern ? "high" : "balanced");

        int requested = engine >= 9 ? options.optInt("videoBitrateBps", 0) : 0;
        if (engine >= 9 && engine < 15 && requested <= 0 && width == sourceWidth && height == sourceHeight && actualRate == inputRate) {
            requested = info.videoBitrateBps;
        }
        int bitRate = requested;
        if (requested <= 0) {
            boolean high = "high".equals(quality) || originalVideo(options);
            double bitsPerPixel = high ? .20 : "fast".equals(quality) ? .10 : .15;
            int automatic = (int)(width * (double)height * actualRate * bitsPerPixel);
            int ceilingBps = modern && high ? 80_000_000 : 22_000_000;
            int standardRate = Math.max(320000, Math.min(ceilingBps, automatic));
            bitRate = engine >= 15 ? (int)Math.round(standardRate * .66) : standardRate;
        }
        bitRate = caps.getVideoCapabilities().getBitrateRange().clamp(bitRate);
        MediaFormat format = MediaFormat.createVideoFormat(AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, color);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, actualRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, engine >= 10 && !compatible && !"fast".equals(quality) ? 4 : 2);
        if (Build.VERSION.SDK_INT >= 29) format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        if (!compatible) {
            MediaCodecInfo.EncoderCapabilities encoder = caps.getEncoderCapabilities();
            int cbr = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR;
            int vbr = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR;
            // Android 12+ may override low target bitrates with a minimum quality floor in VBR.
            if (requested > 0 && encoder.isBitrateModeSupported(cbr)) format.setInteger(MediaFormat.KEY_BITRATE_MODE, cbr);
            else if (encoder.isBitrateModeSupported(vbr)) format.setInteger(MediaFormat.KEY_BITRATE_MODE, vbr);
            else if (engine >= 15 && encoder.isBitrateModeSupported(cbr)) format.setInteger(MediaFormat.KEY_BITRATE_MODE, cbr);
        }
        if (mode.detail()) {
            int profile = detailProfile(caps);
            if (profile == 0) throw new IOException("编码器不支持任务选定的 AVC 配置");
            format.setInteger(MediaFormat.KEY_PROFILE, profile);
        // Keep Baseline on older devices where the no-B-frame setting is unavailable.
        } else if (!compatible || Build.VERSION.SDK_INT < 29) {
            for (MediaCodecInfo.CodecProfileLevel level : caps.profileLevels) {
                if (level.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline) {
                    format.setInteger(MediaFormat.KEY_PROFILE, level.profile);
                    break;
                }
            }
        }
        if (!compatible && options.optBoolean("throttle")) format.setInteger(MediaFormat.KEY_PRIORITY, 1);
        return format;
    }

    private static int detailProfile(MediaCodecInfo.CodecCapabilities caps) {
        int profile = 0;
        for (MediaCodecInfo.CodecProfileLevel level : caps.profileLevels) {
            switch (level.profile) {
                case MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh:
                    return level.profile;
                case MediaCodecInfo.CodecProfileLevel.AVCProfileHigh:
                    profile = level.profile;
                    break;
                case MediaCodecInfo.CodecProfileLevel.AVCProfileMain:
                    if (profile == 0) profile = level.profile;
                    break;
                default:
                    break;
            }
        }
        return profile;
    }

    private static int aligned(double pixels, int alignment) {
        return ((int) pixels / alignment) * alignment;
    }

    private static MediaCodec planarEncoder() throws IOException {
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!info.isEncoder()) continue;
            MediaCodecInfo.CodecCapabilities caps;
            try {
                caps = info.getCapabilitiesForType(AVC);
            } catch (IllegalArgumentException differentType) {
                continue;
            }
            for (int format : caps.colorFormats) {
                if (format == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) {
                    return MediaCodec.createByCodecName(info.getName());
                }
            }
        }
        throw new IOException("这台设备没有支持离线合成的 AVC 编码器");
    }

    private static final class Pipeline {
        MediaCodec encoder, decoder;
        ReplayGl gl;
        ReplayYuv yuv;
        MediaFormat format;
        String encoderName, decoderName;
        FormatMode mode;
        int color;
        int firstInput = -1;

        void close() {
            releaseCodec(decoder);
            if (gl != null) gl.close();
            if (yuv != null) yuv.close();
            releaseCodec(encoder);
        }
    }

    private static boolean hardware(MediaCodecInfo codec) {
        if (Build.VERSION.SDK_INT >= 29) return codec.isHardwareAccelerated();
        String name = codec.getName().toLowerCase(Locale.ROOT);
        // Older Android exposes names only. Known vendor prefixes are the best available signal.
        if (name.startsWith("c2.")) return !name.startsWith("c2.android.") && !name.startsWith("c2.google.")
                && !name.startsWith("c2.ffmpeg.") && !name.contains(".sw.");
        return name.startsWith("omx.") && !name.startsWith("omx.google.")
                && !name.startsWith("omx.ffmpeg.") && !name.contains(".sw.")
                && !name.startsWith("omx.pv.") && !name.startsWith("omx.android.");
    }

    private static List<MediaCodecInfo> supportedCodecs(String mime, boolean encoder, boolean advanced, String pinned) {
        List<MediaCodecInfo> result = new ArrayList<>();
        int kind = advanced ? MediaCodecList.ALL_CODECS : MediaCodecList.REGULAR_CODECS;
        for (MediaCodecInfo info : new MediaCodecList(kind).getCodecInfos()) {
            if (!pinned.isEmpty() && !info.getName().equals(pinned)) continue;
            if (info.isEncoder() != encoder || !advanced && alias(info)) continue;
            try {
                MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(mime);
                if (advanced && (caps.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)
                        || caps.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_TunneledPlayback))) continue;
                result.add(info);
            } catch (IllegalArgumentException differentMime) {
                // This codec does not handle the current track type.
            }
        }
        result.sort(Comparator.comparingInt(info -> (hardware(info) ? 0 : 2) + (advanced && alias(info) ? 1 : 0)));
        return result;
    }

    private static boolean alias(MediaCodecInfo info) {
        return Build.VERSION.SDK_INT >= 29 && info.isAlias();
    }

    private static void preferThroughput(MediaFormat format, MediaCodec codec, int width, int height, int fps,
                                         boolean parallel) {
        if (fps <= 0 || !hardware(codec.getCodecInfo())) return;
        try {
            String type = format.getString(MediaFormat.KEY_MIME);
            MediaCodecInfo.VideoCapabilities caps =
                    codec.getCodecInfo().getCapabilitiesForType(type).getVideoCapabilities();
            double upper = caps.getSupportedFrameRatesFor(width, height).getUpper();
            int desired = (int) Math.min(parallel ? 960 : 120, upper);
            if (desired > fps) {
                // The processing rate is a resource planning hint. It does not change playback FPS.
                format.setFloat(MediaFormat.KEY_OPERATING_RATE, desired);
            }
        } catch (IllegalArgumentException noAdvertisedRate) {
            // A byte-buffer or rotated decoder format may have different stride restrictions.
        }
    }

    private static void startDecoder(Pipeline pipeline, MediaExtractor extractor, int track,
                                     String sourceType, String pinned, boolean turbo, boolean advanced, boolean parallel,
                                     boolean originalFrames, Progress progress, HashSet<String> rejectedDecoders, Info picture) throws IOException {
        List<MediaCodecInfo> candidates = supportedCodecs(sourceType, false, advanced, pinned);
        Exception failure = null;
        for (MediaCodecInfo candidate : candidates) {
            if (rejectedDecoders.contains(candidate.getName())) continue;
            boolean hinted = turbo && hardware(candidate);
            boolean retainSurfaceFrames = pipeline.gl != null && Build.VERSION.SDK_INT >= 29 &&
                    (originalFrames || parallel && hinted);
            for (int attempt = 0; attempt < (hinted || originalFrames && retainSurfaceFrames ? 2 : 1); attempt++) {
                MediaCodec decoder = null;
                try {
                    decoder = MediaCodec.createByCodecName(candidate.getName());
                    MediaFormat source = extractor.getTrackFormat(track);
                    source.setInteger(MediaFormat.KEY_ROTATION, 0);
                    if (getInt(source, MediaFormat.KEY_WIDTH, 0) < 16) source.setInteger(MediaFormat.KEY_WIDTH, picture.width);
                    if (getInt(source, MediaFormat.KEY_HEIGHT, 0) < 16) source.setInteger(MediaFormat.KEY_HEIGHT, picture.height);
                    if (retainSurfaceFrames && attempt == 0)
                        source.setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 0);
                    if (pipeline.gl == null) source.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
                    if (hinted && attempt == 0) preferThroughput(source, decoder,
                            getInt(source, MediaFormat.KEY_WIDTH, 0), getInt(source, MediaFormat.KEY_HEIGHT, 0),
                            getInt(source, MediaFormat.KEY_FRAME_RATE, 30), parallel);
                    decoder.configure(source, pipeline.gl == null ? null : pipeline.gl.decoderSurface(), null, 0);
                    decoder.start();
                    pipeline.decoder = decoder;
                    pipeline.decoderName = candidate.getName();
                    return;
                } catch (IOException | RuntimeException rejected) {
                    failure = rejected;
                    releaseCodec(decoder);
                    if (advanced && hardware(candidate)) {
                        progress.pipelineFailure("decoder", candidate.getName(), diagnostic(rejected));
                    }
                }
            }
        }
        throw new NoSystemDecoder(failure);
    }

    private static final class EncoderChoice {
        final MediaCodecInfo codec;
        final int color;
        final int rank;
        final boolean advertised;
        PictureFormat picture;
        double achievableFps;

        EncoderChoice(MediaCodecInfo codec, int color, boolean advertised) {
            this.codec = codec;
            this.color = color;
            this.advertised = advertised;
            int path = color == SURFACE ? (advertised ? 0 : 1)
                    : color == FLEXIBLE ? 2 : color == SEMIPLANAR ? 3 : 4;
            rank = (hardware(codec) ? 0 : 8) + path;
        }
    }

    private static void rankPictureFormats(List<EncoderChoice> choices, Info info, JSONObject settings) {
        choices.removeIf(choice -> {
            MediaCodecInfo.VideoCapabilities video = choice.codec.getCapabilitiesForType(AVC).getVideoCapabilities();
            try {
                choice.picture = pictureFormat(video, info, settings, choice.color == SURFACE);
            } catch (IOException | RuntimeException unavailable) {
                return true;
            }
            if (choice.rank < 8) {
                try {
                    Range<Double> rates = video.getAchievableFrameRatesFor(choice.picture.width, choice.picture.height);
                    if (rates != null) choice.achievableFps = rates.getLower();
                } catch (IllegalArgumentException unavailable) {
                    // Keep the device's preferred codec order when performance data is unavailable.
                }
            }
            return false;
        });
        Comparator<EncoderChoice> order = Comparator.<EncoderChoice>comparingLong(c -> (long)c.picture.width * c.picture.height).reversed()
                .thenComparing(Comparator.<EncoderChoice>comparingInt(c -> c.picture.fps).reversed())
                .thenComparingInt(c -> c.rank).thenComparingInt(c -> alias(c.codec) ? 1 : 0)
                .thenComparing(Comparator.<EncoderChoice>comparingDouble(c -> c.achievableFps).reversed());
        int desiredFps = Math.min(frameRateLimit(settings), info.measuredRate);
        if (settings.optInt("engineVersion") >= 15 && "high".equals(settings.optString("quality","high")) && desiredFps > 30) {
            // Compare negotiated choices before accepting a path that caps a high-rate source at 30.
            order = Comparator.<EncoderChoice>comparingInt(c -> c.picture.fps >= desiredFps ? 0 : 1).thenComparing(order);
        }
        choices.sort(order);
        if (settings.optInt("engineVersion") >= 15 && !settings.has("codecFps") && desiredFps > 30
                && "high".equals(settings.optString("quality","high"))) {
            // Some devices advertise the higher rate but reject configure(). Retain
            // a lower-rate path only after all negotiated high-rate choices were attempted.
            int primaryCount = choices.size();
            for (int i = 0; i < primaryCount; i++) {
                EncoderChoice primary = choices.get(i);
                PictureFormat picture = primary.picture;
                if (picture.fps <= 30 || !primary.codec.getCapabilitiesForType(AVC).getVideoCapabilities()
                        .areSizeAndRateSupported(picture.width,picture.height,30)) continue;
                EncoderChoice fallback = new EncoderChoice(primary.codec,primary.color,primary.advertised);
                fallback.picture = new PictureFormat(picture.width,picture.height,30);
                choices.add(fallback);
            }
        }
    }

    private static List<EncoderChoice> encoderChoices(boolean advanced, String pinnedEncoder, String pinnedCompositor,
                                                      int pinnedColor) {
        List<EncoderChoice> choices = new ArrayList<>();
        int[] inputs = advanced ? new int[]{SURFACE, FLEXIBLE, SEMIPLANAR, PLANAR} : new int[]{SURFACE, PLANAR};
        for (MediaCodecInfo codec : supportedCodecs(AVC, true, advanced, pinnedEncoder)) {
            MediaCodecInfo.CodecCapabilities caps = codec.getCapabilitiesForType(AVC);
            for (int input : inputs) {
                if (pinnedColor != 0 && input != pinnedColor) continue;
                if (!pinnedCompositor.isEmpty() && !(input == SURFACE ? "EGL" : "YUV").equals(pinnedCompositor)) continue;
                if (input == SEMIPLANAR && !hardware(codec)) continue;
                boolean advertised = false;
                for (int available : caps.colorFormats) if (input == available) { advertised = true; break; }
                if (advertised || advanced && input == SURFACE && hardware(codec)) {
                    choices.add(new EncoderChoice(codec, input, advertised));
                }
            }
        }
        choices.sort(Comparator.comparingInt((EncoderChoice choice) -> choice.rank)
                .thenComparingInt(choice -> advanced && alias(choice.codec) ? 1 : 0));
        return choices;
    }

    private static Pipeline startPipeline(MediaExtractor extractor, int track, String sourceType, Info info,
                                          JSONObject overlay, long startUs, long endUs, Progress progress,
                                          boolean allowDetail, boolean requireBuffers, Bitmap boardingBadge, ReplayFonts.Faces fonts,
                                          HashSet<String> rejectedDecoders, HashSet<String> rejectedEncoderInputs, boolean bundled)
            throws IOException {
        JSONObject settings = options(overlay);
        int engine = settings.optInt("engineVersion");
        boolean advanced = engine >= 3;
        boolean parallel = engine >= 4;
        boolean turbo = !settings.optBoolean("throttle");
        boolean strictPicture = originalVideo(settings);
        if (strictPicture && info.measuredRate <= 0) throw new IOException("无法确认原视频的帧率");
        String pinnedEncoder = settings.optString("codecEncoder");
        String pinnedDecoder = settings.optString("codecDecoder");
        if (rejectedDecoders.contains(pinnedDecoder)) pinnedDecoder="";
        String pinnedCompositor = settings.optString("codecCompositor");
        String pinnedMode = advanced ? settings.optString("codecMode") : "";
        int pinnedColor = advanced ? settings.optInt("codecColor") : 0;
        Exception failure = null;
        NoSystemDecoder decoderFailure = null;
        List<EncoderChoice> choices = encoderChoices(advanced, pinnedEncoder, requireBuffers ? "YUV" : pinnedCompositor,
                requireBuffers ? 0 : pinnedColor);
        if (engine >= 11) rankPictureFormats(choices, info, settings);
        if (advanced && pinnedEncoder.isEmpty() && (choices.isEmpty() || !hardware(choices.get(0).codec))) {
            progress.pipelineFailure("catalog", "H.264", "系统未报告可用的硬件编码器");
        }
        for (EncoderChoice choice : choices) {
            boolean surface = choice.color == SURFACE;
            String candidate = choice.codec.getName();
            if (rejectedEncoderInputs.contains(candidate + "/" + choice.color)) continue;
            checkCancelled(progress);
            boolean hinted = turbo && hardware(choice.codec);
            MediaCodecInfo.CodecCapabilities caps = choice.codec.getCapabilitiesForType(AVC);
            FormatMode[] modes = formatModes(advanced, parallel, hinted, choice.advertised);
            if (allowDetail && choice.advertised && Build.VERSION.SDK_INT >= 29 &&
                    engine >= 10 && !"fast".equals(settings.optString("quality","high")) &&
                    detailProfile(caps) != 0) {
                if (engine >= 11 && hinted) {
                    modes = new FormatMode[]{FormatMode.DETAIL_THROUGHPUT, FormatMode.THROUGHPUT,
                            FormatMode.COMPATIBLE_THROUGHPUT, FormatMode.DETAIL, FormatMode.STANDARD, FormatMode.COMPATIBLE};
                } else {
                    int additional = hinted ? 2 : 1;
                    FormatMode[] preferred = new FormatMode[modes.length + additional];
                    preferred[0] = hinted ? FormatMode.DETAIL_THROUGHPUT : FormatMode.DETAIL;
                    if (hinted) preferred[1] = FormatMode.DETAIL;
                    System.arraycopy(modes, 0, preferred, additional, modes.length);
                    modes = preferred;
                }
            }
            for (FormatMode mode : modes) {
                if (!pinnedMode.isEmpty() && !mode.name().equals(pinnedMode)) continue;
                Pipeline pipeline = new Pipeline();
                boolean ready = false;
                String stage = "encoder";
                try {
                    pipeline.encoder = MediaCodec.createByCodecName(candidate);
                    pipeline.format = choice.picture == null
                            ? encoderFormat(pipeline.encoder, info, settings, choice.color, mode)
                            : encoderFormat(caps, info, settings, choice.color, mode, choice.picture);
                    int width = pipeline.format.getInteger(MediaFormat.KEY_WIDTH);
                    int height = pipeline.format.getInteger(MediaFormat.KEY_HEIGHT);
                    if (mode == FormatMode.THROUGHPUT || mode == FormatMode.COMPATIBLE_THROUGHPUT ||
                            mode == FormatMode.DETAIL_THROUGHPUT)
                        preferThroughput(pipeline.format, pipeline.encoder,
                            width, height, pipeline.format.getInteger(MediaFormat.KEY_FRAME_RATE), parallel);
                    pipeline.encoder.configure(pipeline.format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    stage = surface ? "egl" : "yuv";
                    if (surface) {
                        pipeline.gl = new ReplayGl(pipeline.encoder.createInputSurface(), width, height,
                                info.width, info.height, info.rotation, overlay, startUs * .000001, endUs * .000001, boardingBadge, fonts);
                    } else {
                        pipeline.yuv = new ReplayYuv(width, height, info.rotation, overlay,
                                startUs * .000001, endUs * .000001, boardingBadge, fonts);
                    }
                    stage = "encoder";
                    pipeline.encoder.start();
                    if (usesEncoderImage(choice.color)) {
                        stage = "yuv";
                        pipeline.firstInput = checkFlexibleInput(pipeline.encoder, width, height);
                    }
                    stage = "decoder";
                    if (!bundled) startDecoder(pipeline, extractor, track, sourceType, pinnedDecoder, turbo, advanced, parallel,
                            engine >= 11 && frameRatePreserved(info,
                                    pipeline.format.getInteger(MediaFormat.KEY_FRAME_RATE)), progress, rejectedDecoders, info);
                    pipeline.color = choice.color;
                    pipeline.mode = mode;
                    pipeline.encoderName = candidate;
                    ready = true;
                    return pipeline;
                } catch (IOException | RuntimeException rejected) {
                    failure = rejected;
                    if (rejected instanceof NoSystemDecoder) decoderFailure = (NoSystemDecoder)rejected;
                    checkCancelled(progress);
                    android.util.Log.d(TAG, "Could not initialize " + candidate
                            + (surface ? " EGL " : " YUV ") + mode, rejected);
                    if (advanced && hardware(choice.codec) && !"decoder".equals(stage)) {
                        progress.pipelineFailure(stage, candidate, diagnostic(rejected));
                    }
                } finally {
                    if (!ready) pipeline.close();
                }
            }
        }
        if (decoderFailure != null) throw decoderFailure;
        if (!pinnedEncoder.isEmpty()) throw new IOException("原压制任务的编码路径暂时不可用，请重试此任务", failure);
        if (strictPicture) throw new IOException("本机无法保留此录像的原分辨率和帧率进行压制", failure);
        throw new IOException("这台设备没有能够处理该录像的编解码组合", failure);
    }

    private static boolean frameRatePreserved(Info info, int fps) {
        return info.measuredRate > 0 && fps >= info.measuredRate;
    }

    private static FormatMode[] formatModes(boolean advanced, boolean modern, boolean hinted, boolean advertised) {
        // Some Qualcomm encoders reject explicit profile/bitrate-mode settings, but still
        // honour an operating-rate request on their minimal, compatible Surface configuration.
        if (modern && hinted) return advertised
                ? new FormatMode[]{FormatMode.THROUGHPUT, FormatMode.COMPATIBLE_THROUGHPUT, FormatMode.STANDARD, FormatMode.COMPATIBLE}
                : new FormatMode[]{FormatMode.COMPATIBLE_THROUGHPUT, FormatMode.COMPATIBLE};
        if (!advertised) return new FormatMode[]{FormatMode.COMPATIBLE};
        if (advanced) return hinted
                ? new FormatMode[]{FormatMode.THROUGHPUT, FormatMode.STANDARD, FormatMode.COMPATIBLE}
                : new FormatMode[]{FormatMode.STANDARD, FormatMode.COMPATIBLE};
        return hinted ? new FormatMode[]{FormatMode.THROUGHPUT, FormatMode.STANDARD}
                : new FormatMode[]{FormatMode.STANDARD};
    }

    private static int checkFlexibleInput(MediaCodec encoder, int width, int height) throws IOException {
        int index = encoder.dequeueInputBuffer(250_000);
        if (index < 0) throw new IOException("编码器未提供可写入的图像缓冲区");
        Image image = encoder.getInputImage(index);
        if (image == null || image.getFormat() != ImageFormat.YUV_420_888
                || image.getWidth() < width || image.getHeight() < height || image.getPlanes().length != 3) {
            throw new IOException("编码器不支持可写入的灵活 YUV 图像");
        }
        // MediaCodec invalidates the Image when retrieving this buffer view or queuing the slot.
        ByteBuffer bytes = encoder.getInputBuffer(index);
        if (bytes == null || bytes.capacity() < (long) width * height * 3 / 2) {
            throw new IOException("编码器的灵活 YUV 缓冲区尺寸不足");
        }
        return index;
    }

    private static boolean usesEncoderImage(int color) {
        // A semiplanar codec is safe only when it supplies writable planes. Never infer NV12 layout.
        return color == FLEXIBLE || color == SEMIPLANAR;
    }

    private static String diagnostic(Exception error) {
        String message = error.getMessage();
        if (error instanceof MediaCodec.CodecException) {
            String info = ((MediaCodec.CodecException) error).getDiagnosticInfo();
            if (info != null && !info.isEmpty()) return message == null ? info : info + " " + message;
        }
        return message == null ? error.getClass().getSimpleName() : message;
    }

    private static void checkCancelled(Progress progress) {
        if (progress.cancelled() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("已暂停压制");
        }
    }

    /** Owns all encoder output buffers and muxer writes. A single writer keeps sample order
     * deterministic while the producer submits the next decoded/composited frame. */
    private static final class VideoWriter implements AutoCloseable {
        final MediaCodec codec;
        final MediaMuxer muxer;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final boolean verifyOrder, detail, surface;
        final PictureFormat requiredPicture;
        volatile boolean done, stopping;
        volatile IOException failure;
        volatile long activity = SystemClock.elapsedRealtime();
        Thread worker;
        boolean started, hasOutput;
        int track, submittedFrames;
        volatile int writtenFrames;
        long writtenUs = -1, previousPts = -1, previousInputUs = -1, firstFrameOffsetUs;

        VideoWriter(MediaCodec codec, File target, boolean verifyOrder, boolean detail, boolean surface,
                    PictureFormat requiredPicture) throws IOException {
            this.codec = codec;
            this.verifyOrder = verifyOrder;
            this.detail = detail;
            this.surface = surface;
            this.requiredPicture = requiredPicture;
            muxer = new MediaMuxer(target.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        void startThread() {
            worker = new Thread(() -> {
                try {
                    while (!stopping && !done) poll(10_000);
                } catch (IOException | RuntimeException error) {
                    failure = error instanceof IOException ? (IOException) error : new IOException("写入压制分段失败", error);
                    // If disk writing fails during eglSwapBuffers, free encoder output slots until
                    // the producer sees the error. Otherwise the surface can remain backpressured.
                    try {
                        while (!stopping) {
                            int slot = codec.dequeueOutputBuffer(info, 10_000);
                            if (slot >= 0) codec.releaseOutputBuffer(slot, false);
                        }
                    } catch (RuntimeException codecEnded) { /* The caller releases this codec. */ }
                }
            }, "录播编码输出");
            worker.start();
        }

        boolean poll(long timeoutUs) throws IOException {
            try {
                return pollOutput(timeoutUs);
            } catch (IllegalStateException failure) {
                throw new EncoderStateFailure("编码器未能交出视频数据", failure);
            }
        }

        private boolean pollOutput(long timeoutUs) throws IOException {
            int output = codec.dequeueOutputBuffer(info, timeoutUs);
            if (output == MediaCodec.INFO_TRY_AGAIN_LATER) return false;
            activity = SystemClock.elapsedRealtime();
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (started) throw new IOException("压制中视频格式发生了变化");
                MediaFormat result = codec.getOutputFormat();
                if (requiredPicture != null &&
                        (visiblePixels(result, MediaFormat.KEY_WIDTH, MediaFormat.KEY_CROP_LEFT, MediaFormat.KEY_CROP_RIGHT)
                                != requiredPicture.width ||
                        visiblePixels(result, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_CROP_TOP, MediaFormat.KEY_CROP_BOTTOM)
                                != requiredPicture.height)) {
                    throw unsafeOutput("编码器没有保留原视频的输出尺寸");
                }
                try {
                    track = muxer.addTrack(result);
                    muxer.start();
                } catch (IllegalStateException failure) {
                    throw new IOException("无法开始写入视频分段", failure);
                }
                started = true;
            } else if (output >= 0) {
                boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                try {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!started) throw new IOException("编码器没有返回视频格式");
                        if (!hasOutput && (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0)
                            throw unsafeOutput("编码器没有给分段生成起始关键帧");
                        if (verifyOrder && info.presentationTimeUs < previousPts)
                            throw unsafeOutput("编码器忽略了禁用 B 帧设置，无法安全合并分段");
                        ByteBuffer bytes = codec.getOutputBuffer(output);
                        bytes.position(info.offset);
                        bytes.limit(info.offset + info.size);
                        previousPts = info.presentationTimeUs;
                        info.presentationTimeUs = Math.max(writtenUs + 1, previousPts);
                        try {
                            muxer.writeSampleData(track, bytes, info);
                        } catch (IllegalStateException failure) {
                            throw new IOException("无法写入视频分段", failure);
                        }
                        writtenUs = info.presentationTimeUs;
                        writtenFrames++;
                        hasOutput = true;
                    }
                } finally {
                    codec.releaseOutputBuffer(output, false);
                }
                done = eos;
            }
            return true;
        }

        void check() throws IOException {
            if (failure != null) throw failure;
        }

        private IOException unsafeOutput(String message) {
            return detail ? new DetailProfileRejected(codec.getName(), message) : new IOException(message);
        }

        private static int visiblePixels(MediaFormat result, String size, String cropStart, String cropEnd) {
            int pixels = getInt(result, size, -1);
            int first = getInt(result, cropStart, 0), last = getInt(result, cropEnd, -1);
            return first >= 0 && last >= first && last < pixels ? last - first + 1 : pixels;
        }

        void submittedFrame() {
            submittedFrames++;
        }

        long inputTime(long requestedUs) throws IOException {
            requestedUs-=firstFrameOffsetUs;
            if (requiredPicture == null) return requestedUs;
            previousInputUs = nextInputTime(previousInputUs, requestedUs);
            return previousInputUs;
        }

        void drainAvailable(Progress progress) throws IOException {
            check();
            if (worker == null) while (!done && poll(0)) checkCancelled(progress);
        }

        void signalSurfaceEnd(Progress progress) throws IOException {
            if (requiredPicture != null && writtenFrames < submittedFrames) {
                // A successful swap may still be waiting in the Surface's consumer queue.
                // Give it a short drain window once per segment. Look-ahead codecs still
                // receive EOS on time even if they withhold output until flushing.
                long deadline = SystemClock.elapsedRealtime() + 100;
                while (writtenFrames < submittedFrames && SystemClock.elapsedRealtime() < deadline) {
                    checkCancelled(progress);
                    check();
                    if (worker == null) poll(3000); else sleepBriefly(2);
                }
            }
            try {
                codec.signalEndOfInputStream();
            } catch (IllegalStateException failure) {
                throw new EncoderStateFailure("编码器未能结束视频输入", failure);
            }
        }

        void finish(long durationUs) throws IOException {
            check();
            if (requiredPicture != null && writtenFrames != submittedFrames)
                throw new FrameCountMismatch(codec.getName(), surface, submittedFrames, writtenFrames);
            if (!hasOutput) throw new IOException("压制分段没有生成可播放画面");
            try {
                finishVideoTrack(muxer, track, durationUs, writtenUs);
                muxer.stop();
            } catch (IllegalStateException failure) {
                throw new IOException("无法结束写入视频分段", failure);
            }
            started = false;
        }

        @Override public void close() {
            stopping = true;
            if (worker != null) joinCodecThread(worker);
            if (started) try { muxer.stop(); } catch (RuntimeException ignored) {}
            try { muxer.release(); } catch (RuntimeException error) {
                android.util.Log.w(TAG, "Unable to release segment muxer", error);
            }
        }
    }

    // GraphicBufferSource may discard equal timestamps before the AVC encoder sees them.
    // Reserve a distinct microsecond before queuing each original or held picture.
    static long nextInputTime(long previous, long requested) throws IOException {
        if (requested < previous - 2000L) throw new IOException("原帧提交顺序错误（上一帧 "+previous+" µs，当前 "+requested+" µs）");
        return Math.max(previous + 1, requested);
    }

    private static final class NoSystemDecoder extends IOException {
        NoSystemDecoder(Throwable cause) { super("本机没有能够打开该视频的解码器", cause); }
    }

    private static final class DecoderFrameMismatch extends IOException {
        final String decoder, mime;
        DecoderFrameMismatch(String decoder,String mime,String reason) {
            this(decoder, mime, decoder+" 未能按原片时间输出画面："+reason, null);
        }
        DecoderFrameMismatch(String decoder, String mime, String reason, Throwable cause) {
            super(reason, cause);
            this.decoder=decoder;
            this.mime=mime;
        }
    }

    private static final class EncoderStateFailure extends IOException {
        String codec;
        int color;
        boolean parallel;

        EncoderStateFailure(String operation, IllegalStateException cause) {
            super(operation + "：" + diagnostic(cause), cause);
        }
    }

    /** Decoders output AVC/HEVC pictures in presentation order, even when a container
     * assigns a B-picture a timestamp from the wrong position in that order. Keep the
     * pictures in decoder order. Count the same source time slots, including preroll,
     * before choosing which pictures belong to this segment. */
    static final class FrameOrder {
        private static final int WINDOW=32;
        final long[] times;
        private final boolean[] labelsSeen;
        private final long startUs;
        private int cursor;

        FrameOrder(long[] times,long startUs) {
            this.times=times;
            this.startUs=startUs;
            Arrays.sort(times);
            labelsSeen=new boolean[times.length];
        }

        static FrameOrder scan(MediaExtractor extractor,long start,long end,Progress progress) throws IOException {
            int count=0;
            long[] times=new long[512];
            boolean postrollGop=false, inRange=false;
            for (long pts=extractor.getSampleTime();pts>=0;pts=extractor.getSampleTime()) {
                if ((count & 255)==0) checkCancelled(progress);
                if (pts>=end && (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC)!=0) {
                    // Include a whole postroll GOP. A reference frame can precede several
                    // pictures with earlier timestamps in the compressed stream.
                    if (postrollGop) break;
                    postrollGop=true;
                }
                if (count==times.length) times=Arrays.copyOf(times,count*2);
                times[count++]=pts;
                inRange|=pts>=start && pts<end;
                if (!extractor.advance()) break;
            }
            if (!inRange) throw new IOException("此分段的原录像没有视频样本");
            return new FrameOrder(Arrays.copyOf(times,count),start);
        }

        boolean finished() {return cursor==times.length;}

        private DecoderFrameMismatch mismatch(MediaCodec decoder,String mime,String reason) {
            return new DecoderFrameMismatch(decoder.getName(),mime,reason+"（第 "+(cursor+1)+"/"+times.length+
                    " 帧，原片 "+(times[cursor]-startUs)+" µs）");
        }

        int next(MediaCodec decoder,String mime,MediaCodec.BufferInfo out,long timeoutUs) throws IOException {
            int slot=decoder.dequeueOutputBuffer(out,timeoutUs);
            if (slot<0) return slot;
            boolean eos=(out.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
            if (out.size==0 || (out.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0) {
                decoder.releaseOutputBuffer(slot,false);
                if (eos) throw mismatch(decoder,mime,"解码已结束，原帧未齐");
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            long label=out.presentationTimeUs;
            // Accept a permuted label exactly once within a bounded reorder window.
            // Do not sort the image buffers, guess missing frames, or hide a clock reset.
            int match=cursor;
            if (label!=times[cursor] || labelsSeen[cursor]) {
                int limit=Math.min(times.length,cursor+WINDOW);
                for (match=Math.max(0,cursor-WINDOW);match<limit;match++) {
                    if (times[match]==label && !labelsSeen[match]) break;
                }
                if (match==limit) {
                    decoder.releaseOutputBuffer(slot,false);
                    throw mismatch(decoder,mime,"收到无法匹配的时间 "+(label-startUs)+" µs");
                }
            }
            labelsSeen[match]=true;
            if (eos && cursor+1<times.length) {
                decoder.releaseOutputBuffer(slot,false);
                throw mismatch(decoder,mime,"解码提前结束，原帧未齐");
            }
            out.presentationTimeUs=times[cursor++];
            out.flags &= ~MediaCodec.BUFFER_FLAG_END_OF_STREAM;
            return slot;
        }
    }

    /** Reads compressed source samples directly into the decoder's bounded input queue.
     * Only this worker touches the extractor after seeking; there is no second video encoder. */
    private static final class DecoderFeed implements AutoCloseable {
        final MediaExtractor extractor;
        final MediaCodec decoder;
        final String name, mime;
        int remaining;
        volatile boolean stop, eof;
        volatile IOException failure;
        Thread worker;

        DecoderFeed(MediaExtractor extractor, MediaCodec decoder, int remaining, String name, String mime) {
            this.extractor = extractor;
            this.decoder = decoder;
            this.name = name;
            this.mime = mime;
            this.remaining=remaining;
        }

        boolean queueOne(long waitUs) throws IOException {
            try {
                return queueSample(waitUs);
            } catch (IllegalStateException failed) {
                throw decoderState(name, mime, "解码器无法接收视频数据", failed);
            }
        }

        private boolean queueSample(long waitUs) throws IOException {
            if (eof) return false;
            int slot = decoder.dequeueInputBuffer(waitUs);
            if (slot < 0) return false;
            long pts = remaining==0 ? -1 : extractor.getSampleTime();
            if (pts < 0) {
                decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                eof = true;
            } else {
                if ((extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
                    throw new IOException("无法离线压制受保护的视频");
                ByteBuffer bytes = decoder.getInputBuffer(slot);
                bytes.clear();
                int size = extractor.readSampleData(bytes, 0);
                if (size < 0 || size > bytes.capacity()) throw new IOException("源视频样本过大或损坏");
                decoder.queueInputBuffer(slot, 0, size, pts, 0);
                if (remaining>0) remaining--;
                extractor.advance();
            }
            return true;
        }

        void startThread() {
            worker = new Thread(() -> {
                try {
                    while (!stop && !eof) queueOne(10_000);
                } catch (IOException | RuntimeException error) {
                    failure = error instanceof IOException ? (IOException) error : new IOException("读取录像分段失败", error);
                }
            }, "录播解码输入");
            worker.start();
        }

        @Override public void close() {
            stop = true;
            if (worker != null) joinCodecThread(worker);
        }
    }

    private static void joinCodecThread(Thread thread) {
        boolean interrupted = false;
        while (thread.isAlive()) {
            try { thread.join(); }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static final class SurfacePrefetchFailure extends RuntimeException {
        SurfacePrefetchFailure(IllegalStateException cause) { super("解码器未能提前提交下一帧", cause); }
    }

    /** Called on the GL/decoder-output thread, immediately after the prior frame is latched. */
    private static final class SurfacePrefetch implements Runnable {
        final MediaCodec decoder;
        final long startUs, endUs;
        final FrameOrder order;
        final String mime;
        IOException error;
        final MediaCodec.BufferInfo next = new MediaCodec.BufferInfo();
        int index;
        boolean pending, releasedToSurface;

        SurfacePrefetch(MediaCodec decoder, long startUs, long endUs,FrameOrder order,String mime) {
            this.decoder = decoder;
            this.startUs = startUs;
            this.endUs = endUs;
            this.order=order;
            this.mime=mime;
        }

        @Override public void run() {
            try {
                index = order==null ? decoder.dequeueOutputBuffer(next, 0) : order.next(decoder,mime,next,0);
                pending = index != MediaCodec.INFO_TRY_AGAIN_LATER;
                releasedToSurface = index >= 0 && next.size > 0 && next.presentationTimeUs >= startUs
                        && next.presentationTimeUs < endUs && (next.flags & ~MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0;
                if (releasedToSurface) decoder.releaseOutputBuffer(index, true);
            } catch (IOException mismatch) {
                releasedToSurface=false;
                pending=true;
                error=mismatch;
            } catch (IllegalStateException incompatibleCodec) {
                throw new SurfacePrefetchFailure(incompatibleCodec);
            }
        }

        int take(MediaCodec.BufferInfo output) throws IOException {
            pending = false;
            if (error!=null) throw error;
            if (index >= 0) output.set(next.offset, next.size, next.presentationTimeUs, next.flags);
            return index;
        }
    }

    private static void submitYuv(MediaCodec encoder, int slot, boolean flexible, ReplayYuv yuv, Image image,
                                  long paintUs, long outputUs, Progress progress) throws IOException {
        try {
            int size;
            if (flexible) {
                Image dest = encoder.getInputImage(slot);
                if (dest == null) throw new IllegalStateException("编码器没有返回可写入的 YUV 图像");
                yuv.drawEncoderImage(image, dest, paintUs * .000001, progress);
                ByteBuffer bytes = encoder.getInputBuffer(slot);
                if (bytes == null) throw new IllegalStateException("编码器没有返回可提交的 YUV 缓冲区");
                size = bytes.capacity();
            } else {
                size = yuv.draw(image, encoder.getInputBuffer(slot), paintUs * .000001, progress);
            }
            encoder.queueInputBuffer(slot, 0, size, outputUs, 0);
        } catch (IllegalStateException failure) {
            if (failure instanceof CancellationException) throw failure;
            throw new EncoderStateFailure("编码器未能接收 YUV 画面", failure);
        }
    }

    private static DecoderFrameMismatch decoderState(String decoder, String mime, String operation, Exception cause) {
        return new DecoderFrameMismatch(decoder, mime, operation + "：" + diagnostic(cause), cause);
    }

    private static int encoderInput(MediaCodec encoder, long timeoutUs) throws EncoderStateFailure {
        try {
            return encoder.dequeueInputBuffer(timeoutUs);
        } catch (IllegalStateException failure) {
            throw new EncoderStateFailure("编码器未能提供输入缓冲区", failure);
        }
    }

    // Decode once and reuse the held picture while the overlay moves through a VFR source gap.
    private static void fillFrameGap(ReplayGl gl, ReplayYuv yuv, boolean flexible, VideoWriter writer,
                                   long fromUs, long untilUs, long startUs, long stepUs,
                                   Progress progress) throws IOException {
        long threshold = fromUs == startUs ? stepUs * 3 / 2 : stepUs * 5 / 2;
        if (untilUs - fromUs <= threshold || !(gl == null ? yuv.canRedraw() : gl.canRedraw())) return;
        // Several synthetic draws can reach eglSwapBuffers before a synchronous software encoder
        // produces its first output. Drain it independently for this segment to avoid backpressure.
        if (gl != null && writer.worker == null && untilUs - fromUs > 3 * stepUs) writer.startThread();
        for (long next = fromUs + stepUs; next < untilUs - stepUs / 2; next += stepUs) {
            checkCancelled(progress);
            if (gl != null) {
                writer.drainAvailable(progress);
                gl.drawHeldFrame(next, writer.inputTime(next - startUs));
            } else {
                int slot = awaitEncoderInput(writer.codec, writer, progress);
                submitYuv(writer.codec, slot, flexible, yuv, null, next, writer.inputTime(next - startUs), progress);
            }
            writer.submittedFrame();
        }
    }

    private static int awaitEncoderInput(MediaCodec encoder, VideoWriter writer, Progress progress) throws IOException {
        long start = SystemClock.elapsedRealtime();
        while (true) {
            checkCancelled(progress);
            writer.drainAvailable(progress);
            int slot = encoderInput(encoder, 10_000);
            if (slot >= 0) return slot;
            if (SystemClock.elapsedRealtime() - start > CODEC_STALL_MS) throw new CodecTimeout("编码器长时间没有返回可用缓冲区");
        }
    }

    // A selected video track and its parsed sample table can serve the whole job.
    // Every segment still seeks to a preceding keyframe and uses independent codecs.
    static final class SegmentSource implements AutoCloseable {
        private final Context context;
        private final Uri input;
        private MediaExtractor extractor;
        private Bitmap boardingBadge;
        private ReplayFonts.Faces fonts;
        long firstFrameOffsetUs;
        final HashSet<String> rejectedDecoders=new HashSet<>();
        final HashSet<String> rejectedEncoderInputs = new HashSet<>();
        private final boolean saveFrameOffset;
        private int track;
        private boolean useBundled;

        SegmentSource(Context context, Uri input) {
            this(context,input,false);
        }

        SegmentSource(Context context, Uri input, boolean saveFrameOffset) {
            this.context = context;
            this.input = input;
            this.saveFrameOffset=saveFrameOffset;
        }

        private ReplayFonts.Faces fonts(JSONObject settings) {
            if (fonts==null) fonts=context==null || settings.optInt("engineVersion")<15
                    ? ReplayFonts.SYSTEM : new ReplayFonts(context).faces(settings);
            return fonts;
        }

        private Bitmap boardingBadge(JSONObject settings) throws IOException {
            if (settings.optInt("engineVersion")<14 || !settings.optBoolean("guard",true)) return null;
            if (boardingBadge==null && context!=null) {
                try (InputStream icon=context.getAssets().open("boarding-badge.png")) {
                    boardingBadge=BitmapFactory.decodeStream(icon);
                }
            }
            return boardingBadge;
        }

        private MediaExtractor seek(long startUs, long extractorShiftUs) throws IOException {
            if (extractor == null) {
                extractor = open(context, input);
                track = findTrack(extractor, "video/");
                if (track < 0) throw new IOException("找不到要压制的视频轨");
                extractor.selectTrack(track);
            }
            long rawTargetUs = Math.max(0, startUs + extractorShiftUs);
            extractor.seekTo(rawTargetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            // Some extractors accept movie time for seeking even while returning raw sample PTS.
            if (extractorShiftUs > 0 && (extractor.getSampleTime() > rawTargetUs || extractor.getSampleTime() < 0))
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            return extractor;
        }

        private MediaExtractor seekSegment(long startUs,long shiftUs,boolean verifyTimeline) throws IOException {
            MediaExtractor source=seek(startUs,shiftUs);
            if (verifyTimeline && startUs>0) {
                // Decode across an open GOP at a cut instead of counting its leading
                // pictures from a reset decoder. Keep the same anchor for both passes.
                long sync=source.getSampleTime()-shiftUs;
                if (sync>0) source=seek(Math.max(0,sync-1000),shiftUs);
            }
            return source;
        }

        @Override public void close() {
            if (extractor != null) {
                extractor.release();
                extractor = null;
            }
        }
    }

    public static void encodeSegment(Context context, Uri input, File target, Info info,
                                     long startUs, long endUs, JSONObject overlay, Progress progress)
            throws IOException {
        try (SegmentSource source = new SegmentSource(context, input)) {
            encodeSegment(source, target, info, startUs, endUs, overlay, progress);
        }
    }

    static void encodeSegment(SegmentSource source, File target, Info info, long startUs, long endUs,
                              JSONObject overlay, Progress progress) throws IOException {
        EncoderStateFailure lastEncoderFailure = null;
        while (true) {
            try {
                encodeWithFrameAudit(source,target,info,startUs,endUs,overlay,progress);
                return;
            } catch (EncoderStateFailure failure) {
                checkCancelled(progress);
                android.util.Log.w(TAG, "Encoder failed during segment", failure);
                progress.pipelineFailure("encoderRuntime", failure.codec, failure.getMessage());
                if (failure.parallel || !options(overlay).optString("codecEncoder").isEmpty() ||
                        !source.rejectedEncoderInputs.add(failure.codec + "/" + failure.color)) throw failure;
                lastEncoderFailure = failure;
                if (target.exists() && !target.delete()) throw new IOException("无法清理未完成的压制分段", failure);
            } catch (DecoderFrameMismatch mismatch) {
                checkCancelled(progress);
                if (!source.rejectedDecoders.add(mismatch.decoder)) throw mismatch;
                boolean alternative=false;
                for (MediaCodecInfo candidate:supportedCodecs(mismatch.mime,false,true,"")) {
                    if (!source.rejectedDecoders.contains(candidate.getName())) {alternative=true;break;}
                }
                if (!alternative) {
                    if (!ReplaySoftwareVideo.available() || source.useBundled) throw mismatch;
                    source.useBundled = true;
                }
                boolean runtimeFailure = mismatch.getCause() != null;
                if (runtimeFailure) android.util.Log.w(TAG, "Decoder failed during segment", mismatch);
                progress.pipelineFailure(runtimeFailure ? "decoderRuntime" : "frames", mismatch.decoder,
                        mismatch.getMessage() + "，切换解码器重试当前段");
                if (target.exists() && !target.delete()) throw new IOException("无法清理未完成的压制分段",mismatch);
            } catch (IOException failure) {
                boolean decoderFailed = false;
                for (Throwable error = failure; error != null; error = error.getCause())
                    if (error instanceof NoSystemDecoder) decoderFailed = true;
                if (!decoderFailed || source.useBundled || !ReplaySoftwareVideo.available()) {
                    if (lastEncoderFailure != null) failure.addSuppressed(lastEncoderFailure);
                    throw failure;
                }
                checkCancelled(progress);
                source.useBundled = true;
                if (target.exists() && !target.delete()) throw new IOException("无法清理未完成的压制分段", failure);
            }
        }
    }

    private static void encodeWithFrameAudit(SegmentSource source, File target, Info info, long startUs, long endUs,
                                             JSONObject overlay, Progress progress) throws IOException {
        try {
            encodePreferred(source, target, info, startUs, endUs, overlay, progress, false);
        } catch (ReplayExportDecoder.SurfaceFailure surfaceError) {
            checkCancelled(progress);
            if (target.exists() && !target.delete()) throw new IOException("无法清理未完成的压制分段",surfaceError);
            encodePreferred(source, target, info, startUs, endUs, overlay, progress, true);
        } catch (FrameCountMismatch mismatch) {
            if (!mismatch.surface) throw mismatch;
            checkCancelled(progress);
            progress.pipelineFailure("frames", "EGL", mismatch.getMessage() + "，改用逐帧缓冲输入重试此段");
            if (target.exists() && !target.delete()) throw new IOException("无法清理未完成的压制分段", mismatch);
            try {
                encodePreferred(source, target, info, startUs, endUs, overlay, progress, true);
            } catch (IOException retryFailure) {
                retryFailure.addSuppressed(mismatch);
                throw retryFailure;
            }
        }
    }

    private static void encodePreferred(SegmentSource source, File target, Info info, long startUs, long endUs,
                                        JSONObject overlay, Progress progress, boolean requireBuffers) throws IOException {
        try {
            encodeSegment(source, target, info, startUs, endUs, overlay, progress, true, requireBuffers);
        } catch (DetailProfileRejected rejected) {
            // Previous segments of a resumed job have to keep exactly the same codec format.
            if (!options(overlay).optString("codecMode").isEmpty()) throw rejected;
            checkCancelled(progress);
            progress.pipelineFailure("encoder", rejected.codec, rejected.getMessage());
            if (target.exists() && !target.delete()) throw new IOException("无法清理未完成的压制分段", rejected);
            encodeSegment(source, target, info, startUs, endUs, overlay, progress, false, requireBuffers);
        }
    }

    private static void encodeSegment(SegmentSource video, File target, Info info,
                                      long startUs, long endUs, JSONObject overlay, Progress progress,
                                      boolean allowDetail, boolean requireBuffers) throws IOException {
        if (startUs < 0 || endUs <= startUs || endUs > info.durationUs) {
            throw new IOException("压制分段时间有误");
        }
        boolean completed = false;
        MediaCodec encoder = null, decoder = null;
        VideoWriter writer = null;
        DecoderFeed feed = null;
        ReplayExportDecoder soft = null;
        ReplayGl compositor = null;
        ReplayYuv cpuCompositor = null;
        String encoderName = "";
        int color = 0;
        boolean parallel = false;
        try {
            checkCancelled(progress);
            JSONObject settings = options(overlay);
            String pinnedDecoder = settings.optString("codecDecoder");
            boolean bundled = info.bundledDecoder || video.useBundled ||
                    pinnedDecoder.startsWith("dav1d (") || pinnedDecoder.startsWith("FFmpeg (");
            long extractorShiftUs = !bundled && settings.optInt("engineVersion") >= 15 ? info.extractorShiftUs : 0;
            boolean strict=originalVideo(settings);
            boolean sourceTimeline=strict || settings.optInt("engineVersion")>=15;
            MediaExtractor extractor = bundled ? null : video.seekSegment(startUs,extractorShiftUs,sourceTimeline);
            FrameOrder order=null;
            if (sourceTimeline && !bundled) {
                order=FrameOrder.scan(extractor,startUs+extractorShiftUs,endUs+extractorShiftUs,progress);
                extractor=video.seekSegment(startUs,extractorShiftUs,true);
            }
            int track = video.track;
            MediaFormat source = bundled ? null : extractor.getTrackFormat(track);
            String sourceType = bundled ? null : source.getString(MediaFormat.KEY_MIME);
            if (source != null) source.setInteger(MediaFormat.KEY_ROTATION, 0);
            boolean optimized = bundled || settings.optInt("engineVersion") >= 2;
            boolean advanced = settings.optInt("engineVersion") >= 3;
            boolean flexible = false;
            int firstInput = -1;
            FormatMode mode = FormatMode.STANDARD;
            String decoderName;
            MediaFormat format;
            if (optimized) {
                Pipeline pipeline = startPipeline(extractor, track, sourceType, info, overlay, startUs, endUs, progress,
                        allowDetail, requireBuffers, video.boardingBadge(settings), video.fonts(settings),
                        video.rejectedDecoders, video.rejectedEncoderInputs, bundled);
                encoder = pipeline.encoder;
                decoder = pipeline.decoder;
                compositor = pipeline.gl;
                cpuCompositor = pipeline.yuv;
                format = pipeline.format;
                flexible = usesEncoderImage(pipeline.color);
                firstInput = pipeline.firstInput;
                encoderName = advanced ? pipeline.encoderName : encoder.getName();
                if (bundled) {
                    soft = new ReplayExportDecoder(video.context, video.input,
                            compositor == null ? null : compositor.decoderSurface(), startUs);
                    decoderName = soft.name();
                } else decoderName = advanced ? pipeline.decoderName : decoder.getName();
                mode = pipeline.mode;
                color = pipeline.color;
            } else {
                // Preserve the codec choices of jobs with segments produced by earlier releases.
                try {
                    encoder = MediaCodec.createEncoderByType(AVC);
                    format = encoderFormat(encoder, info, settings, true);
                    encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    compositor = new ReplayGl(encoder.createInputSurface(), format.getInteger(MediaFormat.KEY_WIDTH),
                            format.getInteger(MediaFormat.KEY_HEIGHT), info.width, info.height, info.rotation,
                            overlay, startUs * .000001, endUs * .000001);
                    encoder.start();
                } catch (IOException | RuntimeException unavailable) {
                    checkCancelled(progress);
                    android.util.Log.i(TAG, "Using the planar YUV fallback", unavailable);
                    if (compositor != null) {
                        compositor.close();
                        compositor = null;
                    }
                    releaseCodec(encoder);
                    encoder = null;
                    encoder = planarEncoder();
                    format = encoderFormat(encoder, info, settings, false);
                    encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    cpuCompositor = new ReplayYuv(format.getInteger(MediaFormat.KEY_WIDTH),
                            format.getInteger(MediaFormat.KEY_HEIGHT), info.rotation, overlay,
                            startUs * .000001, endUs * .000001);
                    source.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
                    encoder.start();
                }
                decoder = MediaCodec.createDecoderByType(sourceType);
                decoder.configure(source, compositor == null ? null : compositor.decoderSurface(), null, 0);
                decoder.start();
                encoderName = encoder.getName();
                decoderName = decoder.getName();
            }
            String pipe = compositor == null ? "YUV" : "EGL";
            boolean modern = settings.optInt("engineVersion") >= 4;
            // Extra Java codec callers contend for CPU on single-core software codecs.
            // The Android codec itself already has workers.
            parallel = modern && !settings.optBoolean("_serialCodec") &&
                    Runtime.getRuntime().availableProcessors() > 1 && hardware(encoder.getCodecInfo());
            if (modern) progress.scheduling(parallel);
            if (settings.optInt("engineVersion") >= 15) {
                int control = getInt(format, MediaFormat.KEY_BITRATE_MODE, -1);
                String rateMode = control == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR ? "vbr" :
                        control == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR ? "cbr" : "default";
                progress.outputPolicy(rateMode, info.measuredRate, originalVideo(settings) ? 0 : frameRateLimit(settings));
            }
            progress.outputFormat(format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT),
                    format.getInteger(MediaFormat.KEY_FRAME_RATE), format.getInteger(MediaFormat.KEY_BIT_RATE));
            if (advanced) progress.negotiated(mode.name(), color);
            progress.codec(encoderName, decoderName, pipe,
                    hardware(encoder.getCodecInfo()), !bundled && hardware(decoder.getCodecInfo()));
            android.util.Log.i(TAG, "Encoder " + encoder.getName() + ", decoder " + decoderName
                    + ", composition " + pipe);
            PictureFormat requiredPicture = originalVideo(settings)
                    ? new PictureFormat(format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT),
                            format.getInteger(MediaFormat.KEY_FRAME_RATE)) : null;
            writer = new VideoWriter(encoder, target, advanced, mode.detail(), compositor != null, requiredPicture);
            if (!bundled) feed = new DecoderFeed(extractor, decoder, sourceTimeline ? order.times.length : -1, decoderName, sourceType);
            if (parallel) {
                writer.startThread();
                if (feed != null) feed.startThread();
            }
            MediaCodec.BufferInfo decoded = new MediaCodec.BufferInfo();
            int frames = 0;
            boolean decoderDone = false;
            boolean signalCpuEnd = false;
            int queuedDecoder = -1;
            boolean throttle = settings.optBoolean("throttle");
            int fps = format.getInteger(MediaFormat.KEY_FRAME_RATE);
            boolean keepOriginalFrames = settings.optInt("engineVersion") >= 11 && frameRatePreserved(info, fps);
            SurfacePrefetch prefetch = !bundled && settings.optInt("engineVersion") >= 13 && parallel && compositor != null
                    && keepOriginalFrames ? new SurfacePrefetch(decoder, startUs + extractorShiftUs, endUs + extractorShiftUs,order,sourceType) : null;
            long nextFrameUs = startUs, lastPictureUs = startUs;
            long frameIntervalUs = 1000000L / fps;
            long activity = SystemClock.elapsedRealtime(), lastProgress = 0;
            while (!writer.done) {
                checkCancelled(progress);
                writer.drainAvailable(progress);
                if (feed != null && feed.failure != null) throw feed.failure;
                if (SystemClock.elapsedRealtime() - Math.max(activity, writer.activity) > CODEC_STALL_MS) {
                    throw new CodecTimeout("视频编解码器长时间没有响应");
                }
                if (writer.done) break;
                if (signalCpuEnd) {
                    int slot = encoderInput(encoder, 0);
                    if (slot >= 0) {
                        try {
                            encoder.queueInputBuffer(slot, 0, 0, endUs - startUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        } catch (IllegalStateException failure) {
                            throw new EncoderStateFailure("编码器未能结束视频输入", failure);
                        }
                        signalCpuEnd = false;
                        activity = SystemClock.elapsedRealtime();
                    }
                }
                if (feed != null && !parallel && !decoderDone) {
                    for (int n = 0; n < (optimized ? 4 : 1) && feed.queueOne(0); n++)
                        activity = SystemClock.elapsedRealtime();
                }

                if (decoderDone) {
                    sleepBriefly(3);
                    continue;
                }
                boolean prefetched = prefetch != null && prefetch.pending;
                boolean alreadyReleased = prefetched && prefetch.releasedToSurface;
                int index;
                try {
                    index = prefetched ? prefetch.take(decoded)
                            : queuedDecoder >= 0 ? queuedDecoder : bundled ? soft.next(decoded,progress)
                            : sourceTimeline ? order.next(decoder,sourceType,decoded,10000)
                            : decoder.dequeueOutputBuffer(decoded, 10000);
                } catch (IllegalStateException failure) {
                    if (bundled || failure instanceof CancellationException) throw failure;
                    throw decoderState(decoderName, sourceType, "解码器未能输出视频帧", failure);
                }
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    activity = SystemClock.elapsedRealtime();
                }
                if (index < 0) continue;
                long pts = decoded.presentationTimeUs - extractorShiftUs;
                boolean atEnd = sourceTimeline && !bundled ? order.finished() : pts >= endUs || (decoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                boolean sample = decoded.size > 0 && pts >= startUs && pts < endUs;
                boolean keep = sample && (strict || keepOriginalFrames || frames == 0 || pts >= nextFrameUs - 1000);
                // A fixed segment boundary often falls between two real frames.
                // Keep the preceding segment's last picture until the next source frame is due.
                if (keep && frames==0 && (strict || startUs>0) && video.saveFrameOffset && settings.optInt("engineVersion")>=15
                        && (strict || pts-startUs<frameIntervalUs*3/2)) writer.firstFrameOffsetUs=pts-startUs;
                boolean alignStart=!strict && frames==0 && writer.firstFrameOffsetUs==0;
                long outputPts = alignStart ? 0 : pts - startUs;
                long paintUs = modern && alignStart ? startUs : pts;
                if (modern && !strict && keep && frames > 0) {
                    fillFrameGap(compositor, cpuCompositor, flexible, writer, lastPictureUs, pts,
                            startUs, frameIntervalUs, progress);
                }
                if (keep && cpuCompositor != null) {
                    int slot = firstInput >= 0 ? firstInput
                            : modern ? awaitEncoderInput(encoder, writer, progress) : encoderInput(encoder, 0);
                    if (slot < 0) {
                        queuedDecoder = index;
                        sleepBriefly(2);
                        continue;
                    }
                    firstInput = -1;
                    try (Image image = bundled ? null : decoder.getOutputImage(index)) {
                        if (bundled) cpuCompositor.loadPicture(soft);
                        else if (image == null) throw new ReplayYuv.UnreadablePicture(null);
                        submitYuv(encoder, slot, flexible, cpuCompositor, image, paintUs, writer.inputTime(outputPts), progress);
                        writer.submittedFrame();
                    } catch (ReplayYuv.UnreadablePicture | IllegalStateException failure) {
                        if (bundled || failure instanceof CancellationException) throw failure;
                        throw decoderState(decoderName, sourceType, "无法读取解码器输出的 YUV 画面", failure);
                    }
                    if (paintUs != pts && pts - startUs >= frameIntervalUs && cpuCompositor.canRedraw()) {
                        fillFrameGap(null, cpuCompositor, flexible, writer, startUs, pts, startUs, frameIntervalUs, progress);
                        submitYuv(encoder, awaitEncoderInput(encoder, writer, progress), flexible, cpuCompositor,
                                null, pts, writer.inputTime(pts - startUs), progress);
                        writer.submittedFrame();
                    }
                }
                if (bundled) {
                    if (keep && compositor != null) soft.render();
                } else if (!alreadyReleased) {
                    try {
                        decoder.releaseOutputBuffer(index, keep && compositor != null);
                    } catch (IllegalStateException failure) {
                        throw decoderState(decoderName, sourceType, "解码器未能释放输出画面", failure);
                    }
                }
                queuedDecoder = -1;
                activity = SystemClock.elapsedRealtime();
                if (keep) {
                    if (compositor != null) {
                        compositor.drawFrame(paintUs, writer.inputTime(outputPts), progress, atEnd ? null : prefetch);
                        writer.submittedFrame();
                        if (paintUs != pts && pts - startUs >= frameIntervalUs) {
                            fillFrameGap(compositor, null, false, writer, startUs, pts, startUs, frameIntervalUs, progress);
                            writer.drainAvailable(progress);
                            compositor.drawHeldFrame(pts, writer.inputTime(pts - startUs));
                            writer.submittedFrame();
                        }
                    }
                    lastPictureUs = pts;
                    nextFrameUs = frames == 0 ? pts + frameIntervalUs
                            : Math.max(nextFrameUs + frameIntervalUs, pts + frameIntervalUs / 3);
                    frames++;
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastProgress > 240) {
                        progress.update(Math.min(.995f, (float) (pts - startUs) / (endUs - startUs)));
                        lastProgress = now;
                    }
                    if (throttle && frames % 8 == 0) sleepBriefly(8);
                }
                if (atEnd) {
                    if (feed != null) feed.stop = true;
                    if (frames == 0) throw new IOException("此录像分段没有可解码的视频画面");
                    decoderDone = true;
                    if (modern && !strict) fillFrameGap(compositor, cpuCompositor, flexible, writer, lastPictureUs, endUs,
                            startUs, frameIntervalUs, progress);
                    if (compositor == null) signalCpuEnd = true;
                    else writer.signalSurfaceEnd(progress);
                }
            }
            writer.finish(endUs - startUs - writer.firstFrameOffsetUs);
            video.firstFrameOffsetUs=writer.firstFrameOffsetUs;
            progress.update(1);
            completed = true;
        } catch (EncoderStateFailure failure) {
            failure.codec = encoderName;
            failure.color = color;
            failure.parallel = parallel;
            throw failure;
        } catch (RuntimeException e) {
            if (e instanceof CancellationException) throw e;
            throw new IOException("视频压制失败：" + errorMessage(e), e);
        } finally {
            if (feed != null) feed.close();
            if (soft != null) soft.close();
            if (writer != null) writer.close();
            releaseCodec(decoder);
            if (compositor != null) compositor.close();
            if (cpuCompositor != null) cpuCompositor.close();
            releaseCodec(encoder);
            // The input worker has joined above. Failed codec/provider attempts retry with a new extractor.
            if (!completed) video.close();
        }
    }

    private static void sleepBriefly(int milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void releaseCodec(MediaCodec codec) {
        if (codec != null) {
            try { codec.release(); } catch (RuntimeException ignored) {}
        }
    }

    private static String errorMessage(RuntimeException error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    private static void verifyVideoFormat(MediaFormat first, MediaFormat next) throws IOException {
        if (!String.valueOf(first.getString(MediaFormat.KEY_MIME)).equals(next.getString(MediaFormat.KEY_MIME))) {
            throw new IOException("压制分段之间的视频格式不一致");
        }
        for (String key : new String[]{MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT}) {
            if (getInt(first, key, -1) != getInt(next, key, -1)) {
                throw new IOException("压制分段之间的视频格式不一致");
            }
        }
        for (String key : new String[]{"csd-0", "csd-1"}) {
            ByteBuffer a = first.getByteBuffer(key), b = next.getByteBuffer(key);
            if (a == null ? b != null : !a.equals(b)) throw new IOException("压制分段使用了不同的编码参数");
        }
    }

    static void verifySegmentFormat(File first, File next) throws IOException {
        verifyVideoFormat(segmentFormat(first), segmentFormat(next));
    }

    private static MediaFormat segmentFormat(File file) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            int track = findTrack(extractor, "video/");
            if (track < 0) throw new IOException("已保存的压制分段没有视频轨");
            return extractor.getTrackFormat(track);
        } finally {
            extractor.release();
        }
    }

    private static void finishVideoTrack(MediaMuxer muxer, int track, long end, long last) {
        if (end <= last || Build.VERSION.SDK_INT < 30) return;
        MediaCodec.BufferInfo marker = new MediaCodec.BufferInfo();
        marker.set(0, 0, end, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        muxer.writeSampleData(track, ByteBuffer.allocateDirect(0), marker);
    }

    private static final class Samples {
        final MediaExtractor extractor;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        ByteBuffer bytes;
        long writtenUs = -1;

        Samples(MediaExtractor extractor, int capacity) {
            this(extractor, ByteBuffer.allocateDirect(capacity));
        }

        Samples(MediaExtractor extractor, ByteBuffer bytes) {
            this.extractor = extractor;
            this.bytes = bytes;
        }

        void write(MediaMuxer muxer, int track, long timestamp) throws IOException {
            if (Build.VERSION.SDK_INT >= 28) {
                long sampleSize = extractor.getSampleSize();
                if (sampleSize > MAX_SAMPLE_SIZE) throw new IOException("录制文件的媒体样本过大");
                if (sampleSize > bytes.capacity()) bytes = ByteBuffer.allocateDirect((int) sampleSize);
            }
            bytes.clear();
            int size = extractor.readSampleData(bytes, 0);
            if (size <= 0 || size > bytes.capacity()) throw new IOException("无法读出完整的媒体样本");
            int flags = extractor.getSampleFlags();
            if ((flags & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) throw new IOException("音视频内容受保护");
            long pts = Math.max(writtenUs + 1, timestamp);
            info.set(0, size, pts, flags & MediaExtractor.SAMPLE_FLAG_SYNC);
            muxer.writeSampleData(track, bytes, info);
            writtenUs = pts;
            extractor.advance();
        }
    }

    public static void merge(Context context, Uri input, List<File> segments, List<Long> expectedSpanUs,
                             File target, Progress progress) throws IOException {
        merge(context,input,segments,expectedSpanUs,null,target,null,progress);
    }

    static void merge(Context context, Uri input, List<File> segments, List<Long> expectedSpanUs,
                      java.io.FileDescriptor target, Progress progress) throws IOException {
        merge(context,input,segments,expectedSpanUs,null,null,target,progress);
    }

    static void merge(Context context, Uri input, List<File> segments, List<Long> expectedSpanUs, List<Long> firstOffsetsUs,
                      File target, java.io.FileDescriptor descriptor, Progress progress) throws IOException {
        if (segments.isEmpty() || segments.size() != expectedSpanUs.size()) {
            throw new IOException("没有可合成的完整分段");
        }
        long total = 0;
        for (Long span : expectedSpanUs) total += span;
        MediaExtractor audioSource = null;
        ReplayExportAudio projection = null;
        ReplayExportAudioPackets packets = null;
        File convertedAudio = null;
        MediaMuxer muxer = null;
        boolean started = false;
        try {
            int inputAudio = -1;
            try {
                audioSource = open(context, input);
                inputAudio = findTrack(audioSource, "audio/");
            } catch (IOException | IllegalArgumentException | IllegalStateException rejected) {
                checkCancelled(progress);
            }
            Exception projectionFailure = null;
            if (inputAudio < 0) {
                // Older extractors may reject an entire movie because they do not recognize its video.
                // Inspect its track directory before accepting a silent export.
                try {
                    projection = ReplayExportAudio.open(context, input, audioSource != null);
                    if (projection != null) {
                        if (audioSource != null) audioSource.release();
                        audioSource = new MediaExtractor();
                        audioSource.setDataSource(projection);
                        inputAudio = findTrack(audioSource, "audio/");
                        if (inputAudio < 0) throw new IOException("无法读取录像音轨");
                    }
                } catch (IOException | IllegalStateException | IllegalArgumentException failed) {
                    checkCancelled(progress);
                    projectionFailure = failed;
                }
            }
            File workDir = segments.get(0).getParentFile();
            MediaFormat inputFormat = null;
            if (inputAudio < 0) {
                packets = ReplayExportAudioPackets.open(context,input);
                if (packets == null && projectionFailure != null) {
                    throw new IOException("源音轨格式无法写入 MP4，压制未输出无声成片",projectionFailure);
                }
            } else {
                inputFormat = audioSource.getTrackFormat(inputAudio);
                audioSource.selectTrack(inputAudio);
                if (audioSource.getSampleTrackIndex() < 0)
                    throw new IOException("源音轨格式无法写入 MP4，压制未输出无声成片");
                if (!ReplayAudioCompatibility.canCopy(audioSource,inputFormat,new File(workDir,"audio-format-probe.part")))
                    packets = new ReplayExportAudioPackets(audioSource,inputFormat);
            }
            long audioShiftUs = 0;
            if (packets != null) {
                convertedAudio = new File(workDir,"compatible-audio.m4a.part");
                long leadUs;
                if (ReplayAudioCompatibility.AAC.equals(packets.format.getString(MediaFormat.KEY_MIME))) {
                    leadUs = packets.copyAac(convertedAudio,progress);
                } else {
                    progress.convertingAudio();
                    leadUs = ReplayAudioCompatibility.convert(packets,convertedAudio,progress);
                }
                if (audioSource != null) audioSource.release();
                audioSource = new MediaExtractor();
                audioSource.setDataSource(convertedAudio.getAbsolutePath());
                inputAudio = findTrack(audioSource,"audio/");
                if (inputAudio < 0) throw new IOException("无法读取录像音轨");
                audioSource.selectTrack(inputAudio);
                if (audioSource.getSampleTime() < 0) throw new IOException("无法读取录像音轨");
                audioShiftUs = leadUs - audioSource.getSampleTime();
                inputFormat = audioSource.getTrackFormat(inputAudio);
            }
            muxer = target!=null ? new MediaMuxer(target.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    : new MediaMuxer(descriptor,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int outputAudio = -1;
            Samples audio = null;
            long nextAudioUs = -1;
            if (inputAudio >= 0) {
                try {
                    outputAudio = muxer.addTrack(inputFormat);
                } catch (RuntimeException unsupported) {
                    throw new IOException("源音轨格式无法写入 MP4，压制未输出无声成片", unsupported);
                }
                audio = new Samples(audioSource, Build.VERSION.SDK_INT >= 28 ? 256 * 1024 : 1024 * 1024);
                nextAudioUs = audioSource.getSampleTime() + audioShiftUs;
            }
            MediaFormat reference = null;
            int outputVideo = -1;
            long offset = 0, lastProgress = 0;
            long lastVideoTime = -1;
            ByteBuffer videoBytes = ByteBuffer.allocateDirect(
                    Build.VERSION.SDK_INT >= 28 ? 1024 * 1024 : MAX_SAMPLE_SIZE);
            for (int segment = 0; segment < segments.size(); segment++) {
                checkCancelled(progress);
                MediaExtractor part = new MediaExtractor();
                try {
                    part.setDataSource(segments.get(segment).getAbsolutePath());
                    int videoTrack = findTrack(part, "video/");
                    if (videoTrack < 0) throw new IOException("已保存的压制分段没有视频轨");
                    MediaFormat format = part.getTrackFormat(videoTrack);
                    if (reference == null) {
                        reference = format;
                        outputVideo = muxer.addTrack(format);
                        muxer.start();
                        started = true;
                    } else {
                        verifyVideoFormat(reference, format);
                    }
                    part.selectTrack(videoTrack);
                    long first = part.getSampleTime();
                    long span = expectedSpanUs.get(segment);
                    long lead=firstOffsetsUs==null ? 0 : firstOffsetsUs.get(segment);
                    if (lead<0 || lead>=span) throw new IOException("已保存分段的首帧时间无效");
                    if (first < 0 || (part.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) == 0) {
                        throw new IOException("压制分段缺少起始关键帧");
                    }
                    Samples video = new Samples(part, videoBytes);
                    video.writtenUs = lastVideoTime;
                    for (long pts = first; pts >= 0; pts = part.getSampleTime()) {
                        checkCancelled(progress);
                        long time = offset + Math.min(span - 1, lead + Math.max(0, pts - first));
                        while (nextAudioUs >= 0 && nextAudioUs <= time) {
                            checkCancelled(progress);
                            audio.write(muxer, outputAudio, nextAudioUs);
                            nextAudioUs = shiftedAudioTime(audioSource,audioShiftUs);
                        }
                        video.write(muxer, outputVideo, time);
                        long now = SystemClock.elapsedRealtime();
                        if (now - lastProgress >= 240) {
                            progress.update(Math.min(.995f, (float) time / total));
                            lastProgress = now;
                        }
                    }
                    lastVideoTime = video.writtenUs;
                    videoBytes = video.bytes;
                    offset += span;
                } finally {
                    part.release();
                }
            }
            while (nextAudioUs >= 0) {
                checkCancelled(progress);
                audio.write(muxer, outputAudio, nextAudioUs);
                nextAudioUs = shiftedAudioTime(audioSource,audioShiftUs);
            }
            finishVideoTrack(muxer, outputVideo, total, lastVideoTime);
            muxer.stop();
            started = false;
            progress.update(1);
        } catch (RuntimeException e) {
            if (e instanceof CancellationException) throw e;
            throw new IOException("合成 MP4 失败：" + errorMessage(e), e);
        } finally {
            if (muxer != null) {
                if (started) {
                    try { muxer.stop(); } catch (RuntimeException ignored) {}
                }
                muxer.release();
            }
            if (audioSource != null) audioSource.release();
            if (packets != null) packets.close();
            if (projection != null) projection.close();
            if (convertedAudio != null && convertedAudio.exists() && !convertedAudio.delete())
                android.util.Log.w(TAG, "Cannot remove temporary AAC track");
        }
    }

    private static long shiftedAudioTime(MediaExtractor audio, long offset) {
        long next = audio.getSampleTime();
        return next < 0 ? -1 : Math.max(0, next + offset);
    }
}
