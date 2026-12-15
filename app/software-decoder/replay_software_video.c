#include <errno.h>
#include <limits.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <libavcodec/avcodec.h>
#include <libavutil/frame.h>
#include <libavutil/mem.h>
#include <libavutil/pixfmt.h>
#include <libswscale/swscale.h>

#ifdef __ANDROID__
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <jni.h>
#endif

enum {
    MAX_PACKET_BYTES = 32 * 1024 * 1024,
    MAX_CONFIG_BYTES = 1024 * 1024,
    MAX_CODED_EDGE = 8192,
    MAX_CODED_PIXELS = 4096 * 2304,
    MAX_SURFACE_EDGE = 1440,
    SDR_PRECISION = 4096,
    HDR_LUMA_UNITS = 4,
    HDR_NITS_RANGE = 10000 * HDR_LUMA_UNITS
};

#define NO_FRAME INT64_MIN
#define END_OF_FRAMES (INT64_MIN + 1)
#define DECODE_FAILED (INT64_MIN + 2)

typedef struct {
    AVCodecContext *codec;
    AVPacket *packet;
    AVFrame *frame;
    struct SwsContext *scaler;
    int nal_length;
    int max_width;
    int viewport_width;
    int width;
    int height;
    int input_width;
    int input_height;
    int input_format;
    int source_matrix;
    int full_range;
    int64_t last_pts;
    int skip_non_reference;
    int tone_transfer;
    int to_srgb_gamut;
    uint32_t hdr_linear[256];
    uint32_t compression[HDR_NITS_RANGE + 1];
    uint8_t sdr_gamma[SDR_PRECISION + 1];
#ifdef __ANDROID__
    ANativeWindow *window;
    struct ReplayGpu *gpu;
    int gpu_unavailable;
    struct SwsContext *export_yuv;
    uint8_t *export_pixels, *export_rgba;
    size_t export_capacity, export_rgba_capacity;
#endif
} SoftwareVideo;

#ifdef __ANDROID__
static void gpu_close(struct ReplayGpu *gpu);
#endif

static unsigned uint16_be(const uint8_t *p) {
    return ((unsigned)p[0] << 8) | p[1];
}

static void start_code(uint8_t *output) {
    output[0] = output[1] = output[2] = 0;
    output[3] = 1;
}

static int valid_nal(enum AVCodecID codec, const uint8_t *data, size_t size) {
    if (!size || (data[0] & 0x80)) return 0;
    if (codec == AV_CODEC_ID_H264) return (data[0] & 31) > 0 && (data[0] & 31) < 24;
    return size >= 2 && (data[1] & 7);
}

static int starts_with_annexb(enum AVCodecID codec, const uint8_t *p, size_t length) {
    if (length < 4 || p[0] != 0 || p[1] != 0) return 0;
    for (size_t i = 2; i < length && i < 8; i++) {
        if (p[i] != 0) return p[i] == 1 && valid_nal(codec, p + i + 1, length - i - 1);
    }
    return 0;
}

static int copy_parameter_sets(AVCodecContext *ctx, const uint8_t *data, size_t length,
        size_t *pos, size_t capacity, unsigned count) {
    while (count--) {
        if (length - *pos < 2) return -1;
        unsigned bytes = uint16_be(data + *pos);
        *pos += 2;
        if (length - *pos < bytes || !valid_nal(ctx->codec_id, data + *pos, bytes)
                || (size_t)ctx->extradata_size + 4 + bytes > capacity) return -1;
        uint8_t *out = ctx->extradata + ctx->extradata_size;
        start_code(out);
        memcpy(out + 4, data + *pos, bytes);
        ctx->extradata_size += 4 + bytes;
        *pos += bytes;
    }
    return 0;
}

