package io.github.bilirec.localplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.ref.WeakReference;

/** The WebView owns playback and audio focus. This service exposes that same player to Android. */
public final class ReplayPlaybackService extends Service {
    interface Host { void onPlaybackCommand(String action); }
    private static final String CHANNEL = "replay_media_controls";
    private static final int NOTICE = 1637;
    private static final String PLAY = "play", PAUSE = "pause", STOP = "stop";
    static final String UNAVAILABLE = "unavailable";
    private static final long PAUSED_FOREGROUND_GRACE = 10 * 60 * 1000L;

    // The activity and service are in the same process. Only the main looper changes this state.
    private static WeakReference<Host> host = new WeakReference<>(null);
    private static WeakReference<Context> owner = new WeakReference<>(null);
    private static ReplayPlaybackService service;
    private static Snapshot latest;
    private static boolean starting;

    static void attach(Context context, Host player) {
        Host previous = host.get();
        if (previous != null && previous != player) {
            previous.onPlaybackCommand(PAUSE);
            clear();
        }
        owner = new WeakReference<>(context);
        host = new WeakReference<>(player);
    }

    static void update(Context context, boolean enabled, String title, String state,
                       long positionMs, long durationMs, double speed) {
        if (owner.get() != context || host.get() == null) return;
        int status;
        if ("playing".equals(state)) status = PlaybackState.STATE_PLAYING;
        else if ("buffering".equals(state) || "waiting".equals(state)) status = PlaybackState.STATE_BUFFERING;
        else if ("paused".equals(state)) status = PlaybackState.STATE_PAUSED;
        else { clear(); return; }
        if (!enabled) { clear(); return; }
        if (latest == null && status == PlaybackState.STATE_PAUSED) return;
        latest = new Snapshot(title,status,positionMs,durationMs,speed);
        if (service != null && !service.finishing && service.promotedOnce) {
            service.publish(false);
        } else if (!starting) {
            starting = true;
            Intent launch = new Intent(context,ReplayPlaybackService.class);
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(launch);
                else context.startService(launch);
            } catch (IllegalStateException | SecurityException unavailable) {
                starting = false;
                latest = null;
                send(UNAVAILABLE);
            }
        }
    }

    static void detach(Context context,Host player) {
        if (owner.get() != context || host.get() != player) return;
        host.clear(); owner.clear(); clear();
    }

    private static void send(String action) {
        Host target = host.get();
        if (target != null) target.onPlaybackCommand(action);
    }

    private static void clear() {
        latest = null;
        // A pending startForegroundService must still promote itself in onStartCommand.
        if (service != null && service.promotedOnce && !service.finishing) service.finishSession();
    }

    private static final class Snapshot {
        final String title;
        final int status;
        final long position, duration;
        final float speed;
        Snapshot(String title,int status,long position,long duration,double speed) {
            this.title = title == null || title.trim().isEmpty() ? ReplayLocale.text("Bilirec 播放器") :
                    title.substring(0,Math.min(title.length(),240));
            this.status = status;
            this.position = Math.max(0,position);
            this.duration = Math.max(0,duration);
            this.speed = speed > 0 && speed <= 32 ? (float)speed : 1;
        }
        boolean paused() { return status == PlaybackState.STATE_PAUSED; }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private NotificationManager manager;
    private AudioManager audio;
    private Runnable releaseModeListener;
    private Snapshot published;
    private long publishedAt;
    private boolean promotedOnce, foreground, finishing;
    private final Runnable demotePaused = () -> {
        if (foreground && latest != null && latest.paused()) {
            stopForeground(STOP_FOREGROUND_DETACH);
            foreground = false;
        }
    };
    private final Runnable checkCall = new Runnable() {
        @Override public void run() {
            if (latest == null || latest.paused() || finishing) return;
            if (callActive()) send(PAUSE);
            else if (releaseModeListener == null) handler.postDelayed(this,1500);
        }
    };
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context context,Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()) && latest != null)
                send(PAUSE);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        ReplayLocale.init(this);
        service = this;
        manager = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        audio = (AudioManager)getSystemService(AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= 31 && audio != null)
            releaseModeListener = ModeChanges.listen(audio,handler,checkCall);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,ReplayLocale.text("回放媒体控制"),NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
        session = new MediaSession(this,"Bilirec Player");
        session.setSessionActivity(openPlayer());
        session.setPlaybackToLocal(new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build());
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { command(PLAY); }
            @Override public void onPause() { command(PAUSE); }
            @Override public void onStop() { command(STOP); }
            @Override public void onCustomAction(String action,Bundle extras) {
                if (STOP.equals(action)) command(STOP);
            }
        },handler);
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisy,filter);
    }

    private void command(String action) {
        if (latest == null || host.get() == null || finishing) return;
        // Do not start media from Bluetooth or the lock screen during an ongoing call.
        if (PLAY.equals(action) && callActive()) return;
        send(action);
        if (STOP.equals(action)) clear();
    }

    private boolean callActive() {
        if (audio == null) return false;
        int mode = audio.getMode();
        return mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                Build.VERSION.SDK_INT >= 30 && mode == AudioManager.MODE_CALL_SCREENING;
    }

    @android.annotation.TargetApi(31)
    private static final class ModeChanges {
        static Runnable listen(AudioManager audio,Handler handler,Runnable check) {
            AudioManager.OnModeChangedListener listener = ignored -> check.run();
            audio.addOnModeChangedListener(handler::post,listener);
            return () -> audio.removeOnModeChangedListener(listener);
        }
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        starting = false;
        finishing = false;
        if (latest == null || host.get() == null) {
            if (!promotedOnce) promote(notice(new Snapshot("",PlaybackState.STATE_PAUSED,0,0,1)));
            finishSession();
            return START_NOT_STICKY;
        }
        publish(!promotedOnce);
        String action = intent == null ? null : intent.getAction();
        if (PLAY.equals(action) || PAUSE.equals(action) || STOP.equals(action)) command(action);
        return START_NOT_STICKY;
    }

    private void publish(boolean force) {
        Snapshot data = latest, prior = published;
        if (data == null) return;
        long now = SystemClock.elapsedRealtime();
        boolean metadata = prior == null || !prior.title.equals(data.title) || prior.duration != data.duration;
        boolean transport = prior == null || prior.status != data.status || prior.speed != data.speed;
        if (metadata) {
            MediaMetadata.Builder labels = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE,data.title);
            if (data.duration > 0) labels.putLong(MediaMetadata.METADATA_KEY_DURATION,data.duration);
            session.setMetadata(labels.build());
        }
        long expected = prior == null ? 0 : prior.position + (prior.status == PlaybackState.STATE_PLAYING
                ? Math.round((now-publishedAt)*prior.speed) : 0);
        if (force || metadata || transport || Math.abs(data.position-expected)>1200) {
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
                            PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
                    .addCustomAction(STOP,ReplayLocale.text("关闭播放"),android.R.drawable.ic_menu_close_clear_cancel)
                    .setState(data.status,data.position,data.status == PlaybackState.STATE_PLAYING ? data.speed : 0,now)
                    .build());
            published = data;
            publishedAt = now;
        }
        if (!session.isActive()) session.setActive(true);
        if (force || metadata || transport) {
            Notification current = notice(data);
            if (!promotedOnce || !foreground && !data.paused()) {
                try {
                    promote(current);
                } catch (IllegalStateException | SecurityException unavailable) {
                    send(UNAVAILABLE);
                    latest = null;
                    finishSession();
                    return;
                }
            } else manager.notify(NOTICE,current);
            handler.removeCallbacks(demotePaused);
            // Older WebViews vary in their focus handling. A call must also pause spoken media
            // on those devices. Observe the audio route without requesting phone permissions.
            handler.removeCallbacks(checkCall);
            if (!data.paused()) handler.post(checkCall);
            if (data.paused()) handler.postDelayed(demotePaused,PAUSED_FOREGROUND_GRACE);
        }
    }

    private void promote(Notification notification) {
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTICE,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(NOTICE,notification);
        foreground = promotedOnce = true;
    }

    private PendingIntent openPlayer() {
        Intent open = new Intent(this,MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this,NOTICE,open,PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent control(String action) {
        Intent command = new Intent(this,ReplayPlaybackService.class).setAction(action);
        return PendingIntent.getService(this,NOTICE,command,PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notice(Snapshot data) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26 ?
                new Notification.Builder(this,CHANNEL) : new Notification.Builder(this);
        boolean paused = data.paused();
        builder.setSmallIcon(R.drawable.ic_playback_notice).setColor(0xffae721c)
                .setContentTitle(data.title).setContentText(ReplayLocale.text(paused ? "回放已暂停" :
                        data.status == PlaybackState.STATE_BUFFERING ? "正在缓冲" : "回放中"))
                .setContentIntent(openPlayer()).setDeleteIntent(control(STOP))
                .setCategory(Notification.CATEGORY_TRANSPORT).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true).setShowWhen(false).setOngoing(!paused)
                .addAction(paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
                        ReplayLocale.text(paused ? "继续" : "暂停"),control(paused ? PLAY : PAUSE))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,ReplayLocale.text("关闭播放"),control(STOP))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0,1));
        if (Build.VERSION.SDK_INT >= 31)
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return builder.build();
    }

    private void finishSession() {
        finishing = true;
        handler.removeCallbacks(demotePaused);
        handler.removeCallbacks(checkCall);
        session.setActive(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        manager.cancel(NOTICE);
        foreground = false;
        published = null;
        stopSelf();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        command(STOP);
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (releaseModeListener != null) releaseModeListener.run();
        unregisterReceiver(noisy);
        session.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        manager.cancel(NOTICE);
        if (service == this) service = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
