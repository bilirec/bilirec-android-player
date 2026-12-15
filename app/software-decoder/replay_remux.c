/* SPDX-License-Identifier: LGPL-2.1-or-later */
#define _FILE_OFFSET_BITS 64
#include <errno.h>
#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <libavcodec/avcodec.h>
#include <libavcodec/mpeg4audio.h>
#include <libavformat/avformat.h>
#include <libavutil/mem.h>

/* Android opens SAF permissions in Java. FFmpeg receives only these two descriptors. */
typedef struct {
    int fd, seekable;
    int64_t offset, size, pos, bytes_read, next_report, copied;
    JNIEnv *env;
    jobject progress;
    jmethodID update;
} FileIO;

static int report(FileIO *io) {
    if ((*io->env)->ExceptionCheck(io->env)) return AVERROR_EXIT;
    (*io->env)->CallVoidMethod(io->env, io->progress, io->update, (jlong)io->copied);
    return (*io->env)->ExceptionCheck(io->env) ? AVERROR_EXIT : 0;
}

static int input_read(void *ctx, uint8_t *buf, int len) {
    FileIO *io = ctx;
    if (io->bytes_read >= io->next_report) {
        if (report(io) < 0) return AVERROR_EXIT;
        io->next_report = io->bytes_read + 262144;
    }
    if (io->size >= 0) {
        int64_t left = io->size - io->pos;
        if (left <= 0) return AVERROR_EOF;
        if (len > left) len = (int)left;
    }
    ssize_t n;
    do {
        n = io->seekable ? pread64(io->fd, buf, len, io->offset + io->pos) : read(io->fd, buf, len);
    } while (n < 0 && errno == EINTR);
    if (n <= 0) return n < 0 ? AVERROR(errno) : AVERROR_EOF;
    io->pos += n;
    io->bytes_read += n;
    return (int)n;
}

static int output_write(void *ctx, const uint8_t *buf, int len) {
    FileIO *io = ctx;
    int done = 0;
    while (done < len) {
        ssize_t n = pwrite64(io->fd, buf + done, len - done, io->pos + done);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return AVERROR(n < 0 ? errno : EIO);
        done += (int)n;
    }
    io->pos += done;
    if (io->pos > io->size) io->size = io->pos;
    return done;
}

static int64_t seek_file(void *ctx, int64_t offset, int whence) {
    FileIO *io = ctx;
    whence &= ~AVSEEK_FORCE;
    if (whence == AVSEEK_SIZE) return io->size >= 0 ? io->size : AVERROR(ENOSYS);
    if (!io->seekable) return AVERROR(ESPIPE);
    int64_t base = whence == SEEK_SET ? 0 : whence == SEEK_CUR ? io->pos : io->size;
    if (base < 0 || (whence != SEEK_SET && whence != SEEK_CUR && whence != SEEK_END) ||
        offset < -base || offset > INT64_MAX - base || base + offset > INT64_MAX - io->offset)
        return AVERROR(EINVAL);
    return io->pos = base + offset;
}

static AVIOContext *open_io(FileIO *file, int write) {
    const int buffer_size = 65536;
    unsigned char *buffer = av_malloc(buffer_size);
    if (!buffer) return NULL;
    AVIOContext *io = avio_alloc_context(buffer, buffer_size, write, file,
            write ? NULL : input_read, write ? output_write : NULL, file->seekable ? seek_file : NULL);
    if (!io) av_free(buffer);
    return io;
}

static void close_io(AVIOContext **io) {
    if (!*io) return;
    av_freep(&(*io)->buffer);
    avio_context_free(io);
}

/* A transport stream may declare only the elementary stream type in its PMT.
   Read the configuration already parsed from the bitstream, without a decoder. */
static void video_dimensions(AVStream *stream) {
    AVCodecParserContext *parser = av_stream_get_parser(stream);
    if (parser && parser->width > 0 && parser->height > 0 && stream->codecpar->width <= 0) {
        stream->codecpar->width = parser->width;
        stream->codecpar->height = parser->height;
    }
}