static int copy_config(SoftwareVideo *video, const uint8_t *source, size_t length) {
    if (!length) return 0;
    if (!source || length > MAX_CONFIG_BYTES) return -1;
    AVCodecContext *ctx = video->codec;
    enum AVCodecID codec = ctx->codec_id;
    int h26x = codec == AV_CODEC_ID_HEVC || codec == AV_CODEC_ID_H264;
    int record = h26x && source[0] == 1;
    // Each two-byte parameter-set length becomes a four-byte start code.
    size_t capacity = record ? length * 2 : length;
    if (capacity > MAX_CONFIG_BYTES) capacity = MAX_CONFIG_BYTES;
    ctx->extradata = av_mallocz(capacity + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!ctx->extradata) return -1;
    if (!record) {
        if (h26x && !starts_with_annexb(codec, source, length)) return -1;
        memcpy(ctx->extradata, source, length);
        ctx->extradata_size = (int)length;
        return 0;
    }
    if (codec == AV_CODEC_ID_HEVC) {
        if (length < 23) return -1;
        video->nal_length = (source[21] & 3) + 1;
        size_t pos = 23;
        for (unsigned i = 0; i < source[22]; i++) {
            if (length - pos < 3) return -1;
            unsigned count = uint16_be(source + pos + 1);
            pos += 3;
            if (copy_parameter_sets(ctx, source, length, &pos, capacity, count) < 0) return -1;
        }
    } else {
        if (length < 7) return -1;
        video->nal_length = (source[4] & 3) + 1;
        size_t pos = 6;
        if (copy_parameter_sets(ctx, source, length, &pos, capacity, source[5] & 31) < 0 || pos >= length) return -1;
        unsigned pps = source[pos++];
        if (copy_parameter_sets(ctx, source, length, &pos, capacity, pps) < 0) return -1;
        // High-profile avcC records may also carry SPS extensions.
        if (length - pos >= 4 && (source[pos] & 0xfc) == 0xfc
                && (source[pos + 1] & 0xf8) == 0xf8 && (source[pos + 2] & 0xf8) == 0xf8) {
            unsigned ext = source[pos + 3];
            pos += 4;
            if (copy_parameter_sets(ctx, source, length, &pos, capacity, ext) < 0) return -1;
        }
    }
    return 0;
}

static int convert_nal_lengths(enum AVCodecID codec, const uint8_t *data, size_t size, unsigned length_size, uint8_t *dest) {
    size_t input = 0, output = 0;
    do {
        if (size - input < length_size) return -1;
        uint32_t length = 0;
        for (unsigned i = 0; i < length_size; i++) length = (length << 8) | data[input + i];
        input += length_size;
        if (length > size - input || !valid_nal(codec, data + input, length)
                || output + length + 4 > MAX_PACKET_BYTES) return -1;
        if (dest) {
            start_code(dest + output);
            memcpy(dest + output + 4, data + input, length);
        }
        output += length + 4;
        input += length;
    } while (input < size);
    return (int)output;
}

static int is_non_reference_slice(unsigned type) {
    /* HEVC's _N VCL NAL units: TRAIL_N, TSA_N, STSA_N, RADL_N and RASL_N. */
    return type <= 8 && !(type & 1);
}

/* Treat one demuxer sample as one access unit. Preserve every reference, random access
 * picture, parameter set and sequence boundary, even when they share a packet. */
static int only_non_reference(const uint8_t *data, size_t length, unsigned length_size) {
    size_t position = 0;
    int found = 0;
    while (position < length) {
        size_t bytes = 0;
        if (length_size) {
            if (length - position < length_size) return 0;
            for (unsigned i = 0; i < length_size; i++) bytes = (bytes << 8) | data[position + i];
            position += length_size;
            if (bytes < 2 || length - position < bytes) return 0;
        } else {
            if (length - position < 5) break;
            const uint8_t *end = data + length;
            const uint8_t *one = data + position + 2;
            while (one < end) {
                one = memchr(one, 1, (size_t)(end - one));
                if (!one) break;
                if (!one[-1] && !one[-2]) break;
                one++;
            }
            if (!one || end - one < 3) break;
            position = (size_t)(one - data + 1);
            bytes = 2;
        }
        if ((data[position] & 0x80) || !(data[position + 1] & 7)) return 0;
        unsigned type = (data[position] >> 1) & 63;
        if (type < 32) {
            if (!is_non_reference_slice(type)) return 0;
            found = 1;
        } else if ((type >= 32 && type <= 34) || type == 36 || type == 37) {
            return 0;
        }
        position += bytes;
    }
    return found;
}

