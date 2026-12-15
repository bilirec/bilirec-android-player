package io.github.bilirec.localplayer;

import android.app.ActivityManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Decodes video on a worker and follows the Android player's audio clock. */
final class ReplaySoftwareVideo {
    private static final int MIN_PACKET = 4 * 1024 * 1024;
    private static final int MAX_PACKET = 24 * 1024 * 1024;
    static final long TRY_AGAIN = Long.MIN_VALUE;
    static final long END = Long.MIN_VALUE + 1;
    private static final long TICK_MS = 65;
    private static final long MAX_NO_FRAME_MS = 35000;
    private static final long LATE_PICTURE_US = 100_000;
    private static final long MAX_PRESENT_INTERVAL_MS = 160;
    private static final long SYNC_RECOVERY_LAG_US = 1_000_000;

    interface Listener {
        void changed(String event, State state);
    }

    // Capture the event and clock together before crossing onto the UI thread.
    static final class State {
        final int width,height,error;
        final long duration,position;
        final float rate;
        final boolean wantPlay,playing,seeking,buffering,ended,firstFrame,prepared;
        final String errorReason;
        State(ReplaySoftwareVideo v){
            width=v.width;height=v.height;error=v.error;duration=v.duration;position=v.position;rate=v.rate;
            wantPlay=v.wantPlay;playing=v.playing();seeking=v.seeking;buffering=v.buffering;
            ended=v.ended;firstFrame=v.firstFrame;prepared=v.prepared;errorReason=v.errorReason;
        }
    }

    private static final class Native {
        static final boolean AVAILABLE;
        static {
            boolean loaded;
            try {
                System.loadLibrary("replaysoftvideo");
                loaded = true;
            } catch (LinkageError | SecurityException unavailable) {
                loaded = false;
            }
            AVAILABLE = loaded;
        }
    }

    static boolean available() { return Native.AVAILABLE; }

    static native long nativeDemuxOpen(MediaDataSource source);
    static native long nativeAudioOpen(MediaDataSource source);
    static native long[] nativeAudioInfo(long handle);
    static native long[] nativeDemuxInfo(long handle);
    static native byte[] nativeDemuxConfig(long handle);
    static native int nativeDemuxRead(long handle, ByteBuffer packet, long[] metadata);
    static native boolean nativeDemuxSeek(long handle, long timeUs);
    static native void nativeDemuxClose(long handle);

    static native long nativeOpen(Surface surface, int codec, ByteBuffer csd, int csdLength, int maxWidth, int threads);
    static native int nativeSend(long pointer, ByteBuffer packet, int length, long ptsUs);
    static native long nativeReceive(long pointer);
    static native int nativeRenderExport(long pointer, int width, int height);
    static native int nativeCopyI420(long pointer, byte[] destination, int width, int height, int rotation);
    private static native int nativeRender(long pointer, int viewportWidth);
    private static native void nativeFlush(long pointer);
    static native void nativeClose(long pointer);
    private static native void nativeSetSurface(long pointer, Surface surface);
    private static native void nativeSetFast(long pointer, boolean enabled);

    private final Context context;
    private final Handler control;
    private final HandlerThread audioThread;
    private long seekDeadline;
    private final String url;
    private final Uri uri;
    private final ReplayMediaGateway.Source source;
    private final Listener listener;
    private final Handler ui;
    private void emit(String event){
        State state=new State(this);
        if(audioThread==null)listener.changed(event,state);
        else ui.post(()->listener.changed(event,state));
    }
    private boolean enqueue(Runnable task){
        if(audioThread==null || Looper.myLooper()==control.getLooper())return false;
        if(!closed)control.post(task);
        return true;
    }
    private final Object signal = new Object();
    private final Thread worker;
    private volatile Seek request;
    private volatile Clock clock;
    private volatile SurfaceBinding surface;
    private volatile boolean closed;
    volatile long skippedFrames;
    private volatile String workerStage = "start", packetReader = "unselected";
    private volatile long firstOutputUs = -1, lastPacketUs = -1;
    private volatile long lastFrameUs = -1;
    private volatile long awaitingFrameUs = -1;
    private volatile int viewportWidth;
    private volatile ReplayOnlineAudioSource audioData;
    private MediaPlayer audio;
    private long lastReadCount=-1;
    volatile String codecName="";
    private volatile ReplayMediaGateway audioGateway;
    private boolean audioReady, audioSeeking, audioBuffering;
    private int audioSeekSerial, audioSettledSerial = -1, videoSettledSerial = -1;
    private boolean videoExhausted, started, audioEnded, seekNotice;
    private long baseMs, baseAt, lastImageAt, lastReportAt, audioLengthMs;

