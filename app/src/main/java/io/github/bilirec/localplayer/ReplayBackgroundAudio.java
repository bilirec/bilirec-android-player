package io.github.bilirec.localplayer;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.util.Collections;
import java.util.function.LongConsumer;

/** Audio-only handoff for WebViews which suspend video as soon as their activity is hidden. */
final class ReplayBackgroundAudio {
    private static final String TAG = "ReplayBackgroundAudio";
    private static final long RETURN_CLOCK_GRACE_MS = 650;
    private static final long NO_AUDIO_PROGRESS_MS = 28_000;

    interface Listener {
        default void onStage(String stage) {}
        void onPrepared();
        void onState(String state,long positionMs,long durationMs,float rate,String title);
        void onFailure(String message);
    }

    private final Context app;
    private final Listener listener;
    private final AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler worker;
    private Track current;
    private Runnable abandon;
    private int focusGeneration;
    private String state = "empty", title = "";
    private long position, duration;
    private float rate = 1;
    private boolean desired, prepared;

    ReplayBackgroundAudio(Context context,Listener listener) {
        app = context.getApplicationContext();
        this.listener = listener;
        audio = (AudioManager)app.getSystemService(Context.AUDIO_SERVICE);
    }

    String state() { return state; }
    boolean playing() { return "playing".equals(state); }
    boolean wantsPlayback() { return desired; }
    long durationMs() { return duration; }
    float rate() { return rate; }

    void start(Uri uri,long positionMs,float speed,String title) {
        start(uri,null,positionMs,speed,title);
    }