static int decoder_send(SoftwareVideo *video, const uint8_t *data, size_t length, int64_t pts) {
    int result;
    if (!data) {
        result = avcodec_send_packet(video->codec, NULL);
    } else {
        if (!length || length > MAX_PACKET_BYTES) return -EINVAL;
        enum AVCodecID codec = video->codec->codec_id;
        unsigned length_size = video->nal_length ? (unsigned)video->nal_length : 4;
        int converted = -1;
        if (codec == AV_CODEC_ID_HEVC || codec == AV_CODEC_ID_H264) {
            // A configuration record's explicit NAL length takes priority. Android
            // extractors can also return Annex B after supplying the original record.
            converted = convert_nal_lengths(codec, data, length, length_size, NULL);
            if (converted < 0 && !starts_with_annexb(codec, data, length)) {
                for (unsigned n = 1; n <= 4 && converted < 0; n++) {
                    length_size = n;
                    converted = convert_nal_lengths(codec, data, length, n, NULL);
                }
                if (converted < 0) return -EINVAL;
            }
            if (codec == AV_CODEC_ID_HEVC && video->skip_non_reference &&
                    only_non_reference(data, length, converted > 0 ? length_size : 0)) return 0;
        }
        result = av_new_packet(video->packet, converted > 0 ? converted : (int)length);
        if (result < 0) return result;
        if (converted > 0) convert_nal_lengths(codec, data, length, length_size, video->packet->data);
        else memcpy(video->packet->data, data, length);
        video->packet->pts = pts < 0 ? AV_NOPTS_VALUE : pts;
        /* Feed in demuxer order. The Java side supplies presentation, not decoding time. */
        video->packet->dts = AV_NOPTS_VALUE;
        result = avcodec_send_packet(video->codec, video->packet);
        av_packet_unref(video->packet);
    }
    if (result == AVERROR(EAGAIN)) return 1;
    if (result == AVERROR_EOF) return 2;
    return result;
}

static int64_t decoder_receive(SoftwareVideo *video) {
    av_frame_unref(video->frame);
    int result = avcodec_receive_frame(video->codec, video->frame);
    if (result == AVERROR(EAGAIN)) return NO_FRAME;
    if (result == AVERROR_EOF) return END_OF_FRAMES;
    if (result < 0) return DECODE_FAILED;
    int64_t pts = video->frame->best_effort_timestamp;
    if (pts == AV_NOPTS_VALUE) pts = video->frame->pts;
    if (pts != AV_NOPTS_VALUE) video->last_pts = pts < 0 ? 0 : pts;
    return video->last_pts;
}

static void decoder_close(SoftwareVideo *video) {
    if (!video) return;
#ifdef __ANDROID__
    gpu_close(video->gpu);
    if (video->window) ANativeWindow_release(video->window);
    sws_freeContext(video->export_yuv);
    free(video->export_pixels);
    free(video->export_rgba);
#endif
    sws_freeContext(video->scaler);
    av_frame_free(&video->frame);
    av_packet_free(&video->packet);
    avcodec_free_context(&video->codec);
    free(video);
}

