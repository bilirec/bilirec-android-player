/* Seekable, read-only demuxing for files whose video track is unknown to the
 * Android extractor. All bytes come from the application's selected source. */
#include <libavformat/avformat.h>
#include <libavutil/dict.h>
#include <libavutil/mathematics.h>

enum { DEMUX_READ_BYTES = 64 * 1024 };

typedef struct {
    JNIEnv *env;  /* All demux operations run synchronously on one Java worker. */
    jobject source;
    jbyteArray transfer;
    jmethodID read_at;
    int64_t position, size, origin_us, estimated_pts;
    AVFormatContext *format;
    AVIOContext *io;
    AVPacket *packet;
    int track, codec, audio, fresh;
    int64_t audio_duration_us;
} ReplayDemux;

static int demux_read_bytes(void *opaque, uint8_t *data, int requested) {
    ReplayDemux *demux = opaque;
    JNIEnv *env = demux->env;
    int limit = requested < DEMUX_READ_BYTES ? requested : DEMUX_READ_BYTES;
    jint count = (*env)->CallIntMethod(env, demux->source, demux->read_at,
            (jlong)demux->position, demux->transfer, (jint)0, (jint)limit);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return AVERROR(EIO);
    }
    if (count == -1) return AVERROR_EOF;
    if (count <= 0 || count > limit) return AVERROR(EIO);
    (*env)->GetByteArrayRegion(env, demux->transfer, 0, count, (jbyte *)data);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return AVERROR(EIO);
    }
    demux->position += count;
    return count;
}

static int64_t demux_seek_bytes(void *opaque, int64_t offset, int whence) {
    ReplayDemux *demux = opaque;
    whence &= ~AVSEEK_FORCE;
    if (whence == AVSEEK_SIZE) return demux->size;
    int64_t base;
    switch (whence) {
        case SEEK_SET: base = 0; break;
        case SEEK_CUR: base = demux->position; break;
        case SEEK_END: base = demux->size; break;
        default: return AVERROR(EINVAL);
    }
    if (base < 0 || offset < -base || offset > INT64_MAX - base) return AVERROR(EINVAL);
    return demux->position = base + offset;
}

static int deny_demux_subfile(AVFormatContext *ctx, AVIOContext **io, const char *url,
        int flags, AVDictionary **options) {
    (void)ctx; (void)io; (void)url; (void)flags; (void)options;
    return AVERROR(EPERM);
}

static void demux_close(JNIEnv *env, ReplayDemux *demux) {
    if (!demux) return;
    demux->env = env;
    avformat_close_input(&demux->format);
    if (demux->io) av_freep(&demux->io->buffer);
    avio_context_free(&demux->io);
    av_packet_free(&demux->packet);
    if (demux->source) (*env)->DeleteGlobalRef(env, demux->source);
    if (demux->transfer) (*env)->DeleteGlobalRef(env, demux->transfer);
    free(demux);
}

static int demux_codec(enum AVCodecID id) {
    switch (id) {
        case AV_CODEC_ID_HEVC: return 1;
        case AV_CODEC_ID_H264: return 2;
        case AV_CODEC_ID_VP9: return 3;
        case AV_CODEC_ID_AV1: return 4;
        case AV_CODEC_ID_VP8: return 5;
        default: return 0;
    }
}

static int audio_codec(enum AVCodecID codec) {
    switch (codec) {
        case AV_CODEC_ID_AAC: return 1;
        case AV_CODEC_ID_MP3: return 2;
        case AV_CODEC_ID_OPUS: return 3;
        case AV_CODEC_ID_FLAC: return 4;
        case AV_CODEC_ID_AC3: return 5;
        case AV_CODEC_ID_EAC3: return 6;
        case AV_CODEC_ID_MP2: return 7;
        default: return 0;
    }
}