    void start(Uri uri,ReplayMediaGateway.Source onlineSource,long positionMs,float speed,String title) {
        if (Looper.myLooper()!=Looper.getMainLooper()) throw new IllegalStateException("Use the main looper");
        stop();
        this.title = title == null ? "" : title;
        position = Math.max(0,positionMs);
        rate = speed>0 && speed<=32 ? speed : 1;
        if (!playable(uri)) {
            state = "error"; announce();
            listener.onFailure("无法读取这段录像的后台音频，请重新打开录像。");
            return;
        }
        if (worker == null) {
            HandlerThread thread = new HandlerThread("Replay background audio");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        Track next = new Track(worker,uri,onlineSource,position,rate);
        current = next; desired = true; state = "buffering";
        announce();
        next.queue.post(next::open);
    }

    private static boolean playable(Uri uri) {
        if (uri == null) return false;
        if ("content".equals(uri.getScheme())) return uri.getAuthority()!=null;
        String path = uri.getPath();
        return "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()) &&
                uri.getPort()>0 && uri.getUserInfo()==null && path!=null &&
                path.matches("/replay-(local|stream)/[a-f0-9]{36}\\.mp4");
    }

    void play() {
        if (current == null) return;
        desired = true;
        if (playing()) return;
        state = "buffering"; announce();
        if (prepared) playPrepared(current);
    }

    void startAt(long timeMs) {
        Track track = current;
        if (track != null && !prepared) track.queue.post(() -> track.seekStart(timeMs));
    }

    void pause() {
        Track track = current;
        if (track == null) return;
        desired = false;
        track.permitSound = false;
        dropFocus();
        setState("paused",position);
        track.queue.post(track::pauseOutput);
    }

    void stop() { stop(null,false); }

    /** Returns the stopped decoder's clock on the main thread after releasing its output. */
    void stopAtPosition(LongConsumer released) {
        stop(released,false);
    }

    /** Aborted network preparation cannot delay returning to the video before audio output exists. */
    void abortStartup(Runnable released) {
        stop(ignored -> released.run(),true);
    }

    private void stop(LongConsumer released,boolean returnWhileSilent) {
        Track old = current;
        long lastPosition = position;
        boolean readClock = old!=null && released!=null && !returnWhileSilent;
        current = null; prepared = desired = false;
        boolean outputAttempted = old!=null && old.disarm(!readClock);
        dropFocus();
        state = "empty"; duration = position = 0; rate = 1; title = "";
        boolean returnNow = returnWhileSilent && !outputAttempted;
        if (returnNow && old!=null && worker==old.queue) worker=null;
        release(old,lastPosition,readClock,returnNow ? null : released);
        if (returnNow) released.accept(lastPosition);
    }

    private void release(Track old,long fallback,boolean readClock,LongConsumer after) {
        Handler queue = old!=null ? old.queue : worker;
        if (queue == null) {
            if (after!=null) main.post(() -> after.accept(fallback));
            return;
        }
        // Give a running decoder time to pause and expose its clock. If a network
        // read is blocking the native call, cancellation releases its wait.
        Runnable unblock = readClock ? old::cancelInput : null;
        if (unblock!=null) main.postDelayed(unblock,RETURN_CLOCK_GRACE_MS);
        queue.post(() -> {
            long actualPosition = readClock ? old.pauseForReturn(fallback) : fallback;
            if (old != null) old.close();
            main.post(() -> {
                if (unblock!=null) main.removeCallbacks(unblock);
                if (after!=null) after.accept(actualPosition);
                if (worker==queue && current==null) worker=null;
                if (worker!=queue) queue.getLooper().quitSafely();
            });
        });
    }

    private void playPrepared(Track track) {
        if (current!=track || !desired || !prepared) return;
        if (abandon==null && !takeFocus(track)) {
            pause();
            return;
        }
        track.permitSound = true;
        track.queue.post(track::startOutput);
    }

    private boolean takeFocus(Track track) {
        if (audio==null || audio.getMode()!=AudioManager.MODE_NORMAL) return false;
        int request = ++focusGeneration;
        AudioManager.OnAudioFocusChangeListener callback = change -> {
            if (change==AudioManager.AUDIOFOCUS_LOSS || change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                    change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
                main.post(() -> { if (focusGeneration==request && current==track && desired && abandon!=null) pause(); });
        };
        if (Build.VERSION.SDK_INT>=26) abandon = ModernFocus.claim(audio,main,callback);
        else if (audio.requestAudioFocus(callback,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)
                ==AudioManager.AUDIOFOCUS_REQUEST_GRANTED) abandon=() -> audio.abandonAudioFocus(callback);
        return abandon!=null;
    }

    @android.annotation.TargetApi(26)
    private static final class ModernFocus {
        static Runnable claim(AudioManager audio,Handler main,AudioManager.OnAudioFocusChangeListener callback) {
            android.media.AudioFocusRequest request = new android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attributes()).setWillPauseWhenDucked(true)
                    .setOnAudioFocusChangeListener(callback,main).build();
            return audio.requestAudioFocus(request)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED ?
                    () -> audio.abandonAudioFocusRequest(request) : null;
        }
    }

    private static AudioAttributes attributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    private void dropFocus() {
        focusGeneration++;
        Runnable release = abandon;
        abandon = null;
        if (release!=null) release.run();
    }

    private void announce() { listener.onState(state,position,duration,rate,title); }

    private void setState(String next,long time) {
        state = next; position = Math.max(0,time);
        announce();
    }

    private void finish(Track track,String failure) {
        if (current!=track) return;
        current=null; track.disarm(true); desired=prepared=false;
        dropFocus();
        release(track,position,false,null);
        setState(failure==null ? "ended" : "error", failure==null && duration>0 ? duration : position);
        if (failure!=null) listener.onFailure(failure);
    }

    private final class Track {
        final Handler queue;
        final Uri uri;
        final ReplayMediaGateway.Source onlineSource;
        long origin;
        final float requestedSpeed;
        MediaPlayer player;
        volatile boolean cancelled, permitSound;
        volatile ReplayOnlineAudioSource directInput;
        private boolean outputAttempted;
        boolean ready, buffering, started;
        boolean outputObserved;
        long outputPosition, startPosition, rebufferSince;
        long lastBufferedBytes=-1, lastBufferProgress;
        int length;
        float effectiveSpeed = 1;
        final Runnable poll = this::progress;
        final Runnable awaitBuffer = this::startOutput;

        Track(Handler queue,Uri uri,ReplayMediaGateway.Source onlineSource,long origin,float speed) {
            this.queue=queue; this.uri=uri; this.onlineSource=onlineSource;
            this.origin=origin; requestedSpeed=speed;
        }

        void open() {
            if (cancelled) return;
            try {
                MediaPlayer opening = new MediaPlayer();
                player = opening;
                opening.setAudioAttributes(attributes());
                opening.setWakeMode(app,PowerManager.PARTIAL_WAKE_LOCK);
                opening.setOnErrorListener((p,what,extra) -> {
                    if (ownsPlayer(p)) fail(onlineSource!=null ? "纯音频读取中断，已退出后台听音。" :
                            ReplayLocale.format("这段录像的音轨暂时无法播放（{0} / {1}）。",what,extra));
                    return true;
                });
                opening.setOnPreparedListener(p -> { if (ownsPlayer(p)) inspect(); });
                opening.setOnSeekCompleteListener(p -> { if (ownsPlayer(p)) ready(); });
                opening.setOnCompletionListener(p -> {
                    if (ownsPlayer(p)) main.post(() -> finish(this,null));
                });
                opening.setOnInfoListener((p,what,extra) -> {
                    if (ownsPlayer(p) && (what==MediaPlayer.MEDIA_INFO_BUFFERING_START ||
                            what==MediaPlayer.MEDIA_INFO_BUFFERING_END)) {
                        buffering=what==MediaPlayer.MEDIA_INFO_BUFFERING_START;
                        if (ready && permitSound) report();
                    }
                    return false;
                });
                if (onlineSource!=null) {
                    ReplayOnlineAudioSource input = new ReplayOnlineAudioSource(onlineSource);
                    directInput = input;
                    stage("preparing");
                    if (cancelled) { input.close(); return; }
                    input.prepare();
                    if (cancelled) return;
                    opening.setDataSource(input);
                } else if ("content".equals(uri.getScheme())) opening.setDataSource(app,uri);
                else opening.setDataSource(app,uri,Collections.singletonMap("User-Agent",ReplayUserAgent.VALUE));
                if (!cancelled) opening.prepareAsync();
            } catch (Exception error) {
                if (!cancelled) fail(onlineSource!=null ?
                        "暂时无法单独读取这段录像的音轨。" :
                        "无法打开录像音轨，请检查文件访问权限。");
            }
        }

        private boolean ownsPlayer(MediaPlayer active) {
            return !cancelled && player==active;
        }

        void stage(String stage) {
            main.post(() -> { if (current==this && !cancelled) listener.onStage(stage); });
        }

        void inspect() {
            if (cancelled) return;
            try {
                MediaPlayer.TrackInfo[] tracks=player.getTrackInfo();
                boolean audioTrack=false;
                for (MediaPlayer.TrackInfo track:tracks)
                    if (track.getTrackType()==MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) audioTrack=true;
                if (tracks.length>0 && !audioTrack) { fail("这段录像没有音轨，可返回画面继续观看。"); return; }
                length=Math.max(0,player.getDuration());
                main.post(() -> {
                    if (current==this) { duration=length; listener.onPrepared(); }
                });
            } catch (RuntimeException error) { fail("无法读取录像的音轨。"); }
        }

        void seekStart(long timeMs) {
            if (cancelled) return;
            origin=Math.max(0,timeMs);
            try {
                long target=length>0 ? Math.min(origin,length-1L) : origin;
                if (directInput!=null) directInput.follow(target,requestedSpeed);
                if (target<=0) { ready(); return; }
                if (Build.VERSION.SDK_INT>=26) player.seekTo(target,MediaPlayer.SEEK_CLOSEST);
                else player.seekTo((int)Math.min(target,Integer.MAX_VALUE));
            } catch (RuntimeException error) { fail("无法定位到当前的回放进度。"); }
        }

        void ready() {
            if (cancelled || ready) return;
            ready=true;
            long time=readPosition();
            startPosition=time;
            main.post(() -> {
                if (current!=this) return;
                duration=length; position=time; prepared=true;
                listener.onStage(onlineSource!=null ? "prefetching" : "starting");
                if (desired) playPrepared(this);
                else setState("paused",time);
            });
        }

        void startOutput() {
            if (cancelled || !permitSound || !ready || started) return;
            ReplayOnlineAudioSource input=directInput;
            if (input!=null) {
                input.follow(startPosition,requestedSpeed);
                if (!input.readyForOutput(startPosition,requestedSpeed,rebufferSince>0)) {
                    long now=SystemClock.elapsedRealtime();
                    long bytes=input.bufferedBytesAhead(startPosition);
                    if (bytes!=lastBufferedBytes) {
                        lastBufferedBytes=bytes;
                        lastBufferProgress=now;
                        if (rebufferSince==0) stage("prefetching");
                    }
                    if (now-lastBufferProgress>=NO_AUDIO_PROGRESS_MS) {
                        fail("音频缓冲超时，已退出后台听音。");
                        return;
                    }
                    scheduleBufferCheck();
                    return;
                }
                stage("starting");
            }
            if (!claimOutput()) return;
            rebufferSince=0;
            lastBufferedBytes=-1;
            try {
                outputPosition=readPosition();
                outputObserved=false;
                if (Float.compare(requestedSpeed,effectiveSpeed)!=0) {
                    try {
                        player.setPlaybackParams(player.getPlaybackParams().setSpeed(requestedSpeed).setPitch(1f));
                        effectiveSpeed=requestedSpeed;
                    } catch (IllegalArgumentException rejected) { effectiveSpeed=player.getPlaybackParams().getSpeed(); }
                }
                player.start();
                buffering=false;
                started=true;
                report();
                if (started) schedulePoll();
            } catch (RuntimeException error) { fail("设备未能开启这段录像的音频输出。"); }
        }

        private void scheduleBufferCheck() {
            queue.removeCallbacks(awaitBuffer);
            queue.postDelayed(awaitBuffer,150);
        }

        private synchronized boolean claimOutput() {
            if (cancelled || !permitSound || !ready) return false;
            outputAttempted=true;
            return true;
        }

        synchronized boolean disarm(boolean cancelRead) {
            cancelled=true; permitSound=false;
            if (cancelRead) cancelInput();
            return outputAttempted;
        }

        void cancelInput() {
            ReplayOnlineAudioSource input=directInput;
            if (input!=null) input.close();
        }

        long pauseForReturn(long fallback) {
            MediaPlayer active=player;
            if (active==null || !ready) return fallback;
            if (started) {
                try { active.pause(); }
                catch (RuntimeException ignored) {}
                started=false;
            }
            try {
                int actual=active.getCurrentPosition();
                if (actual>0 || actual==0 && fallback==0) return actual;
            } catch (RuntimeException ignored) {}
            return fallback;
        }

        void pauseOutput() {
            queue.removeCallbacks(poll);
            queue.removeCallbacks(awaitBuffer);
            rebufferSince=0;
            lastBufferedBytes=-1;
            if (directInput!=null) directInput.pausePrefetch();
            if (cancelled || player==null || !ready) return;
            try {
                if (started) { player.pause(); started=false; }
                long time=startPosition=readPosition();
                main.post(() -> {if(current==this && !desired)setState("paused",time);});
            } catch (IllegalStateException error) { fail("音频输出已中断，请重新打开录像。"); }
        }

        private long readPosition() {
            try { return Math.max(0,player.getCurrentPosition()); }
            catch (IllegalStateException error) { return origin; }
        }

        private void schedulePoll() {
            queue.removeCallbacks(poll);
            queue.postDelayed(poll,outputObserved ? (onlineSource!=null ? 300 : 800) : 150);
        }

        private void progress() {
            if (cancelled || !permitSound || !ready) return;
            report();
            if (started) schedulePoll();
        }

        private void report() {
            long time=readPosition();
            if (!outputObserved && started && time>outputPosition+30) {
                try {outputObserved=player.isPlaying();}
                catch (IllegalStateException ignored) {}
            }
            ReplayOnlineAudioSource input=directInput;
            if (started && input!=null) {
                input.follow(time,effectiveSpeed);
                if (outputObserved && !buffering) input.observePlayback(time,effectiveSpeed);
                if (outputObserved && input.runningLow(time,effectiveSpeed)) {
                    try {
                        player.pause();
                        started=false;
                        outputObserved=false;
                        startPosition=readPosition();
                        rebufferSince=SystemClock.elapsedRealtime();
                        input.noteUnderrun();
                        scheduleBufferCheck();
                    } catch (RuntimeException error) {
                        fail("音频缓冲已中断，请重新打开录像。");
                        return;
                    }
                }
            }
            String next=buffering || !outputObserved ? "buffering" : "playing";
            float speed=effectiveSpeed;
            main.post(() -> {
                if (current!=this || !desired || !permitSound) return;
                duration=length; rate=speed;
                setState(next,time);
            });
        }

        private void fail(String reason) { main.post(() -> finish(this,reason)); }

        void close() {
            queue.removeCallbacks(poll);
            queue.removeCallbacks(awaitBuffer);
            ReplayOnlineAudioSource input=directInput;
            directInput=null;
            if (input!=null) input.close();
            MediaPlayer closing=player;
            player=null;
            if (closing==null) return;
            try { closing.release(); }
            catch (RuntimeException failure) { Log.w(TAG,"Could not release background audio player",failure); }
        }
    }
}