static SoftwareVideo *decoder_open(int format, const uint8_t *config, size_t length, int width, int threads) {
    // Shared with ReplayVideoPackets.codecFor().
    enum AVCodecID id;
    switch (format) {
        case 1: id = AV_CODEC_ID_HEVC; break;
        case 2: id = AV_CODEC_ID_H264; break;
        case 3: id = AV_CODEC_ID_VP9; break;
        case 4: id = AV_CODEC_ID_AV1; break;
        case 5: id = AV_CODEC_ID_VP8; break;
        default: return NULL;
    }
    const AVCodec *decoder = avcodec_find_decoder(id);
    if (!decoder) return NULL;
    SoftwareVideo *video = calloc(1, sizeof(*video));
    if (!video) return NULL;
    video->codec = avcodec_alloc_context3(decoder);
    video->packet = av_packet_alloc();
    video->frame = av_frame_alloc();
    if (!video->codec || !video->packet || !video->frame || copy_config(video, config, length) < 0) {
        decoder_close(video);
        return NULL;
    }
    video->max_width = width > 0 && width <= MAX_SURFACE_EDGE ? width : 960;
    video->source_matrix = video->full_range = video->tone_transfer = -1;
    video->codec->pkt_timebase = (AVRational){1, 1000000};
    video->codec->thread_type = FF_THREAD_FRAME | FF_THREAD_SLICE;
    video->codec->thread_count = threads < 1 ? 1 : threads > 8 ? 8 : threads;
    video->codec->max_pixels = MAX_CODED_PIXELS;
    if (avcodec_open2(video->codec, decoder, NULL) < 0) {
        decoder_close(video);
        return NULL;
    }
    return video;
}

static int source_matrix(const AVFrame *frame) {
    switch (frame->colorspace) {
        case AVCOL_SPC_BT2020_NCL:
        case AVCOL_SPC_BT2020_CL: return SWS_CS_BT2020;
        case AVCOL_SPC_FCC: return SWS_CS_FCC;
        case AVCOL_SPC_BT470BG: return SWS_CS_ITU601;
        case AVCOL_SPC_SMPTE170M: return SWS_CS_SMPTE170M;
        case AVCOL_SPC_SMPTE240M: return SWS_CS_SMPTE240M;
        default: return frame->height >= 720 ? SWS_CS_ITU709 : SWS_CS_ITU601;
    }
}

static int configure_rgba(SoftwareVideo *video, int width, int height, int *changed) {
    const AVFrame *frame = video->frame;
    *changed = width != video->width || height != video->height;
    int reconfigured = *changed || !video->scaler || video->input_width != frame->width ||
            video->input_height != frame->height || video->input_format != frame->format;
    video->scaler = sws_getCachedContext(video->scaler, frame->width, frame->height, frame->format,
            width, height, AV_PIX_FMT_RGBA, SWS_FAST_BILINEAR, NULL, NULL, NULL);
    if (!video->scaler) return -ENOMEM;
    int matrix = source_matrix(frame), full = frame->color_range == AVCOL_RANGE_JPEG;
    if (reconfigured || video->source_matrix != matrix || video->full_range != full) {
        const int *coefficients = sws_getCoefficients(matrix);
        if (sws_setColorspaceDetails(video->scaler, coefficients, full,
                sws_getCoefficients(SWS_CS_ITU709), 1, 0, 1 << 16, 1 << 16) < 0) return -EINVAL;
        video->source_matrix = matrix;
        video->full_range = full;
        video->input_width = frame->width;
        video->input_height = frame->height;
        video->input_format = frame->format;
    }
    video->width = width;
    video->height = height;
    return 0;
}

static int configure_scaler(SoftwareVideo *video, int *changed) {
    int width = video->frame->width, height = video->frame->height;
    if (width <= 0 || height <= 0 || width > MAX_CODED_EDGE || height > MAX_CODED_EDGE) return -EINVAL;
    int limit = video->max_width;
    if (video->viewport_width > 1 && video->viewport_width < limit) limit = video->viewport_width;
    if (width > limit) {
        height = (int)((int64_t)height * limit / width);
        width = limit;
    }
    if (height > MAX_SURFACE_EDGE) {
        width = (int)((int64_t)width * MAX_SURFACE_EDGE / height);
        height = MAX_SURFACE_EDGE;
    }
    return width < 2 || height < 2 ? -EINVAL : configure_rgba(video,width,height,changed);
}