    // Only the control looper calls MediaPlayer and mutates playback state.
    int width, height, error;
    long duration, position;
    float rate;
    boolean wantPlay, muted, prepared, firstFrame, seeking = true, buffering = true, ended;
    String errorReason = "";

    ReplaySoftwareVideo(Context context, Handler main, String url, Uri uri, ReplayMediaGateway.Source source,
                        Surface surface, long position, boolean play, float rate, boolean muted, Listener listener) {
        this.context = context.getApplicationContext();
        boolean online=source!=null && source.playbackBuffer()!=null;
        audioThread=online ? new HandlerThread("Replay online audio") : null;
        if(online)audioThread.start();
        control=online ? new Handler(audioThread.getLooper()) : main;
        this.url = url;
        this.uri = uri;
        this.source = source;
        this.surface = new SurfaceBinding(surface);
        this.listener = listener;
        this.ui = main;
        this.position = position;
        wantPlay = play;
        this.rate = rate;
        this.muted = muted;
        request = new Seek(0, position);
        clock = new Clock(0, position, rate, false, false);
        worker = new Thread(this::decode, "Replay Software Video Decoder");
        worker.setDaemon(true);
    }

    void start() {
        if(enqueue(this::start) || closed)return;
        lastImageAt = SystemClock.elapsedRealtime();
        worker.start();
        control.post(pulse);
    }

    boolean playing() { return started && !buffering && !seeking && !ended; }

    void viewport(int fittedWidth) {
        // Surface buffer dimensions may be overridden by the CPU renderer.
        // Read display dimensions from the fitted Java view instead.
        if (fittedWidth > 1) viewportWidth = fittedWidth;
    }

    void surface(Surface replacement) {
        surface = new SurfaceBinding(replacement);
        wake();
    }

    void play() {
        if(enqueue(this::play) || closed)return;
        if (closed || error != 0) return;
        wantPlay = true;
        if (ended) seek(0);
        else settle();
    }

    void pause() {
        if(enqueue(this::pause) || closed)return;
        if (closed || error != 0) return;
        wantPlay = false;
        if (!seeking) position = playhead();
        if (!stopAudio()) return;
        buffering = seeking;
        publishClock(false, false);
        emit("pause");
    }

    void seek(long target) {
        if(enqueue(()->seek(target)) || closed)return;
        if (error != 0) return;
        long end = duration > 0 ? Math.max(0, duration - 1) : Integer.MAX_VALUE;
        Seek next = new Seek(request.serial + 1, Math.max(0, Math.min(target, end)));
        if (!stopAudio() || closed) return;
        audioBuffering=false;
        position = next.position;
        synchronized(signal){
            request=next;
            if(audioThread!=null){
                seekDeadline=SystemClock.elapsedRealtime()+15000;
                ReplayPlaybackBuffer buffer=source.playbackBuffer();
                buffer.prioritize(next.position);
                buffer.wakeDecoder(worker);
            }
        }
        lastFrameUs = -1;
        lastReadCount=-1;
        lastImageAt = SystemClock.elapsedRealtime();
        ended = videoExhausted = audioEnded = false;
        seeking = buffering = seekNotice = true;
        publishClock(false, false);
        emit("seeking");
        ensureAudioSeek();
    }