// FLV metadata is optional. FFmpeg's VP9 packet parser reports keyframes,
// but leaves dimensions to a decoder. The keyframe's fixed header has them.
static void vp9_dimensions(AVCodecParameters *par, const AVPacket *pkt) {
    if (par->codec_id!=AV_CODEC_ID_VP9 || pkt->size<12 || !(pkt->flags&AV_PKT_FLAG_KEY)) return;
    GetBitContext bits;
    if (init_get_bits8(&bits,pkt->data,pkt->size)<0 || get_bits(&bits,2)!=2) return;
    int profile=get_bits1(&bits);
    profile|=get_bits1(&bits)<<1;
    if ((profile==3 && get_bits1(&bits)) || get_bits1(&bits) || get_bits1(&bits)) return;
    skip_bits(&bits,2); // show_frame, error_resilient_mode
    if (get_bits(&bits,24)!=0x498342) return;
    int depth = profile>=2 ? 1 + get_bits1(&bits) : 0;
    int colorspace=get_bits(&bits,3);
    int chroma = 0, full = 0;
    if (colorspace!=7) {
        full=get_bits1(&bits);
        if (profile&1) {
            int sx=get_bits1(&bits), sy=get_bits1(&bits);
            if (get_bits1(&bits)) return;
            chroma = sx ? (sy ? 0 : 1) : (sy ? 2 : 3);
        }
    } else {
        if (!(profile&1)) return;
        if (get_bits1(&bits)) return;
        full=1;
        chroma=4;
    }
    if (get_bits_left(&bits)<32) return;
    static const enum AVPixelFormat pix_fmt[][3] = {
        {AV_PIX_FMT_YUV420P,AV_PIX_FMT_YUV420P10LE,AV_PIX_FMT_YUV420P12LE},
        {AV_PIX_FMT_YUV422P,AV_PIX_FMT_YUV422P10LE,AV_PIX_FMT_YUV422P12LE},
        {AV_PIX_FMT_YUV440P,AV_PIX_FMT_YUV440P10LE,AV_PIX_FMT_YUV440P12LE},
        {AV_PIX_FMT_YUV444P,AV_PIX_FMT_YUV444P10LE,AV_PIX_FMT_YUV444P12LE},
        {AV_PIX_FMT_GBRP,AV_PIX_FMT_GBRP10LE,AV_PIX_FMT_GBRP12LE}
    };
    static const enum AVColorSpace spaces[8] = { AVCOL_SPC_UNSPECIFIED,AVCOL_SPC_BT470BG,
        AVCOL_SPC_BT709,AVCOL_SPC_SMPTE170M,AVCOL_SPC_SMPTE240M,AVCOL_SPC_BT2020_NCL,
        AVCOL_SPC_RESERVED,AVCOL_SPC_RGB };
    par->profile=profile;
    par->format=pix_fmt[chroma][depth];
    par->color_space=spaces[colorspace];
    par->color_range=full ? AVCOL_RANGE_JPEG : AVCOL_RANGE_MPEG;
    par->width=get_bits(&bits,16)+1;
    par->height=get_bits(&bits,16)+1;
}