static double pq_nits(double value) {
    const double m1 = 2610.0 / 16384.0, m2 = 2523.0 / 32.0;
    const double c1 = 3424.0 / 4096.0, c2 = 2413.0 / 128.0, c3 = 2392.0 / 128.0;
    const double x = pow(value, 1.0 / m2);
    return 10000.0 * pow(fmax(x - c1, 0.0) / (c2 - c3 * x), 1.0 / m1);
}

static double hlg_nits(double value) {
    const double a = 0.17883277, b = 0.28466892, c = 0.55991073;
    double linear = value <= 0.5 ? value * value / 3.0 : (exp((value - c) / a) + b) / 12.0;
    return 1000.0 * pow(linear, 1.2);
}

/* Convert HDR to SDR using a soft shoulder and fixed-point lookup tables. */
static void prepare_tone_map(SoftwareVideo *video, int transfer, int primaries) {
    int gamut = primaries == AVCOL_PRI_BT2020 || primaries == AVCOL_PRI_UNSPECIFIED;
    if (video->tone_transfer == transfer && video->to_srgb_gamut == gamut) return;
    video->tone_transfer = transfer;
    video->to_srgb_gamut = gamut;
    for (int i = 0; i < 256; i++) {
        double nits = transfer == AVCOL_TRC_SMPTE2084 ? pq_nits(i / 255.0) : hlg_nits(i / 255.0);
        video->hdr_linear[i] = (uint32_t)lrint(fmin(nits * HDR_LUMA_UNITS, HDR_NITS_RANGE));
    }
    for (int i = 0; i <= HDR_NITS_RANGE; i++) {
        double scale = 1.28 * SDR_PRECISION / (120.0 * HDR_LUMA_UNITS + i);
        video->compression[i] = (uint32_t)lrint(scale * 1024.0);
    }
    for (int i = 0; i <= SDR_PRECISION; i++) {
        double linear = (double)i / SDR_PRECISION;
        double srgb = linear <= 0.0031308 ? 12.92 * linear : 1.055 * pow(linear, 1.0 / 2.4) - 0.055;
        video->sdr_gamma[i] = (uint8_t)lrint(srgb * 255.0);
    }
}

static unsigned scale_hdr_component(int value, unsigned scale) {
    if (value <= 0) return 0;
    unsigned converted = ((uint32_t)value * scale + 512) >> 10;
    return converted > SDR_PRECISION ? SDR_PRECISION : converted;
}

static inline void tone_pixel(const SoftwareVideo *video, uint8_t *p) {
    int r = (int)video->hdr_linear[p[0]], g = (int)video->hdr_linear[p[1]], b = (int)video->hdr_linear[p[2]];
    int luma = (269 * r + 694 * g + 61 * b + 512) >> 10;
    unsigned scale = video->compression[luma];
    if (video->to_srgb_gamut) {
        /* Linear BT.2020 to BT.709/sRGB matrix, rounded to 10 fractional bits. */
        int rr = (1700 * r - 602 * g - 74 * b) / 1024;
        int gg = (-128 * r + 1160 * g - 8 * b) / 1024;
        b = (-19 * r - 103 * g + 1146 * b) / 1024;
        r = rr;
        g = gg;
    }
    p[0] = video->sdr_gamma[scale_hdr_component(r, scale)];
    p[1] = video->sdr_gamma[scale_hdr_component(g, scale)];
    p[2] = video->sdr_gamma[scale_hdr_component(b, scale)];
}

static void tone_map(SoftwareVideo *video, uint8_t *rgba, int stride) {
    int transfer = video->frame->color_trc;
    if (transfer != AVCOL_TRC_SMPTE2084 && transfer != AVCOL_TRC_ARIB_STD_B67) return;
    prepare_tone_map(video, transfer, video->frame->color_primaries);
    for (int y = 0; y < video->height; y++) {
        uint8_t *p = rgba + (size_t)y * stride;
        for (int x = 0; x < video->width; x++, p += 4) {
            tone_pixel(video, p);
        }
    }
}

