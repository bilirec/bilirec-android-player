package io.github.bilirec.localplayer;

import android.app.Activity;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;
import java.io.IOException;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/** Owns the platform video output while WebView remains responsible for controls and overlays. */
final class ReplayNativeVideo {
    private static final Pattern GATEWAY_SPELLING = Pattern.compile(
            "http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}/replay-(?:local|stream)/[0-9a-f]{36}\\.mp4");
    private static final long PREPARE_TIMEOUT_MS = 30000;
    private static final long FIRST_FRAME_TIMEOUT_MS = 14000;
    private static final long FIRST_FRAME_MAX_WAIT_MS = 40000;
    private static final long SEEK_TIMEOUT_MS = 25000;
    private static final long POLL_MS = 250;

    private final Activity activity;
    private final FrameLayout container;
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Session active;
    private boolean destroyed;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            Session item = active;
            if (item == null || item.software != null) return;
            long now = SystemClock.elapsedRealtime();
            if (!item.prepared && now - item.openedAt >= PREPARE_TIMEOUT_MS) {
                fail(item, 2, "prepare_timeout");
                return;
            }
            if (item.prepared && item.wantPlay && !item.rendered && item.firstFrameDeadline != 0
                    && (now >= item.firstFrameMaxDeadline || (!item.buffering && now >= item.firstFrameDeadline))) {
                fail(item, 3, "no_video_frame");
                return;
            }
            if (item.seeking && now >= item.seekDeadline) {
                fail(item, 3, "seek_timeout");
                return;
            }
            if (item.prepared && (item.wantPlay || item.seeking)) send(item, "timeupdate");
            if (live(item)) main.postDelayed(this, POLL_MS);
        }
    };

    ReplayNativeVideo(Activity activity, FrameLayout container, WebView web) {
        this.activity = activity;
        this.container = container;
        this.web = web;
    }

    void open(int id, String mediaUrl, Uri selectedLocal, ReplayMediaGateway.Source source, String mode,
              double seconds, boolean playing, double rate, boolean muted) {
        if (destroyed) return;
        discard();
        Session item = new Session(id, mediaUrl, selectedLocal, source, mode);
        item.seekTarget = Double.isFinite(seconds) ? positionMillis(seconds) : 0;
        if (item.seekTarget > 0) item.pendingSeek = item.seekTarget;
        item.wantPlay = playing;
        item.muted = muted;
        if (Double.isFinite(rate) && rate >= 0.25 && rate <= 4.0) item.rate = (float) rate;
        active = item;
        boolean loopback = mediaUrl != null && GATEWAY_SPELLING.matcher(mediaUrl).matches();
        boolean local = mediaUrl != null && mediaUrl.startsWith("blob:") && selectedLocal != null
                && ("content".equals(selectedLocal.getScheme()) || "file".equals(selectedLocal.getScheme()));
        if (!loopback && !local) {
            fail(item, 4, "invalid_source");
            return;
        }
        if ("software".equals(item.mode)) {
            if (ReplaySoftwareVideo.available()) startSoftware(item);
            else fail(item, 4, "software_unavailable");
            return;
        }
        attachSurface(item);
        try {
            item.player = new MediaPlayer();
            item.player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            item.player.setOnPreparedListener(player -> prepared(item));
            item.player.setOnVideoSizeChangedListener((player, width, height) -> resized(item, width, height));
            item.player.setOnSeekCompleteListener(player -> sought(item));
            item.player.setOnCompletionListener(player -> complete(item));
            item.player.setOnBufferingUpdateListener((player, percent) -> {
                if (system(item)) item.percent = Math.max(0, Math.min(100, percent));
            });
            item.player.setOnInfoListener((player, what, extra) -> info(item, what));
            item.player.setOnErrorListener((player, what, extra) -> {
                if (!system(item)) return true;
                fail(item, mediaError(what, extra), "platform_" + what + "_" + extra);
                return true;
            });
            ReplayMediaGateway.Source memory = item.source==null ? null : item.source.resident();
            if (memory!=null) item.player.setDataSource(ReplayVideoPackets.openData(activity,null,memory));
            else if (loopback) item.player.setDataSource(mediaUrl);
            else item.player.setDataSource(activity, selectedLocal);
            SurfaceHolder holder = item.surface.getHolder();
            if (holder.getSurface().isValid()) prepareSystem(item, holder);
            if (system(item)) main.postDelayed(poll, POLL_MS);
        } catch (IOException | RuntimeException error) {
            fail(item, 4, "open_source");
        }
    }

    private void attachSurface(Session item) {
        if (item.matte == null) {
            item.matte = new View(activity);
            item.matte.setBackgroundColor(Color.BLACK);
            item.matte.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            container.addView(item.matte, 0, surfaceParams(-4, -4, 1, 1));
        }
        SurfaceView output = new SurfaceView(activity);
        item.surface = output;
        output.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        output.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                if (!live(item) || item.surface != output) return;
                if (item.software != null) item.software.surface(holder.getSurface());
                else prepareSystem(item, holder);
            }

            @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                if (!live(item) || item.surface != output) return;
                if (item.software != null) item.software.surface(null);
                else if (item.player != null) {
                    try { item.player.setDisplay(null); }
                    catch (RuntimeException ignored) {}
                }
            }
        });
        container.addView(output, 1, surfaceParams(-4, -4, 1, 1));
    }

    private void prepareSystem(Session item, SurfaceHolder holder) {
        if (!system(item) || item.player == null) return;
        try {
            item.player.setDisplay(holder);
            if (!item.prepareCalled) {
                item.prepareCalled = true;
                item.player.prepareAsync();
            }
        } catch (RuntimeException invalid) {
            fail(item, 3, "surface_prepare");
        }
    }

    void box(int id, float left, float top, float width, float height) {
        Session item = get(id);
        if (item == null || !Float.isFinite(left) || !Float.isFinite(top)
                || !Float.isFinite(width) || !Float.isFinite(height)) return;
        item.left = left;
        item.top = top;
        item.width = width;
        item.height = height;
        fitSurface(item);
    }

    void play(int id) {
        Session item = get(id);
        if (item == null) return;
        if (item.software != null) { item.software.play(); return; }
        item.wantPlay = true;
        if (item.ended) {
            item.ended = false;
            seek(id, 0);
        }
        startIfReady(item);
    }

    void pause(int id) {
        Session item = get(id);
        if (item == null) return;
        if (item.software != null) { item.software.pause(); return; }
        item.wantPlay = false;
        item.firstFrameDeadline = item.firstFrameMaxDeadline = 0;
        try {
            if (item.started) item.player.pause();
            item.started = false;
            send(item, "pause");
        } catch (RuntimeException invalid) {
            fail(item, 3, "pause");
        }
    }

    void seek(int id, double seconds) {
        Session item = get(id);
        if (item == null || !Double.isFinite(seconds)) return;
        long target = positionMillis(seconds);
        if (item.software != null) { item.software.seek(target); return; }
        if (item.duration > 0) target = Math.min(target, item.duration);
        item.ended = false;
        item.seekTarget = target;
        item.pendingSeek = target;
        if (!item.prepared || item.seeking) return;
        performSeek(item);
    }

    void rate(int id, double rate) {
        Session item = get(id);
        if (item == null || !Double.isFinite(rate) || rate < 0.25 || rate > 4.0) return;
        if (item.software != null) { item.software.rate((float) rate); return; }
        item.rate = (float) rate;
        if (item.started && item.wantPlay) applyRate(item);
        send(item, "ratechange");
    }

    private static long positionMillis(double seconds) {
        return Math.round(Math.max(0, Math.min(seconds, Integer.MAX_VALUE / 1000.0)) * 1000.0);
    }

    void muted(int id, boolean muted) {
        Session item = get(id);
        if (item == null) return;
        if (item.software != null) { item.software.mute(muted); return; }
        item.muted = muted;
        if (item.prepared) applyMute(item);
    }

    void close(int id) {
        if (get(id) != null) discard();
    }

    void destroy() {
        destroyed = true;
        discard();
    }

    private void prepared(Session item) {
        if (!system(item)) return;
        try {
            item.prepared = true;
            item.duration = Math.max(0, item.player.getDuration());
            int width = item.player.getVideoWidth(), height = item.player.getVideoHeight();
            if (width > 0 && height > 0) {
                item.videoWidth = width;
                item.videoHeight = height;
            }
            if (item.videoWidth < 1 || item.videoHeight < 1) {
                boolean hasVideoTrack = false;
                for (MediaPlayer.TrackInfo track : item.player.getTrackInfo()) {
                    if (track.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO) {
                        hasVideoTrack = true;
                        break;
                    }
                }
                if (!hasVideoTrack) {
                    fail(item, 4, "no_video_track");
                    return;
                }
            }
            fitSurface(item);
            applyMute(item);
            send(item, "loadedmetadata");
            send(item, "canplay");
            if (item.pendingSeek >= 0) performSeek(item);
            else startIfReady(item);
        } catch (RuntimeException invalid) {
            fail(item, 3, "metadata");
        }
    }

    private void resized(Session item, int width, int height) {
        if (!system(item) || width < 1 || height < 1) return;
        if (item.videoWidth == width && item.videoHeight == height) return;
        item.videoWidth = width;
        item.videoHeight = height;
        fitSurface(item);
        if (item.prepared) send(item, "resize");
    }

    private void fitSurface(Session item) {
        if (item.surface == null) return;
        float width = item.width, height = item.height;
        float left = item.left + web.getLeft(), top = item.top + web.getTop();
        int bound = Math.max(4096, Math.max(container.getWidth(), container.getHeight()) * 2);
        if (width < 1 || height < 1 || Math.abs(left) > bound || Math.abs(top) > bound
                || width > bound || height > bound) {
            left = top = -4;
            width = height = 1;
        }
        move(item.matte, left, top, width, height);
        if (item.videoWidth > 0 && item.videoHeight > 0) {
            float scale = Math.min(width / item.videoWidth, height / item.videoHeight);
            float fittedWidth = item.videoWidth * scale, fittedHeight = item.videoHeight * scale;
            left += (width - fittedWidth) / 2;
            top += (height - fittedHeight) / 2;
            width = fittedWidth;
            height = fittedHeight;
        }
        if (item.software != null && height > 1) item.software.viewport(Math.round(width));
        move(item.surface, left, top, width, height);
    }

    private static void move(View view, float left, float top, float width, float height) {
        int l = Math.round(left), t = Math.round(top);
        int w = Math.max(1, Math.round(width)), h = Math.max(1, Math.round(height));
        FrameLayout.LayoutParams old = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (old == null || old.leftMargin != l || old.topMargin != t || old.width != w || old.height != h) {
            view.setLayoutParams(surfaceParams(l, t, w, h));
        }
    }

    private static FrameLayout.LayoutParams surfaceParams(int left, int top, int width, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        return params;
    }

    private void performSeek(Session item) {
        long target = item.pendingSeek;
        item.pendingSeek = -1;
        item.seeking = true;
        item.seekDeadline = SystemClock.elapsedRealtime() + SEEK_TIMEOUT_MS;
        send(item, "seeking");
        try {
            if (Build.VERSION.SDK_INT >= 26) item.player.seekTo(target, MediaPlayer.SEEK_CLOSEST);
            else item.player.seekTo((int) target);
        } catch (RuntimeException invalid) {
            fail(item, 3, "seek");
        }
    }

    private void sought(Session item) {
        if (!system(item)) return;
        item.seeking = false;
        if (item.pendingSeek >= 0) {
            performSeek(item);
            return;
        }
        send(item, "seeked");
        startIfReady(item);
    }

    private void startIfReady(Session item) {
        if (!live(item) || !item.prepared || !item.wantPlay || item.seeking || item.started) return;
        try {
            item.player.start();
            item.started = true;
            applyRate(item);
            if (item.rendered && !item.buffering) send(item, "playing");
            else {
                long now = SystemClock.elapsedRealtime();
                item.firstFrameDeadline = now + FIRST_FRAME_TIMEOUT_MS;
                item.firstFrameMaxDeadline = now + FIRST_FRAME_MAX_WAIT_MS;
                send(item, "waiting");
            }
        } catch (RuntimeException invalid) {
            fail(item, 3, "start");
        }
    }

    private void applyRate(Session item) {
        try {
            if (item.player.getPlaybackParams().getSpeed() != item.rate) {
                item.player.setPlaybackParams(new PlaybackParams().setSpeed(item.rate).setPitch(1f));
            }
        } catch (RuntimeException unsupported) {
            try { item.rate = item.player.getPlaybackParams().getSpeed(); }
            catch (RuntimeException ignored) { item.rate = 1f; }
            send(item, "ratechange");
        }
    }

    private void applyMute(Session item) {
        float volume = item.muted || !item.rendered ? 0f : 1f;
        item.player.setVolume(volume, volume);
    }

    private boolean info(Session item, int what) {
        if (!system(item)) return true;
        switch (what) {
            case MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START:
                if (item.rendered) return true;
                item.rendered = true;
                item.buffering = false;
                item.firstFrameDeadline = item.firstFrameMaxDeadline = 0;
                try {
                    applyMute(item);
                    resized(item, item.player.getVideoWidth(), item.player.getVideoHeight());
                } catch (RuntimeException invalid) {
                    fail(item, 3, "first_frame");
                    return true;
                }
                send(item, "loadeddata");
                send(item, "canplay");
                if (item.wantPlay && !item.seeking) send(item, "playing");
                return true;
            case MediaPlayer.MEDIA_INFO_BUFFERING_START:
                item.buffering = true;
                if (item.wantPlay) send(item, "waiting");
                return true;
            case MediaPlayer.MEDIA_INFO_BUFFERING_END:
                item.buffering = false;
                if (!item.rendered && item.firstFrameDeadline != 0) {
                    item.firstFrameDeadline = SystemClock.elapsedRealtime() + FIRST_FRAME_TIMEOUT_MS;
                }
                if (item.wantPlay && item.rendered && !item.seeking) send(item, "playing");
                return true;
            default:
                return false;
        }
    }

    private void complete(Session item) {
        if (!system(item)) return;
        if (!item.rendered) {
            fail(item, 3, "no_video_frame");
            return;
        }
        item.wantPlay = item.started = item.seeking = false;
        item.ended = true;
        send(item, "ended");
    }

    private void fail(Session item, int code, String reason) {
        if (!live(item)) return;
        boolean mayDecode = code == 3 || code == 4 || reason.equals("prepare_timeout")
                || !item.rendered && reason.startsWith("platform_");
        if ("auto".equals(item.mode) && item.software == null && mayDecode
                && !reason.equals("invalid_source")
                && ReplaySoftwareVideo.available()) {
            startSoftware(item);
            return;
        }
        item.error = code;
        item.errorReason = reason;
        item.wantPlay = item.started = item.seeking = false;
        send(item, "error");
        discard();
    }

    private void startSoftware(Session item) {
        // Before the first visible frame, the silent system player can already have
        // advanced. Resume at the intended position rather than skipping unseen video.
        long position = item.pendingSeek >= 0 ? item.pendingSeek : item.seekTarget;
        if (item.pendingSeek < 0 && !item.seeking && item.rendered && item.player != null) {
            try { position = Math.max(0, item.player.getCurrentPosition()); }
            catch (RuntimeException ignored) {}
        }
        ReplayMediaGateway.Source memory = item.source==null ? null : item.source.resident();
        item.softwarePosition=position;
        item.software = new ReplaySoftwareVideo(activity, main, item.url, item.uri, memory!=null ? memory : item.source,
                null, position,
                item.wantPlay, item.rate, item.muted, (event,state) -> softwareChanged(item, event,state));
        MediaPlayer previous = item.player;
        item.player = null;
        if (previous != null) previous.release();
        // Give the software renderer a fresh queue, including on a system-to-software handoff.
        SurfaceView previousSurface = item.surface;
        item.surface = null;
        if (previousSurface != null) container.removeView(previousSurface);
        attachSurface(item);
        fitSurface(item);
        item.prepared = item.rendered = item.started = false;
        item.seekTarget = position;
        item.seeking = item.buffering = true;
        main.removeCallbacks(poll);
        send(item, "waiting");
        item.software.start();
    }

    private void softwareChanged(Session item, String event, ReplaySoftwareVideo.State video) {
        if (!live(item)) return;
        item.softwarePosition=video.position;
        if (video.width > 0 && video.height > 0 && (item.videoWidth != video.width || item.videoHeight != video.height)) {
            item.videoWidth = video.width;
            item.videoHeight = video.height;
            fitSurface(item);
        }
        item.duration = video.duration;
        item.rate = video.rate;
        item.error = video.error;
        item.errorReason = video.errorReason;
        item.wantPlay = video.wantPlay;
        item.started = video.playing;
        item.seeking = video.seeking;
        item.buffering = video.buffering;
        item.ended = video.ended;
        item.rendered = video.firstFrame;
        item.prepared = video.prepared;
        send(item, event);
        if (video.error != 0) discard();
    }

    private static int mediaError(int what, int extra) {
        if (extra == MediaPlayer.MEDIA_ERROR_IO || extra == MediaPlayer.MEDIA_ERROR_TIMED_OUT) return 2;
        if (extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED) return 4;
        return 3;
    }

    private void send(Session item, String type) {
        if (!live(item)) return;
        long position = 0;
        if (item.software != null) position = item.softwarePosition;
        else if (item.pendingSeek >= 0) position = item.pendingSeek;
        else if (item.seeking) position = item.seekTarget;
        else if (item.ended) position = item.duration;
        else if (item.prepared) {
            try { position = Math.max(0, item.player.getCurrentPosition()); }
            catch (RuntimeException ignored) {}
        }
        int ready = item.error != 0 ? 0 : item.rendered ? (item.buffering ? 2 : 4) : item.prepared ? 2 : 0;
        boolean playing = item.wantPlay && item.started && item.rendered && !item.buffering && !item.seeking;
        long buffered = Math.max(position, item.percent * item.duration / 100);
        try {
            if (item.software!=null) item.skipped=item.software.skippedFrames;
            else if (android.os.Build.VERSION.SDK_INT>=26 && item.player!=null && item.prepared &&
                    android.os.SystemClock.elapsedRealtime()-item.metricsAt>=1000) {
                item.metricsAt=android.os.SystemClock.elapsedRealtime();
                try {
                    android.os.PersistableBundle metrics=item.player.getMetrics();
                    Object n=metrics==null ? null : metrics.get(MediaPlayer.MetricsConstants.FRAMES_DROPPED);
                    if(n instanceof Number)item.skipped=((Number)n).longValue();
                } catch(RuntimeException ignored) {}
            }
            JSONObject state = new JSONObject().put("type", type).put("event", type)
                    .put("skipped",item.skipped)
                    .put("videoCodec",item.software==null?"":item.software.codecName)
                    .put("currentTime", position / 1000.0).put("position", position / 1000.0)
                    .put("duration", item.duration / 1000.0)
                    .put("videoWidth", item.videoWidth).put("videoHeight", item.videoHeight)
                    .put("width", item.videoWidth).put("height", item.videoHeight)
                    .put("paused", !item.wantPlay).put("playing", playing).put("seeking", item.seeking)
                    .put("readyState", ready).put("firstFrame", item.rendered)
                    .put("ended", item.ended).put("bufferedEnd", buffered / 1000.0)
                    .put("rate", item.rate).put("error", item.error).put("errorReason", item.errorReason)
                    .put("decoder", item.software != null || "software".equals(item.mode) ? "software" : "system");
            web.evaluateJavascript("window.replayNativeVideoState&&window.replayNativeVideoState("
                    + item.id + "," + state + ")", null);
        } catch (JSONException invalid) {
            throw new AssertionError(invalid);
        }
    }

    private Session get(int id) {
        return active != null && active.id == id ? active : null;
    }

    private boolean system(Session item) { return live(item) && item.software == null; }

    private boolean live(Session item) {
        return active == item && !destroyed;
    }

    private void discard() {
        Session item = active;
        active = null;
        main.removeCallbacks(poll);
        if (item == null) return;
        if (item.software != null) item.software.close();
        if (item.player != null) item.player.release();
        if (item.surface != null) container.removeView(item.surface);
        if (item.matte != null) container.removeView(item.matte);
    }

    private static final class Session {
        long skipped=-1, metricsAt=-1000;
        final int id;
        final String url;
        final String mode;
        final Uri uri;
        final ReplayMediaGateway.Source source;
        ReplaySoftwareVideo software;
        long softwarePosition;
        final long openedAt = SystemClock.elapsedRealtime();
        MediaPlayer player;
        SurfaceView surface;
        View matte;
        int videoWidth, videoHeight, percent, error;
        String errorReason = "";
        long duration, pendingSeek = -1, seekTarget, seekDeadline, firstFrameDeadline, firstFrameMaxDeadline;
        float left, top, width, height, rate = 1f;
        boolean prepareCalled, prepared, wantPlay, started, muted, rendered, buffering, seeking, ended;
        Session(int id, String url, Uri uri, ReplayMediaGateway.Source source, String mode) {
            this.id = id;
            this.url = url;
            this.mode = "system".equals(mode) || "software".equals(mode) ? mode : "auto";
            this.uri = uri;
            this.source = source;
        }
    }
}