    void rate(float requested) {
        if(enqueue(()->rate(requested)) || closed)return;
        if (closed || error != 0) return;
        if (!seeking) position = playhead();
        baseMs = position;
        baseAt = SystemClock.elapsedRealtime();
        rate = requested;
        if (started) applyAudioRate();
        publishClock(started && !audioBuffering, wantPlay && !seeking && !audioBuffering);
        emit("ratechange");
    }

    void mute(boolean requested) {
        if(enqueue(()->mute(requested)) || closed)return;
        muted = requested;
        if (audioReady && audio != null) {
            float volume = muted ? 0 : 1;
            try { audio.setVolume(volume, volume); }
            catch (RuntimeException broken) { fail("software_audio_volume"); }
        }
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        control.removeCallbacks(pulse);
        worker.interrupt();
        if(audioThread!=null)source.playbackBuffer().handoff();
        wake();
        // Break the private audio sockets before asking the platform to
        // release. Do not revoke the ticket needed by the WebView handoff.
        ReplayMediaGateway gateway=audioGateway;
        if(gateway!=null)gateway.close();
        if(audioThread==null)releaseAudio();
        else control.postAtFrontOfQueue(this::releaseAudio);
    }

    private void releaseAudio(){
        try{
            if(audioGateway!=null){audioGateway.close();audioGateway=null;}
            if(audio!=null){
                try{audio.release();}catch(RuntimeException ignored){}
                audio=null;
            }
            if(audioData!=null)audioData.close();
        }finally{
            if(audioThread!=null)audioThread.quitSafely();
        }
    }