static int render_rgba(SoftwareVideo *video, uint8_t *rgba, int stride) {
    uint8_t *planes[4] = {rgba, NULL, NULL, NULL};
    int lines[4] = {stride, 0, 0, 0};
    if (sws_scale(video->scaler, (const uint8_t *const *)video->frame->data, video->frame->linesize,
            0, video->frame->height, planes, lines) != video->height) return -EINVAL;
    tone_map(video, rgba, stride);
    return 0;
}

#ifdef __ANDROID__
#include "replay_gpu.inc"
#include "replay_demux.inc"

static SoftwareVideo *handle(jlong pointer) {
    return (SoftwareVideo *)(intptr_t)pointer;
}

JNIEXPORT jlong JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeOpen(JNIEnv *env, jclass owner,
        jobject surface, jint format, jobject config, jint bytes, jint width, jint threads) {
    (void)owner;
    const uint8_t *data = config ? (*env)->GetDirectBufferAddress(env, config) : NULL;
    if (bytes < 0 || (bytes && (!data || (*env)->GetDirectBufferCapacity(env, config) < bytes))) return 0;
    SoftwareVideo *video = decoder_open(format, data, (size_t)bytes, width, threads);
    if (!video) return 0;
    if (surface) video->window = ANativeWindow_fromSurface(env, surface);
    return (jlong)(intptr_t)video;
}

JNIEXPORT jint JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeSend(JNIEnv *env, jclass owner,
        jlong pointer, jobject buffer, jint bytes, jlong pts) {
    (void)owner;
    SoftwareVideo *video = handle(pointer);
    if (!video || bytes < 0) return -EINVAL;
    if (!buffer) return bytes == 0 ? decoder_send(video, NULL, 0, pts) : -EINVAL;
    const uint8_t *data = (*env)->GetDirectBufferAddress(env, buffer);
    if (!data || (*env)->GetDirectBufferCapacity(env, buffer) < bytes) return -EINVAL;
    return decoder_send(video, data, (size_t)bytes, pts);
}

JNIEXPORT jlong JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeReceive(JNIEnv *env, jclass owner, jlong pointer) {
    (void)env; (void)owner;
    SoftwareVideo *video = handle(pointer);
    return video ? decoder_receive(video) : DECODE_FAILED;
}

static int export_size_ok(int w, int h) {
    return w >= 2 && h >= 2 && w <= MAX_CODED_EDGE && h <= MAX_CODED_EDGE &&
            (int64_t)w * h <= MAX_CODED_PIXELS;
}

JNIEXPORT jint JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeRenderExport(JNIEnv *env, jclass owner,
        jlong pointer, jint width, jint height) {
    (void)env; (void)owner;
    SoftwareVideo *video = handle(pointer);
    if (!video || !video->window || !video->frame->data[0] || !export_size_ok(width,height)) return -EINVAL;
    EGLDisplay display = eglGetCurrentDisplay();
    EGLContext context = eglGetCurrentContext();
    EGLSurface draw = eglGetCurrentSurface(EGL_DRAW), read = eglGetCurrentSurface(EGL_READ);
    int rc = gpu_render(video,width,height);
    if (context != EGL_NO_CONTEXT) {
        if (!eglMakeCurrent(display,draw,read,context)) return -EIO;
    } else if (eglGetCurrentContext() != EGL_NO_CONTEXT) {
        if (!eglMakeCurrent(eglGetCurrentDisplay(),EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)) return -EIO;
    }
    return rc;
}

static int reserve_pixels(uint8_t **buffer, size_t *capacity, size_t count) {
    if (count <= *capacity) return 0;
    uint8_t *larger = realloc(*buffer,count);
    if (!larger) return -ENOMEM;
    *buffer = larger;
    *capacity = count;
    return 0;
}