static jlong demux_open(JNIEnv *env, jobject source, int select_audio) {
    if (!source) return 0;
    ReplayDemux *d = calloc(1, sizeof(*d));
    if (!d) return 0;
    d->env = env;
    d->track = -1;
    d->fresh = 1;
    jclass cls = (*env)->GetObjectClass(env, source);
    d->read_at = (*env)->GetMethodID(env, cls, "readAt", "(J[BII)I");
    jmethodID get_size = (*env)->GetMethodID(env, cls, "getSize", "()J");
    if (!d->read_at || !get_size) goto fail;
    d->size = (*env)->CallLongMethod(env, source, get_size);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        goto fail;
    }
    if (d->size <= 0) goto fail;
    d->source = (*env)->NewGlobalRef(env, source);
    jbyteArray bytes = (*env)->NewByteArray(env, DEMUX_READ_BYTES);
    if (!d->source || !bytes) goto fail;
    d->transfer = (*env)->NewGlobalRef(env, bytes);
    (*env)->DeleteLocalRef(env, bytes);
    if (!d->transfer) goto fail;
    d->format = avformat_alloc_context();
    d->packet = av_packet_alloc();
    if (!d->format || !d->packet) goto fail;
    uint8_t *buf = av_mallocz(DEMUX_READ_BYTES);
    if (!buf) goto fail;
    d->io = avio_alloc_context(buf, DEMUX_READ_BYTES, 0, d, demux_read_bytes, NULL, demux_seek_bytes);
    if (!d->io) {
        av_freep(&buf);
        goto fail;
    }
    d->format->pb = d->io;
    d->format->flags |= AVFMT_FLAG_CUSTOM_IO;
    d->format->io_open = deny_demux_subfile;
    AVDictionary *options = NULL;
    av_dict_set(&options, "format_whitelist", "mov,matroska,webm", 0);
    av_dict_set(&options, "max_streams", "64", 0);
    int rc = avformat_open_input(&d->format, NULL, NULL, &options);
    av_dict_free(&options);
    if (rc < 0) goto fail;
    for (unsigned i = 0; i < d->format->nb_streams; ++i) {
        const AVStream *st = d->format->streams[i];
        const AVCodecParameters *par = st->codecpar;
        if (par->codec_type == AVMEDIA_TYPE_AUDIO) {
            d->audio = 1;
            if (st->duration > 0) {
                int64_t length = av_rescale_q(st->duration, st->time_base, AV_TIME_BASE_Q);
                if (length > d->audio_duration_us) d->audio_duration_us = length;
            }
        }
        int codec;
        if (select_audio) {
            if (par->codec_type!=AVMEDIA_TYPE_AUDIO) continue;
            codec=audio_codec(par->codec_id);  // Keep an unrecognized audio track visible to the caller.
        } else {
            codec=demux_codec(par->codec_id);
            if (!codec || par->codec_type!=AVMEDIA_TYPE_VIDEO || (st->disposition&AV_DISPOSITION_ATTACHED_PIC) ||
                    par->width<=0 || par->height<=0 || (int64_t)par->width*par->height>MAX_CODED_PIXELS) continue;
        }
        if (par->extradata_size<0 || par->extradata_size>MAX_CONFIG_BYTES) continue;
        if (d->track < 0 || ((st->disposition & AV_DISPOSITION_DEFAULT) &&
                !(d->format->streams[d->track]->disposition & AV_DISPOSITION_DEFAULT))) {
            d->track = (int)i;
            d->codec = codec;
        }
    }
    if (d->track < 0) goto fail;
    for (unsigned i = 0; i < d->format->nb_streams; ++i) {
        if ((int)i != d->track) d->format->streams[i]->discard = AVDISCARD_ALL;
    }
    d->origin_us = d->format->start_time == AV_NOPTS_VALUE ? 0 : d->format->start_time;
    return (jlong)(intptr_t)d;
fail:
    demux_close(env, d);
    return 0;
}

JNIEXPORT jlong JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeDemuxOpen(JNIEnv *env, jclass owner,jobject source) {
    (void)owner;
    return demux_open(env,source,0);
}

JNIEXPORT jlong JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeAudioOpen(JNIEnv *env, jclass owner,jobject source) {
    (void)owner;
    return demux_open(env,source,1);
}