static int adts_config(AVCodecParameters *p, const AVPacket *pkt) {
    static const int rates[] = {96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
    const uint8_t *a = pkt->data;
    if (pkt->size < 7 || a[0] != 0xff || (a[1] & 0xf6) != 0xf0) return 0;
    int rate = (a[2] >> 2) & 15, channels = ((a[2] & 1) << 2) | (a[3] >> 6);
    if (rate >= sizeof(rates)/sizeof(rates[0])) return 0;
    if (!p->sample_rate) p->sample_rate = rates[rate];
    if (!p->frame_size) p->frame_size = 1024;
    if (!p->ch_layout.nb_channels && channels)
        av_channel_layout_default(&p->ch_layout, channels == 7 ? 8 : channels);
    return 1024 * ((a[6] & 3) + 1);
}

// Classic FLV's 2-bit audio rate cannot represent 48 kHz. The AAC sequence
// header carries the actual rate/channels, including explicit SBR and PS.
static void flv_aac_config(AVCodecParameters *par) {
    if (!par || par->codec_id!=AV_CODEC_ID_AAC || !par->extradata || par->extradata_size<=0) return;
    MPEG4AudioConfig asc = {0};
    if (avpriv_mpeg4audio_get_config2(&asc,par->extradata,par->extradata_size,1,NULL)<0) return;
    int rate = asc.sbr==1 && asc.ext_sample_rate>0 ? asc.ext_sample_rate : asc.sample_rate;
    if (rate>0) par->sample_rate=rate;
    int channels = asc.ps==1 && asc.channels==1 ? 2 : asc.channels;
    if (channels>0 && par->ch_layout.nb_channels!=channels) {
        av_channel_layout_uninit(&par->ch_layout);
        av_channel_layout_default(&par->ch_layout,channels);
    }
    if (asc.object_type==AOT_AAC_LC && rate>0 && asc.sample_rate>0) {
        par->frame_size=(asc.frame_length_short ? 960 : 1024) * (rate>asc.sample_rate ? 2 : 1);
    }
}

static int remux(FileIO *source, FileIO *target) {
    int rc = AVERROR(ENOMEM), video = -1, audio = -1, frames = 0, audio_packets = 0;
    AVIOContext *reader = open_io(source, 0), *writer = open_io(target, 1);
    AVFormatContext *in = avformat_alloc_context(), *out = NULL;
    AVPacket *pkt = av_packet_alloc();
    AVPacket *prefix[512] = {0};
    int prefix_len = 0, next = 0;
    int mapping[2] = {-1, -1};
    if (!reader || !writer || !in || !pkt) goto done;
    in->pb = reader;
    in->flags |= AVFMT_FLAG_CUSTOM_IO;
    /* Accept local file containers only. No network protocols or playlists. */
    if ((rc = avformat_open_input(&in, NULL, NULL, NULL)) < 0 ||
        (rc = avformat_find_stream_info(in, NULL)) < 0 ||
        (rc = avformat_alloc_output_context2(&out, NULL, "mp4", NULL)) < 0) goto done;
    out->pb = writer;
    out->flags |= AVFMT_FLAG_CUSTOM_IO | AVFMT_FLAG_AUTO_BSF;
    for (unsigned i = 0; i < in->nb_streams; i++) {
        AVStream *s = in->streams[i];
        if (s->codecpar->codec_type == AVMEDIA_TYPE_VIDEO && !(s->disposition & AV_DISPOSITION_ATTACHED_PIC)
                && video < 0) video = i;
        else if (s->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && audio < 0) audio = i;
    }
    if (video < 0) { rc = AVERROR_STREAM_NOT_FOUND; goto done; }
    video_dimensions(in->streams[video]);
    AVCodecParameters *audio_par = audio < 0 ? NULL : in->streams[audio]->codecpar;
    int transport = !strcmp(in->iformat->name,"mpegts");
    if (!strcmp(in->iformat->name,"flv")) flv_aac_config(audio_par);
    int64_t prefix_bytes = 0;
    AVStream *video_stream = in->streams[video];
    while (video_stream->codecpar->width<=0 || video_stream->codecpar->height<=0 ||
           (video_stream->codecpar->codec_id==AV_CODEC_ID_VP9 && video_stream->codecpar->format<0) ||
           (transport && audio_par && audio_par->codec_id==AV_CODEC_ID_AAC &&
            (!audio_par->sample_rate || !audio_par->ch_layout.nb_channels))) {
        if (prefix_len >= 512 || prefix_bytes >= 16777216) { rc=AVERROR_INVALIDDATA; goto done; }
        if ((rc = av_read_frame(in, pkt)) < 0) goto done;
        if (pkt->stream_index == video) {
            video_dimensions(video_stream);
            vp9_dimensions(video_stream->codecpar,pkt);
        }
        if (pkt->stream_index == audio && transport && audio_par->codec_id==AV_CODEC_ID_AAC)
            adts_config(audio_par, pkt);
        prefix_bytes += pkt->size;
        if (!(prefix[prefix_len] = av_packet_alloc())) { rc=AVERROR(ENOMEM); goto done; }
        av_packet_move_ref(prefix[prefix_len++], pkt);
    }
    for (int n = 0; n < 2; n++) {
        int i = n == 0 ? video : audio;
        if (i < 0) continue;
        AVStream *src = in->streams[i], *dest = avformat_new_stream(out, NULL);
        if (!dest) { rc = AVERROR(ENOMEM); goto done; }
        if ((rc = avcodec_parameters_copy(dest->codecpar, src->codecpar)) < 0) goto done;
        /* Container-specific TS stream type IDs are not MP4 sample entries. */
        if (src->codecpar->codec_id != AV_CODEC_ID_HEVC ||
            (src->codecpar->codec_tag != MKTAG('h','v','c','1') && src->codecpar->codec_tag != MKTAG('h','e','v','1')))
            dest->codecpar->codec_tag = 0;
        dest->time_base = src->time_base;
        dest->avg_frame_rate = src->avg_frame_rate;
        dest->sample_aspect_ratio = src->sample_aspect_ratio;
        mapping[n] = dest->index;
    }
    if ((rc = avformat_write_header(out, NULL)) < 0) goto done;
    int64_t origin = in->start_time;
    int64_t next_audio_pts = AV_NOPTS_VALUE, payload_bytes = 0;
    for (;;) {
        if (next < prefix_len) av_packet_move_ref(pkt, prefix[next++]);
        else if ((rc = av_read_frame(in, pkt)) < 0) break;
        int n = pkt->stream_index == video ? 0 : pkt->stream_index == audio ? 1 : -1;
        if (n >= 0) {
            AVStream *src = in->streams[pkt->stream_index], *dest = out->streams[mapping[n]];
            int samples = n == 1 && transport && src->codecpar->codec_id == AV_CODEC_ID_AAC ? adts_config(src->codecpar, pkt) : 0;
            if (samples > 0 && src->codecpar->sample_rate > 0) {
                AVRational clock = {1, src->codecpar->sample_rate};
                if (pkt->pts == AV_NOPTS_VALUE) pkt->pts = next_audio_pts;
                if (pkt->dts == AV_NOPTS_VALUE) pkt->dts = pkt->pts;
                if (pkt->pts != AV_NOPTS_VALUE) {
                    next_audio_pts = av_add_stable(src->time_base, pkt->pts, clock, samples);
                    pkt->duration = next_audio_pts - pkt->pts;
                }
            }
            if (origin == AV_NOPTS_VALUE && pkt->pts != AV_NOPTS_VALUE)
                origin = av_rescale_q(pkt->pts, src->time_base, AV_TIME_BASE_Q);
            if (origin != AV_NOPTS_VALUE) {
                int64_t start = av_rescale_q(origin, AV_TIME_BASE_Q, src->time_base);
                if (pkt->pts != AV_NOPTS_VALUE) pkt->pts -= start;
                if (pkt->dts != AV_NOPTS_VALUE) pkt->dts -= start;
            }
            av_packet_rescale_ts(pkt, src->time_base, dest->time_base);
            pkt->stream_index = dest->index;
            /* Count samples consumed for the actual output. Input duration/index
               probes seek to the tail and back before the first packet is written. */
            payload_bytes += pkt->size;
            int64_t end = pkt->pos >= 0 && pkt->pos <= INT64_MAX - pkt->size ?
                    pkt->pos + pkt->size : payload_bytes;
            if (end > source->copied) source->copied = end;
            pkt->pos = -1;
            if ((rc = av_interleaved_write_frame(out, pkt)) < 0) goto done;
            if (n == 0) frames++;
            else audio_packets++;
            /* Also catch cancellation during packet replay after probing/seek. */
            if (((frames + audio_packets) & 255) == 0 && report(source) < 0) { rc=AVERROR_EXIT; goto done; }
        }
        av_packet_unref(pkt);
    }
    if (rc != AVERROR_EOF || reader->error < 0) {
        if (reader->error < 0) rc = reader->error;
        goto done;
    }
    if (!frames || (audio >= 0 && !audio_packets)) { rc=AVERROR_INVALIDDATA; goto done; }
    rc = av_write_trailer(out);
    avio_flush(writer);
    if (writer->error < 0) rc = writer->error;
done:
    for (int i = 0; i < prefix_len; i++) av_packet_free(&prefix[i]);
    av_packet_free(&pkt);
    avformat_close_input(&in);
    avformat_free_context(out);
    close_io(&writer);
    close_io(&reader);
    return rc;
}

JNIEXPORT jint JNICALL Java_io_github_bilirec_localplayer_ReplayContainerRemux_copyTracks(
        JNIEnv *env, jclass type, jint input, jlong offset, jlong size, jint output, jobject progress) {
    (void)type;
    jclass callback = (*env)->GetObjectClass(env, progress);
    if (!callback) return AVERROR_EXTERNAL;
    FileIO src = {.fd=input,.offset=offset,.size=size,.env=env,.progress=progress,
                  .update=(*env)->GetMethodID(env, callback, "update", "(J)V")};
    if (!src.update) return AVERROR_EXTERNAL;
    src.seekable = lseek64(input, 0, SEEK_CUR) >= 0;
    if (offset < 0 || (!src.seekable && offset != 0) || (size > 0 && size > INT64_MAX - offset))
        return AVERROR(EINVAL);
    if (size < 0 && src.seekable) {
        struct stat64 st;
        if (fstat64(input, &st) == 0 && S_ISREG(st.st_mode) && st.st_size >= offset)
            src.size = st.st_size - offset;
    }
    FileIO dest = {.fd=output,.seekable=1};
    return remux(&src, &dest);
}