// Rotate directly into tight I420, plane by plane. w and h describe the input plane.
static void export_plane(uint8_t *dst, const uint8_t *src, int stride, int w, int h, int rotation) {
    for (int y = 0; y < h; ++y) {
        const uint8_t *row = src + (ptrdiff_t)y * stride;
        if (rotation == 0) memcpy(dst+(size_t)y*w,row,w);
        else if (rotation == 180) {
            uint8_t *out = dst+(size_t)(h-1-y)*w;
            for (int x = 0; x < w; ++x) out[w-1-x] = row[x];
        } else if (rotation == 90) {
            for (int x = 0; x < w; ++x) dst[(size_t)x*h + h-1-y] = row[x];
        } else {
            for (int x = 0; x < w; ++x) dst[(size_t)(w-1-x)*h + y] = row[x];
        }
    }
}

JNIEXPORT jint JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeCopyI420(JNIEnv *env, jclass owner,
        jlong pointer, jbyteArray dest, jint width, jint height, jint rotation) {
    (void)owner;
    SoftwareVideo *v = handle(pointer);
    if (!v || !dest || !v->frame->data[0] || !export_size_ok(width,height) || ((width|height)&1) ||
            (rotation!=0 && rotation!=90 && rotation!=180 && rotation!=270)) return -EINVAL;
    const size_t area = (size_t)width*height;
    if ((size_t)(*env)->GetArrayLength(env,dest) < area+area/2) return -EINVAL;
    int sideways = rotation==90 || rotation==270;
    int w = sideways ? height : width, h = sideways ? width : height;
    const AVFrame *frame = v->frame;
    const uint8_t *src[4] = {frame->data[0],frame->data[1],frame->data[2],frame->data[3]};
    int stride[4];
    memcpy(stride,frame->linesize,sizeof(stride));
    enum AVPixelFormat fmt = frame->format;
    int sw = frame->width, sh = frame->height;
    int matrix = source_matrix(frame), full = frame->color_range==AVCOL_RANGE_JPEG || fmt==AV_PIX_FMT_YUVJ420P;
    if (frame->color_trc==AVCOL_TRC_SMPTE2084 || frame->color_trc==AVCOL_TRC_ARIB_STD_B67) {
        // Use the same SDR tone-map as the playback/GPU renderer before feeding an AVC encoder.
        int changed, rgba_stride = (4*w+63)&~63;
        if (configure_rgba(v,w,h,&changed)<0 ||
                reserve_pixels(&v->export_rgba,&v->export_rgba_capacity,(size_t)rgba_stride*h+64)<0 ||
                render_rgba(v,v->export_rgba,rgba_stride)<0) return -EINVAL;
        src[0]=v->export_rgba; src[1]=src[2]=src[3]=NULL;
        stride[0]=rgba_stride; stride[1]=stride[2]=stride[3]=0;
        fmt=AV_PIX_FMT_RGBA; sw=w; sh=h; matrix=SWS_CS_ITU709; full=1;
    }
    if (fmt!=AV_PIX_FMT_YUV420P || sw!=w || sh!=h || full) {
        v->export_yuv=sws_getCachedContext(v->export_yuv,sw,sh,fmt,w,h,AV_PIX_FMT_YUV420P,
                SWS_BILINEAR,NULL,NULL,NULL);
        if (!v->export_yuv) return -ENOMEM;
        const int *coeff=sws_getCoefficients(matrix);
        if (sws_setColorspaceDetails(v->export_yuv,coeff,full,coeff,0,0,1<<16,1<<16)<0) return -EINVAL;
        int ls[4]={(w+63)&~63,((w/2)+63)&~63,((w/2)+63)&~63,0};
        size_t y_size=(size_t)ls[0]*h, c_size=(size_t)ls[1]*(h/2);
        if (reserve_pixels(&v->export_pixels,&v->export_capacity,y_size+2*c_size+64)<0) return -ENOMEM;
        uint8_t *pixels[4]={v->export_pixels,v->export_pixels+y_size,v->export_pixels+y_size+c_size,NULL};
        if (sws_scale(v->export_yuv,src,stride,0,sh,pixels,ls)!=h) return -EINVAL;
        src[0]=pixels[0]; src[1]=pixels[1]; src[2]=pixels[2];
        memcpy(stride,ls,sizeof(stride));
    }
    if (!src[1] || !src[2]) return -EINVAL;
    uint8_t *dst=(*env)->GetPrimitiveArrayCritical(env,dest,NULL);
    if (!dst) return -ENOMEM;
    export_plane(dst,src[0],stride[0],w,h,rotation);
    export_plane(dst+area,src[1],stride[1],w/2,h/2,rotation);
    export_plane(dst+area+area/4,src[2],stride[2],w/2,h/2,rotation);
    (*env)->ReleasePrimitiveArrayCritical(env,dest,dst,0);
    return 0;
}

