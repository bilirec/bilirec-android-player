package io.github.bilirec.localplayer;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CancellationException;

/** Keeps compatible packets untouched and converts other device-decodable audio to AAC-LC. */
final class ReplayAudioCompatibility implements AutoCloseable {
    static final String AAC = "audio/mp4a-latm";
    private static final int AAC_LC_FRAME_SAMPLES = 1024;
    private final ReplayExportAudioPackets source;
    private final ReplayEncoder.Progress progress;
    private final MediaCodec.BufferInfo decoded = new MediaCodec.BufferInfo(), encoded = new MediaCodec.BufferInfo();
    private MediaCodec decoder, encoder;
    private String decoderName;
    private MediaMuxer muxer;
    private boolean inputEos, decoderEos, encoderEos, muxerStarted, done;
    private int outputTrack, pending = -1, rate, channels, pcm, bytesPerSample;
    private int sourceFramesRead;
    private int encoderDelaySamples, tailSamples;
    private long encoderShiftUs = Long.MIN_VALUE;
    private float[] mixLeft, mixRight;
    private ByteBuffer samples;
    private long firstPcmUs = -1, pendingMovieUs, lastInputEndUs, lastOutputUs = -1;

    /** addTrack alone is insufficient on some Android versions; exercise start and write as well. */
    static boolean canCopy(MediaExtractor source, MediaFormat format, File probe) throws IOException {
        if (AAC.equals(format.getString(MediaFormat.KEY_MIME))) return true;
        if ((source.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
            throw new IOException("音视频内容受保护");
        MediaMuxer muxer = null;
        try {
            muxer = new MediaMuxer(probe.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int track = muxer.addTrack(format);
            muxer.start();
            ByteBuffer packet = ByteBuffer.allocateDirect(1024 * 1024);
            int n = source.readSampleData(packet, 0);
            if (n <= 0 || n > packet.capacity()) return false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            info.set(0,n,0,MediaCodec.BUFFER_FLAG_KEY_FRAME);
            muxer.writeSampleData(track,packet,info);
            muxer.stop();
            return true;
        } catch (RuntimeException rejectedFormat) {
            return false;
        } finally {
            if (muxer != null) {
                try { muxer.release(); } catch (RuntimeException ignored) {}
            }
            if (probe.exists() && !probe.delete()) throw new IOException("无法清理临时音轨");
        }
    }

    private ReplayAudioCompatibility(ReplayExportAudioPackets source, ReplayEncoder.Progress progress) {
        this.source = source;
        this.progress = progress;
    }

    static long convert(ReplayExportAudioPackets source, File output, ReplayEncoder.Progress progress)
            throws IOException {
        try (ReplayAudioCompatibility job = new ReplayAudioCompatibility(source,progress)) {
            return job.run(source.format,output);
        } catch (CancellationException stopped) {
            throw stopped;
        } catch (IOException | RuntimeException failed) {
            throw new IOException("本机无法将源音轨转换为 AAC，压制未输出无声成片",failed);
        }
    }

    private long run(MediaFormat input, File output) throws IOException {
        decoder = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
        decoderName = decoder.getName();
        decoder.configure(input,null,null,0);
        decoder.start();
        muxer = new MediaMuxer(output.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        long activity = SystemClock.elapsedRealtime();
        while (!done) {
            if (progress.cancelled() || Thread.currentThread().isInterrupted()) throw new CancellationException();
            boolean work = encoder != null && drainEncoder();
            if (!done) {
                if (!inputEos) work |= feedDecoder();
                if (pending < 0 && !decoderEos) work |= drainDecoder();
                if (pending >= 0 || decoderEos && !encoderEos && encoder != null) work |= feedEncoder();
                if (decoderEos && encoder == null) throw new IOException("无法读取录像音轨");
            }
            if (work) activity = SystemClock.elapsedRealtime();
            else if (SystemClock.elapsedRealtime() - activity > 60000) throw new IOException("音频编解码器长时间没有响应");
            else SystemClock.sleep(1);
        }
        if (firstPcmUs < 0 || lastOutputUs < 0) throw new IOException("无法读取录像音轨");
        muxer.stop();
        muxerStarted = false;
        return firstPcmUs;
    }

    private boolean feedDecoder() throws IOException {
        int slot = decoder.dequeueInputBuffer(0);
        if (slot < 0) return false;
        ByteBuffer in = decoder.getInputBuffer(slot);
        if (in == null) throw new IOException("无法读取录像音轨");
        in.clear();
        int n = source.read(in);
        if (n < 0) {
            decoder.queueInputBuffer(slot,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            inputEos = true;
        } else {
            decoder.queueInputBuffer(slot,0,n,source.decoderTimeUs(),0);
        }
        return true;
    }

    private boolean drainDecoder() throws IOException {
        int slot = decoder.dequeueOutputBuffer(decoded,0);
        if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            configurePcm(decoder.getOutputFormat());
            return true;
        }
        if (slot < 0) return false;
        decoderEos = (decoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
        if (decoded.size <= 0 || (decoded.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            decoder.releaseOutputBuffer(slot,false);
            return true;
        }
        if (encoder == null) configurePcm(decoder.getOutputFormat());
        samples = decoder.getOutputBuffer(slot);
        if (samples == null || decoded.size % (channels * bytesPerSample) != 0)
            throw new IOException("无法读取录像音轨");
        int frameBytes = channels * bytesPerSample;
        int frames = decoded.size / frameBytes;
        long movieUs = source.movieTimeUs(decoded.presentationTimeUs,frames,rate,decoderName);
        // MOV edit lists frequently place the first packet before zero and shorten the final
        // packet. Trim PCM at sample precision before the AAC encoder adds its own priming.
        int from = framesBefore(source.startUs - movieUs,frames);
        int until = source.endUs < 0 ? frames : framesBefore(source.endUs - movieUs,frames);
        if (from >= until) {
            decoder.releaseOutputBuffer(slot,false);
            samples = null;
            return true;
        }
        samples.position(decoded.offset + from * frameBytes);
        samples.limit(decoded.offset + until * frameBytes);
        samples.order(ByteOrder.LITTLE_ENDIAN);
        pending = slot;
        sourceFramesRead = 0;
        pendingMovieUs = Math.max(source.startUs,movieUs + Math.round(from * 1000000d / rate));
        if (firstPcmUs < 0) firstPcmUs = pendingMovieUs;
        return true;
    }

    private int framesBefore(long deltaUs, int frames) {
        if (deltaUs <= 0) return 0;
        // MOV time scales converted to whole microseconds can round either side of a sample.
        return (int)Math.min(frames,Math.round(deltaUs * (double)rate / 1000000d));
    }

    private void configurePcm(MediaFormat format) throws IOException {
        int actualRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int actualChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        int actualPcm = format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
        if (actualPcm == AudioFormat.ENCODING_DEFAULT) actualPcm = AudioFormat.ENCODING_PCM_16BIT;
        if (encoder != null && (actualRate != rate || actualChannels != channels))
            throw new IOException("音轨在录制期间更改了采样格式");
        rate = actualRate;
        channels = actualChannels;
        pcm = actualPcm;
        switch (pcm) {
            case AudioFormat.ENCODING_PCM_8BIT: bytesPerSample = 1; break;
            case AudioFormat.ENCODING_PCM_16BIT: bytesPerSample = 2; break;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: bytesPerSample = 3; break;
            case AudioFormat.ENCODING_PCM_32BIT: case AudioFormat.ENCODING_PCM_FLOAT: bytesPerSample = 4; break;
            default: throw new IOException("不支持的音频采样格式");
        }
        if (channels < 1 || channels > 8 || rate < 7350 || rate > 96000)
            throw new IOException("不支持的音频采样格式");
        if (channels > 2) {
            int mask = format.containsKey(MediaFormat.KEY_CHANNEL_MASK) ? format.getInteger(MediaFormat.KEY_CHANNEL_MASK) : 0;
            prepareDownmix(mask);
        }
        if (encoder != null) return;
        int outputChannels = Math.min(channels,2);
        MediaFormat target = MediaFormat.createAudioFormat(AAC,rate,outputChannels);
        target.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        target.setInteger(MediaFormat.KEY_BIT_RATE,outputChannels == 1 ? 96000 : 160000);
        encoder = MediaCodec.createEncoderByType(AAC);
        encoder.configure(target,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
        encoder.start();
        // The legacy Stagefright FDK component timestamps each packet with its input PTS.
        // Its two AAC-LC priming access units therefore have non-negative timestamps.
        if ("OMX.google.aac.encoder".equalsIgnoreCase(encoder.getName()))
            encoderDelaySamples = 2 * AAC_LC_FRAME_SAMPLES;
    }

    private void prepareDownmix(int mask) {
        if (Integer.bitCount(mask) != channels) {
            // Android PCM follows ascending channel-mask order. Use the usual layouts if omitted.
            int stereo = AudioFormat.CHANNEL_OUT_STEREO, center = AudioFormat.CHANNEL_OUT_FRONT_CENTER;
            int[] layouts = {0,0,0,stereo | center,AudioFormat.CHANNEL_OUT_QUAD,AudioFormat.CHANNEL_OUT_QUAD | center,
                    AudioFormat.CHANNEL_OUT_5POINT1,AudioFormat.CHANNEL_OUT_5POINT1 | AudioFormat.CHANNEL_OUT_BACK_CENTER,
                    AudioFormat.CHANNEL_OUT_7POINT1_SURROUND};
            mask = layouts[channels];
        }
        mixLeft = new float[channels];
        mixRight = new float[channels];
        float leftTotal = 0, rightTotal = 0;
        for (int ch = 0; ch < channels; ch++) {
            int bit = Integer.lowestOneBit(mask);
            mask ^= bit;
            switch (bit) {
                case AudioFormat.CHANNEL_OUT_FRONT_LEFT: mixLeft[ch] = 1; break;
                case AudioFormat.CHANNEL_OUT_FRONT_RIGHT: mixRight[ch] = 1; break;
                case AudioFormat.CHANNEL_OUT_BACK_LEFT: case AudioFormat.CHANNEL_OUT_SIDE_LEFT:
                case AudioFormat.CHANNEL_OUT_FRONT_LEFT_OF_CENTER: mixLeft[ch] = .707f; break;
                case AudioFormat.CHANNEL_OUT_BACK_RIGHT: case AudioFormat.CHANNEL_OUT_SIDE_RIGHT:
                case AudioFormat.CHANNEL_OUT_FRONT_RIGHT_OF_CENTER: mixRight[ch] = .707f; break;
                case AudioFormat.CHANNEL_OUT_LOW_FREQUENCY: break;
                default: mixLeft[ch] = mixRight[ch] = .707f;
            }
            leftTotal += mixLeft[ch];
            rightTotal += mixRight[ch];
        }
        float gain = 1 / Math.max(1,Math.max(leftTotal,rightTotal));
        for (int ch = 0; ch < channels; ch++) { mixLeft[ch] *= gain; mixRight[ch] *= gain; }
    }

    private boolean feedEncoder() throws IOException {
        int slot = encoder.dequeueInputBuffer(0);
        if (slot < 0) return false;
        if (pending < 0) {
            // Some encoders flag EOS on their last submitted input instead of flushing latent
            // content. Feed real silence long enough to obtain the final audible access units.
            int needed = Math.max(3 * AAC_LC_FRAME_SAMPLES,encoderDelaySamples + AAC_LC_FRAME_SAMPLES) - tailSamples;
            long pts = lastInputEndUs + Math.round(tailSamples * 1000000d / rate);
            if (needed > 0) {
                ByteBuffer dest = encoder.getInputBuffer(slot);
                if (dest == null) throw new IOException("无法读取录像音轨");
                dest.clear();
                int frameBytes = 2 * Math.min(channels,2);
                int frames = Math.min(needed,dest.remaining() / frameBytes);
                if (frames <= 0) throw new IOException("无法读取录像音轨");
                for (int sample = 0; sample < frames * frameBytes / 2; sample++) dest.putShort((short)0);
                encoder.queueInputBuffer(slot,0,dest.position(),pts,0);
                tailSamples += frames;
            } else {
                encoder.queueInputBuffer(slot,0,0,pts,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                encoderEos = true;
            }
            return true;
        }
        ByteBuffer dest = encoder.getInputBuffer(slot);
        if (dest == null) throw new IOException("无法读取录像音轨");
        dest.clear();
        dest.order(ByteOrder.LITTLE_ENDIAN);
        int outChannels = Math.min(2,channels);
        int frames = Math.min(dest.remaining() / (2 * outChannels), samples.remaining() / (bytesPerSample * channels));
        if (frames <= 0) throw new IOException("无法读取录像音轨");
        if (pcm == AudioFormat.ENCODING_PCM_16BIT && outChannels == channels) {
            int limit = samples.limit();
            samples.limit(samples.position() + frames * 2 * channels);
            dest.put(samples);
            samples.limit(limit);
        } else {
            for (int frame = 0; frame < frames; frame++) {
                float left = 0, right = 0;
                if (channels > 2) {
                    for (int ch = 0; ch < channels; ch++) {
                        float value = readSample();
                        left += mixLeft[ch] * value;
                        right += mixRight[ch] * value;
                    }
                } else {
                    left = readSample();
                    if (channels == 2) right = readSample();
                }
                dest.putShort(pcm16(left));
                if (outChannels == 2) dest.putShort(pcm16(right));
            }
        }
        long pts = Math.max(0,pendingMovieUs - firstPcmUs + sourceFramesRead * 1000000L / rate);
        sourceFramesRead += frames;
        // Keep the source clock (including genuine gaps); quantization can straddle a microsecond.
        lastInputEndUs = pts + frames * 1000000L / rate;
        encoder.queueInputBuffer(slot,0,dest.position(),pts,0);
        if (!samples.hasRemaining()) {
            decoder.releaseOutputBuffer(pending,false);
            pending = -1;
            samples = null;
        }
        return true;
    }

    private float readSample() {
        switch (pcm) {
            case AudioFormat.ENCODING_PCM_8BIT: return ((samples.get() & 255) - 128) / 128f;
            case AudioFormat.ENCODING_PCM_16BIT: return samples.getShort() / 32768f;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED:
                int low = samples.get() & 255, middle = samples.get() & 255, high = samples.get();
                return (low | (middle << 8) | (high << 16)) / 8388608f;
            case AudioFormat.ENCODING_PCM_FLOAT: return samples.getFloat();
            default: return samples.getInt() / 2147483648f;
        }
    }

    private static short pcm16(float value) {
        return (short)Math.max(-32768,Math.min(32767,Math.round(value * 32768)));
    }

    private boolean drainEncoder() throws IOException {
        int slot = encoder.dequeueOutputBuffer(encoded,0);
        if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            MediaFormat output = encoder.getOutputFormat();
            if (output.containsKey(MediaFormat.KEY_ENCODER_DELAY)) {
                int reported = output.getInteger(MediaFormat.KEY_ENCODER_DELAY);
                if (reported > 0 && reported <= rate) encoderDelaySamples = reported;
            }
            outputTrack = muxer.addTrack(output);
            muxer.start();
            muxerStarted = true;
            return true;
        }
        if (slot < 0) return false;
        if (encoded.size > 0 && (encoded.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
            if (encoderShiftUs == Long.MIN_VALUE) {
                // Retain any partly audible packet. The muxer can only drop whole access units.
                long frameAligned = encoderDelaySamples / AAC_LC_FRAME_SAMPLES * AAC_LC_FRAME_SAMPLES;
                long delayUs = Math.round(frameAligned * 1000000d / rate);
                encoderShiftUs = Math.max(0,delayUs + Math.min(0,encoded.presentationTimeUs));
            }
            long pts = encoded.presentationTimeUs - encoderShiftUs;
            if (pts >= -(1000000L / rate) && (!decoderEos || pending >= 0 || pts < lastInputEndUs)) {
                ByteBuffer data = encoder.getOutputBuffer(slot);
                if (!muxerStarted || data == null) throw new IOException("无法读取录像音轨");
                encoded.presentationTimeUs = Math.max(lastOutputUs + 1,Math.max(0,pts));
                muxer.writeSampleData(outputTrack,data,encoded);
                lastOutputUs = encoded.presentationTimeUs;
            }
        }
        done = (encoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
        encoder.releaseOutputBuffer(slot,false);
        return true;
    }

    @Override public void close() {
        if (decoder != null) decoder.release();
        if (encoder != null) encoder.release();
        if (muxer != null) {
            if (muxerStarted) try { muxer.stop(); } catch (RuntimeException ignored) {}
            muxer.release();
        }
    }
}