JNIEXPORT jlongArray JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeAudioInfo(JNIEnv *env,jclass owner,jlong pointer) {
    (void)owner;
    ReplayDemux *d=(ReplayDemux *)(intptr_t)pointer;
    if (!d) return NULL;
    AVStream *st=d->format->streams[d->track];
    const AVCodecParameters *p=st->codecpar;
    if (p->codec_type!=AVMEDIA_TYPE_AUDIO) return NULL;
    int64_t start=st->start_time==AV_NOPTS_VALUE ? 0 :
            av_sat_sub64(av_rescale_q(st->start_time,st->time_base,AV_TIME_BASE_Q),d->origin_us);
    int64_t end=st->duration>0 ? av_sat_add64(start,av_rescale_q(st->duration,st->time_base,AV_TIME_BASE_Q)) : -1;
    int rate=p->sample_rate, channels=p->ch_layout.nb_channels;
    int delay=p->initial_padding, preroll=p->seek_preroll;
    if (p->codec_id==AV_CODEC_ID_OPUS) {
        rate=48000;  // The Opus granule clock is independent of the encoder's input rate.
        if (p->extradata_size>=19 && !memcmp(p->extradata,"OpusHead",8)) {
            if (delay<=0) delay=p->extradata[10] | ((unsigned)p->extradata[11]<<8);
            channels=p->extradata[9];
        }
        if (preroll<=0) preroll=3840;
    }
    jlong values[]={d->codec,rate,channels,start,end,delay,preroll,p->trailing_padding};
    const jsize count=(jsize)(sizeof(values)/sizeof(values[0]));
    jlongArray result=(*env)->NewLongArray(env,count);
    if (result) (*env)->SetLongArrayRegion(env,result,0,count,values);
    return result;
}