    private void openAudio(boolean hasAudio, ReplayOnlineAudioSource input) {
        if (closed) { if (input != null) input.close(); return; }
        if (!hasAudio) {
            audioReady = true;
            ensureAudioSeek();
            return;
        }
        try {
            MediaPlayer track = new MediaPlayer();
            audio = track;
            track.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            track.setOnPreparedListener(player -> {
                if (closed || player!=audio) return;
                audioReady = true;
                mute(muted);
                ensureAudioSeek();
            });
            track.setOnSeekCompleteListener(player -> {
                if (closed || player!=audio || !audioSeeking) return;
                audioSeeking = false;
                audioSettledSerial = audioSeekSerial;
                ensureAudioSeek();
            });
            track.setOnCompletionListener(player -> {
                if (closed || player!=audio || seeking || !started || ended) return;
                position = Math.min(duration, Math.max(position, playhead()));
                audioEnded = true;
                if (duration - position <= 100) {
                    complete();
                    return;
                }
                // An audio track can finish before the video. Continue the remaining
                // presentation timestamps from the final audio position.
                baseMs = position;
                baseAt = SystemClock.elapsedRealtime();
                audioBuffering = buffering = false;
                publishClock(true, true);
            });
            track.setOnErrorListener((player, what, extra) -> {
                if(closed || player!=audio)return true;
                fail("software_audio_" + what + "_" + extra);
                return true;
            });
            track.setOnInfoListener((player, what, extra) -> {
                if (closed || player!=audio) return true;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START || what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    audioBuffering = what == MediaPlayer.MEDIA_INFO_BUFFERING_START;
                    position = playhead();
                    buffering = audioBuffering || seeking;
                    publishClock(started && !buffering, wantPlay && !seeking && !audioBuffering);
                    if (wantPlay && !seeking && firstFrame) emit(buffering ? "waiting" : "playing");
                }
                return true;
            });
            // With no video surface, MediaPlayer plays only the audio clock. Open
            // seekable local media directly to avoid starting a second HTTP playback.
            if (uri != null) {
                track.setDataSource(context, uri);
            } else if (source instanceof ReplayMediaGateway.FileSource) {
                track.setDataSource(((ReplayMediaGateway.FileSource) source).file().getAbsolutePath());
            } else if (source instanceof ReplayMediaGateway.LocalSource && source.knownSize()>0) {
                track.setDataSource(ReplayVideoPackets.openData(context,null,source));
            } else if (audioThread!=null) {
                // A synchronous MediaDataSource read inside the Android media
                // service may otherwise wait on the network during seek/release.
                ReplayMediaGateway gateway=new ReplayMediaGateway();
                audioGateway=gateway;
                if(closed){gateway.close();return;}
                track.setDataSource(gateway.share(new ReplayMediaGateway.Source(){
                    public ReplayMediaGateway.Reply open(String range,boolean head)throws IOException{
                        return source.openPlayer(range,head);
                    }
                    public void recordReceivedBytes(int n){source.recordReceivedBytes(n);}
                }));
            } else if (input != null) {
                audioGateway = new ReplayMediaGateway();
                track.setDataSource(audioGateway.share(input.asLocalSource()));
            } else {
                track.setDataSource(url);
            }
            track.prepareAsync();
        } catch (IOException | RuntimeException broken) {
            fail("software_audio_open");
        }
    }

    private void ensureAudioSeek() {
        if (closed || !audioReady || audioSeeking) return;
        Seek current = request;
        if (audioLengthMs > 0 && current.position >= audioLengthMs) audioEnded = true;
        if (audio == null || audioEnded || (current.serial == 0 && current.position == 0)) audioSettledSerial = current.serial;
        if (audioSettledSerial == current.serial) {
            settle();
            return;
        }
        audioSeeking = true;
        audioSeekSerial = current.serial;
        try {
            if (Build.VERSION.SDK_INT >= 26) audio.seekTo(current.position, MediaPlayer.SEEK_CLOSEST);
            else audio.seekTo((int) current.position);
        } catch (RuntimeException broken) {
            fail("software_audio_seek");
        }
    }

    private void imageReady(Seek current) {
        if (closed || request != current) return;
        videoSettledSerial = current.serial;
        lastImageAt = SystemClock.elapsedRealtime();
        if (!firstFrame) {
            firstFrame = true;
            emit("loadeddata");
        }
        settle();
    }

    private void settle() {
        if (closed || !prepared || error != 0) return;
        if (videoSettledSerial != request.serial || audioSettledSerial != request.serial) return;
        if (seeking) {
            seeking = buffering = false;
            position = audio == null || audioEnded ? request.position : playhead();
            baseMs = position;
            if (seekNotice) emit("seeked");
            else emit("canplay");
            seekNotice = false;
        }
        if (wantPlay) startAudio();
    }

    private void startAudio() {
        if (started || closed || error != 0) return;
        try {
            baseMs = position;
            baseAt = SystemClock.elapsedRealtime();
            if (audio != null && !audioEnded) audio.start();
            started = true;
            if (!applyAudioRate()) return;
            buffering = audioBuffering;
            publishClock(!buffering, !audioBuffering);
            emit(buffering ? "waiting" : "playing");
        } catch (RuntimeException broken) {
            fail("software_audio_start");
        }
    }

    private boolean stopAudio() {
        try {
            if (audio != null && started && !audioEnded) audio.pause();
            started = false;
            return true;
        } catch (RuntimeException broken) {
            fail("software_audio_pause");
            return false;
        }
    }

    private boolean applyAudioRate() {
        if (audio == null || audioEnded) return true;
        try {
            if (audio.getPlaybackParams().getSpeed() != rate) {
                audio.setPlaybackParams(new PlaybackParams().setSpeed(rate).setPitch(1f));
            }
        } catch (RuntimeException unsupported) {
            try { rate = audio.getPlaybackParams().getSpeed(); }
            catch (RuntimeException ignored) { rate = 1f; }
        }
        return !closed;
    }

    private long playhead() {
        if (audio != null && !audioEnded && audioReady && !audioSeeking) {
            try { return Math.max(0, audio.getCurrentPosition()); }
            catch (RuntimeException ignored) { return position; }
        }
        if ((audio == null || audioEnded) && started) {
            return Math.min(duration, baseMs + (long) ((SystemClock.elapsedRealtime() - baseAt) * rate));
        }
        return position;
    }

    private final Runnable pulse = new Runnable() {
        long observedFrame = -1;
        @Override public void run() {
            if (closed || error != 0) return;
            long now = SystemClock.elapsedRealtime();
            // A fast transfer is not proof of playback. Use a wall-clock
            // deadline even if the platform never sends onSeekComplete.
            if(seekDeadline!=0){
                if(!seeking && (!wantPlay || ended ||
                        (!audioBuffering && position>request.position+80 && lastFrameUs>=0))){
                    seekDeadline=0;
                }else if(now>=seekDeadline){
                    fail("software_seek_timeout");
                    return;
                }
            }
            long latest = lastFrameUs;
            if (observedFrame != latest) {
                observedFrame = latest;
                lastImageAt = now;
            }
            long nextFrame = awaitingFrameUs;
            if(source!=null && source.playbackBuffer()!=null && (!prepared || seeking)
                    && now-lastImageAt>=MAX_NO_FRAME_MS && source.receivedBytes()!=lastReadCount){
                // Allow a progressing large MP4 index one extra interval, never an infinite wait.
                if(lastReadCount==-1 && source.receivedBytes()>0)lastImageAt=now;
                lastReadCount=source.receivedBytes();
            }
            boolean frameGap = nextFrame > position * 1000 && !seeking && prepared;
            if (prepared && !seeking && (!wantPlay || audioBuffering || frameGap || surface.target == null)) {
                lastImageAt = now;
            }
            if ((!prepared || seeking || wantPlay && !videoExhausted) && now - lastImageAt >= MAX_NO_FRAME_MS) {
                android.util.Log.w("ReplaySoftwareVideo", "No picture in time. stage=" + workerStage + ", reader=" + packetReader
                        + ", seekMs=" + request.position + ", firstOutputUs=" + firstOutputUs
                        + ", packetUs=" + lastPacketUs + ", surface=" + (surface.target != null && surface.target.isValid())
                        + ", queued=" + (awaitingFrameUs >= 0) + ", rendered=" + (latest >= 0)
                        + ", audioReady=" + audioReady + ", videoReady=" + (videoSettledSerial == request.serial));
                fail(videoSettledSerial == request.serial ? "software_audio_timeout" : "software_video_timeout");
                return;
            }
            if (wantPlay && !seeking && !ended) {
                position = playhead();
                // Audio is the master clock. A slow video decoder drops late pictures
                // or moves to a newer random-access point while audio keeps playing.
                publishClock(started && !audioBuffering, !audioBuffering);
                if ((audio == null || audioEnded) && position >= duration) complete();
                else if (now - lastReportAt >= 230) {
                    lastReportAt = now;
                    emit("timeupdate");
                }
            }
            if (!closed) control.postDelayed(this, TICK_MS);
        }
    };

    private void complete() {
        if (closed || ended || error != 0) return;
        ended = true;
        wantPlay = started = seeking = buffering = false;
        position = duration;
        publishClock(false, false);
        emit("ended");
    }

    private void fail(String reason) {
        if (closed || error != 0) return;
        error = 3;
        errorReason = reason;
        wantPlay = started = seeking = buffering = false;
        emit("error");
        close();
    }

    private void publishClock(boolean advance, boolean decode) {
        clock = new Clock(request.serial, position, rate, advance, decode);
        wake();
    }

    private void wake() { synchronized (signal) { signal.notifyAll(); } }

    private void waitForWork(long millis) throws InterruptedException {
        synchronized (signal) {
            if (!closed) signal.wait(millis);
        }
    }

    private void decode() {
        ReplayVideoPackets extractor = null;
        ReplayVideoPackets syncProbe = null;
        long handle = 0;
        try {
            workerStage = "select_video_track";
            extractor = ReplayVideoPackets.open(context, uri, url, source, false);
            packetReader = extractor.nativeDemux() ? "ffmpeg" : "platform";
            int actualWidth = extractor.width, actualHeight = extractor.height;
            ByteBuffer packet = ByteBuffer.allocateDirect(Math.min(MAX_PACKET, Math.max(MIN_PACKET, extractor.packetSize)));
            ByteBuffer config = extractor.config;
            SurfaceBinding attached = surface;
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            int cores = Runtime.getRuntime().availableProcessors();
            boolean moreThreads = cores >= 8 && (long) actualWidth * actualHeight <= 1920L * 1080
                    && manager != null && !manager.isLowRamDevice();
            codecName=extractor.codecName();
            boolean av1 = "AV1".equals(codecName);
            if (av1) {
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY); }
                catch (RuntimeException ignored) {}
            }
            int threads = Math.min(moreThreads ? (av1 ? 8 : 6) : 4, Math.max(1, cores - 1));
            final long leadUs = av1 ? 5000 : 18000;
            workerStage = "decoder_open";
            handle = nativeOpen(attached.target, extractor.codec, config, config == null ? 0 : config.remaining(), 1280, threads);
            if (handle == 0) throw new IOException("codec_open");
            // Station playback already has a seekable shared buffer. The separate
            // M4A range projection remains available for non-ticket sources.
            boolean needsProjection = uri == null && source!=null && source.playbackBuffer()==null
                    && !(source instanceof ReplayMediaGateway.FileSource)
                    && !(source instanceof ReplayMediaGateway.LocalSource && source.knownSize()>0);
            final boolean originalHasAudio = extractor.hasAudio;
            ReplayOnlineAudioSource projection = originalHasAudio && needsProjection ? new ReplayOnlineAudioSource(source) : null;
            audioData = projection;
            if (closed) return;
            if (projection != null) {
                try {
                    workerStage = "audio_projection";
                    projection.prepare();
                } catch (IOException unavailable) {
                    // The exact-range M4A view is specific to non-fragmented AAC MP4s.
                    // Other audio tracks can still be played directly by the system.
                    projection.close();
                    audioData = projection = null;
                    if (closed) return;
                }
            }
            final ReplayOnlineAudioSource input = projection;
            final long length = (extractor.durationUs + 999) / 1000;
            final long audioLength = (extractor.audioLengthUs + 999) / 1000;
            control.post(() -> {
                if (closed) return;
                width = actualWidth;
                height = actualHeight;
                duration = length;
                audioLengthMs = audioLength;
                prepared = true;
                lastImageAt = SystemClock.elapsedRealtime();
                emit("loadedmetadata");
                openAudio(originalHasAudio, input);
            });
            Seek seen = null;
            boolean drained = false, packetPending = false, firstForSeek = false, eof = false, fast = false;
            int bytes = 0, rejected = 0;
            long lastPresentedAt = 0, lastRecoveryAt = 0, lastDecodedUs = -1, lastUnderLoadAt = 0;
            // A second remote sync probe could compete with both active readers.
            boolean canProbe = source==null || source.playbackBuffer()==null;
            long firstTargetUs = 0;
            boolean retryLastPicture = false;
            while (!closed) {
                Seek desired;
                synchronized(signal){desired=request;}
                if (seen != desired) {
                    awaitingFrameUs = -1;
                    lastRecoveryAt = SystemClock.elapsedRealtime();
                    lastDecodedUs = -1;
                    firstTargetUs = desired.position * 1000;
                    retryLastPicture = false;
                    if (fast) {
                        nativeSetFast(handle, false);
                        fast = false;
                    }
                    workerStage = "decoder_flush";
                    nativeFlush(handle);
                    workerStage = "track_seek";
                    firstOutputUs = lastPacketUs = -1;
                    if(audioThread!=null && desired.serial==0 && desired.position>0)
                        source.playbackBuffer().prioritize(desired.position);
                    try{extractor.seek(desired.position * 1000);}
                    catch(IOException retired){
                        if(desired!=request)continue;
                        throw retired;
                    }
                    rejected=0;
                    seen = desired;
                    drained = packetPending = firstForSeek = eof = false;
                }
                SurfaceBinding replacement = surface;
                if (attached != replacement) {
                    nativeSetSurface(handle, replacement.target);
                    attached = replacement;
                }
                Clock snapshot = clock;
                if (eof || firstForSeek && (!snapshot.decode || snapshot.serial != seen.serial)) {
                    workerStage = "clock_wait";
                    waitForWork(80);
                    continue;
                }
                workerStage = "decoder_receive";
                long frameUs = nativeReceive(handle);
                if (frameUs != TRY_AGAIN && frameUs != END && frameUs < 0) {
                    if (firstForSeek && source!=null && source.playbackBuffer()!=null && ++rejected<=3) {
                        skippedFrames++;
                        continue;
                    }
                    throw new IOException("codec_frame");
                }
                if (frameUs == END) {
                    if (!firstForSeek) {
                        if (lastDecodedUs < 0 || retryLastPicture) throw new IOException("no_frame");
                        // A seek may land in the audio-only tail or the hold after the
                        // final VFR picture. Present that actual last picture once.
                        retryLastPicture = true;
                        firstTargetUs = lastDecodedUs;
                        extractor.seek(firstTargetUs);
                        nativeFlush(handle);
                        fast = drained = packetPending = false;
                        continue;
                    }
                    Seek completed = seen;
                    eof = true;
                    control.post(() -> { if (!closed && request == completed) videoExhausted = true; });
                    continue;
                }
                if (frameUs >= 0) {
                    if (firstOutputUs < 0) firstOutputUs = frameUs;
                    lastDecodedUs = frameUs;
                    rejected=0;
                    if (!firstForSeek && frameUs < firstTargetUs - (retryLastPicture ? 0 : 25000)) continue;
                    awaitingFrameUs = frameUs;
                    while (!closed && request == seen) {
                        replacement = surface;
                        if (attached != replacement) {
                            nativeSetSurface(handle, replacement.target);
                            attached = replacement;
                        }
                        snapshot = clock;
                        long ahead = frameUs - snapshot.atUs();
                        if (attached.target == null || firstForSeek && (!snapshot.decode || snapshot.serial != seen.serial || ahead > leadUs)) {
                            workerStage = "presentation_wait";
                            waitForWork(ahead > leadUs ? Math.min(18, Math.max(1, (ahead - leadUs) / 1000)) : 18);
                            continue;
                        }
                        long now = SystemClock.elapsedRealtime();
                        if (firstForSeek && ahead < -LATE_PICTURE_US && now - lastPresentedAt < MAX_PRESENT_INTERVAL_MS) { skippedFrames++; break; }
                        workerStage = "surface_render";
                        int result = nativeRender(handle, viewportWidth);
                        if (result < 0) throw new IOException("surface");
                        if (result > 0) { waitForWork(18); continue; }
                        lastFrameUs = frameUs;
                        lastPresentedAt = SystemClock.elapsedRealtime();
                        if (!firstForSeek) {
                            firstForSeek = true;
                            Seek rendered = seen;
                            control.post(() -> imageReady(rendered));
                        }
                        break;
                    }
                    awaitingFrameUs = -1;
                    long now = SystemClock.elapsedRealtime();
                    long targetUs = clock.atUs();
                    if (canProbe && firstForSeek && clock.advance && request == seen &&
                            targetUs - frameUs > SYNC_RECOVERY_LAG_US && now - lastRecoveryAt >= 1500) {
                        lastRecoveryAt = now;
                        // Probe independently. A long GOP with no newer sync point must
                        // keep its decoder references and continue presenting pictures.
                        try {
                            workerStage = "sync_probe";
                            if (syncProbe == null) {
                                syncProbe = ReplayVideoPackets.open(context, uri, url, source, extractor.nativeDemux());
                            }
                            syncProbe.seek(targetUs);
                            long syncUs = syncProbe.peekSyncTime();
                            if (syncUs > frameUs + 300_000 && syncUs <= targetUs && request == seen && extractor.codec == syncProbe.codec) {
                                ReplayVideoPackets old = extractor;
                                extractor = syncProbe;
                                syncProbe = old;
                                nativeFlush(handle);
                                nativeSetFast(handle, true);
                                fast = true;
                                lastUnderLoadAt = now;
                                lastDecodedUs = syncUs;
                                drained = packetPending = false;
                            }
                        } catch (IOException | RuntimeException unavailable) {
                            canProbe = false;
                            if (syncProbe != null) { syncProbe.close(); syncProbe = null; }
                        }
                    }
                    continue;
                }
                if (drained) throw new IOException("codec_drain");
                if (!packetPending) {
                    workerStage = "packet_read";
                    try{bytes = extractor.read(packet);}
                    catch(IOException retired){
                        if(seen!=request)continue;
                        throw retired;
                    }
                    if(seen!=request)continue;
                    if (bytes > MAX_PACKET) throw new IOException("video_packet");
                    if (bytes > packet.capacity()) {
                        packet = ByteBuffer.allocateDirect(bytes);
                        bytes = extractor.read(packet);
                        if (bytes > packet.capacity()) throw new IOException("video_packet");
                    }
                    if (bytes >= 0) lastPacketUs = extractor.timeUs;
                    packetPending = true;
                }
                long pts = bytes < 0 ? 0 : Math.max(0, extractor.timeUs);
                if (firstForSeek && bytes >= 0) {
                    long now = SystemClock.elapsedRealtime();
                    long lag = snapshot.atUs() - lastDecodedUs;
                    if (lag > 90_000) lastUnderLoadAt = now;
                    boolean needed = lag > 90_000 || (fast && now - lastUnderLoadAt < 3000);
                    if (needed != fast) {
                        nativeSetFast(handle, needed);
                        fast = needed;
                    }
                }
                workerStage = "decoder_send";
                int written = nativeSend(handle, bytes < 0 ? null : packet, Math.max(0, bytes), pts);
                // Damaged individual NALs can occur in a remuxed recording.
                // Advance only on invalid data, never on decoder backpressure.
                if (written < 0) {
                    if (!firstForSeek || bytes<0 || source==null || source.playbackBuffer()==null ||
                            (written!=-22 && written!=-1094995529) || ++rejected>3)
                        throw new IOException("codec_packet");
                    skippedFrames++;
                }
                if (written == 1) continue;
                if (bytes < 0 || written == 2) drained = true;
                else {
                    workerStage = "packet_advance";
                    extractor.advance();
                }
                packetPending = false;
            }
        } catch (IOException | InterruptedException | RuntimeException | LinkageError problem) {
            if (!closed) {
                String reason = problem instanceof IOException && problem.getMessage() != null
                        && problem.getMessage().matches("[a-z_]+") ? problem.getMessage() : "decode";
                control.post(() -> fail("software_" + reason));
            }
        } finally {
            if (handle != 0) nativeClose(handle);
            if (extractor != null) extractor.close();
            if (syncProbe != null) syncProbe.close();
            ReplayOnlineAudioSource input = audioData;
            if (closed && input != null) input.close();
        }
    }

    private static final class Seek {
        final int serial;
        final long position;
        Seek(int serial, long position) { this.serial = serial; this.position = position; }
    }

    private static final class SurfaceBinding {
        final Surface target;
        SurfaceBinding(Surface target) { this.target = target; }
    }

    private static final class Clock {
        final int serial;
        final long timeUs, at = SystemClock.elapsedRealtime();
        final float rate;
        final boolean advance, decode;
        Clock(int serial, long position, float rate, boolean advance, boolean decode) {
            this.serial = serial;
            timeUs = position * 1000;
            this.rate = rate;
            this.advance = advance;
            this.decode = decode;
        }
        long atUs() {
            return timeUs + (advance ? (long) (Math.min(150, SystemClock.elapsedRealtime() - at) * 1000 * rate) : 0);
        }
    }
}