JNIEXPORT jint JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeRender(JNIEnv *env, jclass owner, jlong pointer, jint viewport_width) {
    (void)env; (void)owner;
    SoftwareVideo *video = handle(pointer);
    if (!video || !video->frame->data[0]) return -EINVAL;
    if (!video->window) return 1;
    if (!video->gpu_unavailable) {
        if (gpu_render(video,0,0) == 0) return 0;
        gpu_close(video->gpu);
        video->gpu = NULL;
        video->gpu_unavailable = 1;
        video->width = video->height = 0;
        __android_log_print(ANDROID_LOG_INFO, "ReplaySoftwareVideo", "Using CPU color conversion for this surface");
    }
    video->viewport_width = viewport_width;
    int changed;
    int result = configure_scaler(video, &changed);
    if (result < 0) return result;
    if (changed && ANativeWindow_setBuffersGeometry(video->window, video->width, video->height,
            WINDOW_FORMAT_RGBA_8888) < 0) {
        video->width = video->height = 0;
        return 1;
    }
    if (changed) {
        __android_log_print(ANDROID_LOG_INFO, "ReplaySoftwareVideo", "CPU output %dx%d, fitted width %d",
                video->width, video->height, viewport_width);
    }
    ANativeWindow_Buffer output;
    if (ANativeWindow_lock(video->window, &output, NULL) < 0) return 1;
    if (!output.bits || output.width < video->width || output.height < video->height ||
            output.stride < video->width || output.format != WINDOW_FORMAT_RGBA_8888) {
        result = -EINVAL;
    } else {
        result = render_rgba(video, output.bits, output.stride * 4);
    }
    if (ANativeWindow_unlockAndPost(video->window) < 0 && result == 0) return 1;
    return result;
}

JNIEXPORT void JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeFlush(JNIEnv *env, jclass owner, jlong pointer) {
    (void)env; (void)owner;
    SoftwareVideo *video = handle(pointer);
    if (!video) return;
    avcodec_flush_buffers(video->codec);
    av_packet_unref(video->packet);
    av_frame_unref(video->frame);
    video->last_pts = 0;
    video->skip_non_reference = 0;
    video->codec->skip_frame = AVDISCARD_DEFAULT;
}

JNIEXPORT void JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeSetFast(JNIEnv *env, jclass owner,
        jlong pointer, jboolean enabled) {
    (void)env; (void)owner;
    SoftwareVideo *video = handle(pointer);
    if (!video) return;
    video->skip_non_reference = enabled == JNI_TRUE;
    if (video->codec->codec_id == AV_CODEC_ID_H264)
        video->codec->skip_frame = enabled ? AVDISCARD_NONREF : AVDISCARD_DEFAULT;
}

JNIEXPORT void JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeSetSurface(JNIEnv *env, jclass owner,
        jlong pointer, jobject surface) {
    (void)owner;
    SoftwareVideo *video = handle(pointer);
    if (!video) return;
    ANativeWindow *replacement = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
    gpu_close(video->gpu);
    video->gpu = NULL;
    video->gpu_unavailable = 0;
    if (video->window) ANativeWindow_release(video->window);
    video->window = replacement;
    video->width = video->height = 0;
}

JNIEXPORT void JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeClose(JNIEnv *env, jclass owner, jlong pointer) {
    (void)env; (void)owner;
    decoder_close(handle(pointer));
}
#endif