JNIEXPORT jlongArray JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeDemuxInfo(JNIEnv *env, jclass owner, jlong pointer) {
    (void)owner;
    ReplayDemux *d = (ReplayDemux *)(intptr_t)pointer;
    if (!d) return NULL;
    AVStream *st = d->format->streams[d->track];
    int64_t duration = d->format->duration;
    if (duration <= 0 && st->duration > 0) duration = av_rescale_q(st->duration, st->time_base, AV_TIME_BASE_Q);
    int64_t video_end_us = 0;
    if (st->duration > 0) {
        int64_t begin = st->start_time == AV_NOPTS_VALUE ? 0 :
                av_sat_sub64(av_rescale_q(st->start_time,st->time_base,AV_TIME_BASE_Q),d->origin_us);
        video_end_us = av_sat_add64(begin,av_rescale_q(st->duration,st->time_base,AV_TIME_BASE_Q));
    }
    AVRational rate = st->avg_frame_rate;
    if (rate.num <= 0 || rate.den <= 0) rate = st->r_frame_rate;
    int clockwise = 0;
    for (int i = 0; i < st->codecpar->nb_coded_side_data; ++i) {
        const AVPacketSideData *side = &st->codecpar->coded_side_data[i];
        if (side->type != AV_PKT_DATA_DISPLAYMATRIX || side->size < 9 * sizeof(int32_t)) continue;
        int32_t m[9];
        memcpy(m,side->data,sizeof(m));
        if (m[0]==0 && m[4]==0 && m[1]>0 && m[3]<0) clockwise = 90;
        else if (m[0]<0 && m[4]<0 && m[1]==0 && m[3]==0) clockwise = 180;
        else if (m[0]==0 && m[4]==0 && m[1]<0 && m[3]>0) clockwise = 270;
        break;
    }
    jlong values[] = {d->codec, st->codecpar->width, st->codecpar->height, duration, d->audio, d->audio_duration_us,
                      video_end_us, rate.num, rate.den, clockwise};
    const jsize count = (jsize)(sizeof(values)/sizeof(values[0]));
    jlongArray result = (*env)->NewLongArray(env,count);
    if (result) (*env)->SetLongArrayRegion(env,result,0,count,values);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeDemuxConfig(JNIEnv *env, jclass owner, jlong pointer) {
    (void)owner;
    ReplayDemux *d = (ReplayDemux *)(intptr_t)pointer;
    if (!d) return NULL;
    AVCodecParameters *par = d->format->streams[d->track]->codecpar;
    if (!par->extradata_size) return NULL;
    jbyteArray bytes = (*env)->NewByteArray(env,par->extradata_size);
    if (bytes) (*env)->SetByteArrayRegion(env,bytes,0,par->extradata_size,(const jbyte *)par->extradata);
    return bytes;
}

JNIEXPORT jint JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeDemuxRead(JNIEnv *env, jclass owner,
        jlong pointer, jobject buffer, jlongArray metadata) {
    (void)owner;
    ReplayDemux *d = (ReplayDemux *)(intptr_t)pointer;
    if (!d || !buffer || !metadata || (*env)->GetArrayLength(env,metadata) < 1) return -2;
    d->env = env;
    d->fresh = 0;
    AVPacket *pkt = d->packet;
    while (!pkt->size) {
        int rc = av_read_frame(d->format,pkt);
        if (rc < 0) return rc == AVERROR_EOF ? -1 : -2;
        if (pkt->stream_index != d->track || !pkt->size) av_packet_unref(pkt);
    }
    int length = pkt->size;
    if (length <= 0 || length > MAX_PACKET_BYTES) return -2;
    AVRational tb = d->format->streams[d->track]->time_base;
    int64_t stamp = pkt->pts != AV_NOPTS_VALUE ? pkt->pts : pkt->dts;
    jlong time = stamp == AV_NOPTS_VALUE ? d->estimated_pts : av_sat_sub64(av_rescale_q(stamp,tb,AV_TIME_BASE_Q), d->origin_us);
    int n=(*env)->GetArrayLength(env,metadata);
    jlong values[] = {time, !!(pkt->flags & AV_PKT_FLAG_KEY), av_rescale_q(pkt->duration,tb,AV_TIME_BASE_Q),0,0};
    if (n>3) {
        for (int i=0;i<pkt->side_data_elems;++i) {
            const AVPacketSideData *side=&pkt->side_data[i];
            if (side->type!=AV_PKT_DATA_SKIP_SAMPLES || side->size<10) continue;
            for (int j=0;j<4;++j) {
                values[3]|=(jlong)side->data[j]<<(8*j);
                values[4]|=(jlong)side->data[4+j]<<(8*j);
            }
            break;
        }
    }
    if (n>5) n=5;
    (*env)->SetLongArrayRegion(env,metadata,0,n,values);
    jlong capacity = (*env)->GetDirectBufferCapacity(env,buffer);
    if (capacity < 0) return -2;
    if (capacity < length) return length;
    uint8_t *out = (*env)->GetDirectBufferAddress(env,buffer);
    if (!out) return -2;
    memcpy(out,pkt->data,length);
    d->estimated_pts = av_sat_add64(time,values[2]);
    av_packet_unref(pkt);
    return length;
}

JNIEXPORT jboolean JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeDemuxSeek(JNIEnv *env, jclass owner,
        jlong pointer, jlong time_us) {
    (void)owner;
    ReplayDemux *d = (ReplayDemux *)(intptr_t)pointer;
    if (!d || time_us < 0) return JNI_FALSE;
    if (time_us == 0 && d->fresh) return JNI_TRUE;
    d->env = env;
    AVStream *st = d->format->streams[d->track];
    int64_t target = av_rescale_q(av_sat_add64(time_us, d->origin_us),AV_TIME_BASE_Q,st->time_base);
    if (av_seek_frame(d->format,d->track,target,AVSEEK_FLAG_BACKWARD) < 0) return JNI_FALSE;
    av_packet_unref(d->packet);
    d->estimated_pts = time_us;
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_io_github_bilirec_localplayer_ReplaySoftwareVideo_nativeDemuxClose(JNIEnv *env, jclass owner, jlong pointer) {
    (void)owner;
    demux_close(env,(ReplayDemux *)(intptr_t)pointer);
}

