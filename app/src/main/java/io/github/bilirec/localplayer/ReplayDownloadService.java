package io.github.bilirec.localplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One authenticated, resumable recording download at a time. */
public final class ReplayDownloadService extends Service {
    private static final String CHANNEL = "replay_download";
    private static final int NOTICE = 721;
    private static final long RESERVE = 24L * 1024 * 1024;
    private static final Pattern PARTIAL = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)", Pattern.CASE_INSENSITIVE);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean draining = new AtomicBoolean();
    private volatile boolean destroyed;
    private volatile int latestStart;
    private long lastNotice;
    private NotificationManager notices;

    @Override public void onCreate() {
        super.onCreate();
        ReplayLocale.init(this);
        notices = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            notices.createNotificationChannel(new NotificationChannel(CHANNEL,ReplayLocale.text("录播下载"),NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        latestStart = startId;
        Notification notice = notification(ReplayLocale.text("准备下载录播"),0,0,true);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTICE,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTICE,notice);
        ReplayDownloads.working = true;
        schedule();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        destroyed = true;
        worker.shutdownNow();
        ReplayDownloads.working = false;
        ReplayDownloads.started = 0;
        super.onDestroy();
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        destroyed = true;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void schedule() {
        if (destroyed || !draining.compareAndSet(false,true)) return;
        worker.execute(() -> {
            try {
                while (!destroyed) {
                    JSONObject job = claim();
                    if (job == null) return;
                    download(job);
                }
            } finally {
                main.post(() -> {
                    draining.set(false);
                    if (destroyed) return;
                    synchronized (ReplayDownloads.LOCK) {
                        if (queued() != null) { schedule(); return; }
                        ReplayDownloads.working = false;
                        ReplayDownloads.started = 0;
                        stopForeground(STOP_FOREGROUND_REMOVE);
                        stopSelfResult(latestStart);
                    }
                });
            }
        });
    }

    private JSONObject queued() {
        for (File directory : ReplayDownloads.directories(this)) {
            JSONObject job = ReplayDownloads.read(directory);
            if (job == null) continue;
            String state = job.optString("state");
            if ("queued".equals(state) || "running".equals(state)) return job;
        }
        return null;
    }

    private JSONObject claim() {
        synchronized (ReplayDownloads.LOCK) {
            JSONObject job = queued();
            if (job == null) return null;
            try {
                job.put("state","running").put("lease",UUID.randomUUID().toString());
                ReplayDownloads.write(ReplayDownloads.directory(this,job.getString("id")),job);
                return job;
            } catch (Exception error) {
                destroyed = true;
                main.post(this::stopSelf);
                return null;
            }
        }
    }

    private void download(JSONObject job) {
        File directory = null;
        PowerManager.WakeLock awake = null;
        try {
            directory = ReplayDownloads.directory(this,job.getString("id"));
            PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
            awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,getPackageName() + ":replay-download");
            awake.acquire();
            check(directory,job);
            show(job,0,0);
            boolean legacy=!ReplaySaveLocation.configured(job);
            ReplayRecordingFormat format=ReplayDownloads.videoFormat(job);
            ReplaySaveLocation.Media video=ReplayDownloads.destination(this,job,directory,false);
            long length=video==null ? -1 : video.length();
            boolean complete=length>0 && (legacy || length==job.optLong("downloadVerified",-1));
            OnlineSources.DownloadSpec source = OnlineSources.prepareDownload(
                    this,job.getString("sourceId"),job.getString("path"),!complete);
            synchronized (ReplayDownloads.LOCK) {
                check(directory,job);
                if(video==null || video.document!=null && length<0)
                    video=ReplayDownloads.destination(this,job,directory,true);
                if (video.document!=null && !video.document.toString().equals(job.optString("outputDocument"))) {
                    try {
                        job.put("outputDocument",video.document.toString());
                        job.remove("downloadVerified");
                        commit(directory,job);
                    } catch(Exception failure) {
                        try{video.delete();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                        throw failure;
                    }
                }
            }
            if (!complete) {
                ReplaySaveLocation.Media target=legacy
                        ? new ReplaySaveLocation.Media(this,new File(directory,ReplayDownloads.PART),null) : video;
                copy(source,directory,target,job);
                try {
                    verifyVideo(target,format);
                } catch (IOException error) {
                    check(directory,job);
                    target.delete();
                    throw error;
                }
                synchronized (ReplayDownloads.LOCK) {
                    check(directory,job);
                    if (legacy && !target.file.renameTo(video.file)) throw new IOException("无法完成录像文件的落盘");
                }
            } else {
                verifyVideo(video,format);
            }
            length=video.length();
            job.put("downloadVerified",length);
            commit(directory,job);
            if (source.title != null && !source.title.isEmpty()) job.put("name",source.title);
            saveSidecars(directory,job,source);
            job.put("total",length).put("state","ready").remove("error");
            job.remove("validator");
            commit(directory,job);
            ReplayDownloads.changed();
        } catch (DownloadPaused ignored) {
            // A manual pause, a concurrent restart, or the Android service limit interrupted this lease.
        } catch (Exception error) {
            if (directory != null && !destroyed) {
                try {
                    job.put("state","error").put("error",ReplayDownloads.readableError(error));
                    commit(directory,job);
                    ReplayDownloads.changed();
                } catch (Exception ignored) {
                    // The current job may have been paused or removed after the error.
                }
            }
        } finally {
            if (awake != null && awake.isHeld()) awake.release();
        }
    }

    private void copy(OnlineSources.DownloadSpec source, File directory, ReplaySaveLocation.Media target, JSONObject job)
            throws Exception {
        long offset = Math.max(0,target.length());
        String validator = job.optString("validator");
        long total = job.optLong("total",-1);
        if (offset > 0 && offset == total) {
            try (ParcelFileDescriptor output = openOutput(directory,target,job)) {
                output.getFileDescriptor().sync();
            }
            return;
        }
        if (validator.isEmpty() || total > 0 && offset > total) offset = 0;
        for (;;) {
            check(directory,job);
            offset = copyResponse(source,directory,target,job,offset,validator);
            total = job.getLong("total");
            if (offset >= total) return;
            validator = job.optString("validator");
            if (validator.isEmpty()) throw new IOException("录播站未提供分段校验信息，无法继续同一录像");
        }
    }

    private long copyResponse(OnlineSources.DownloadSpec source, File directory, ReplaySaveLocation.Media target,
                              JSONObject job,long offset,String validator) throws Exception {
        long priorTotal = job.optLong("total",-1);
        HttpURLConnection response = source.open(offset,validator);
        try {
            int status = response.getResponseCode();
            if (status == 416 && offset > 0) {
                response.disconnect();
                offset = 0;
                response = source.open(0,"");
                status = response.getResponseCode();
            }
            if (status != 200 && status != 206) throw new IOException("录播下载失败（HTTP " + status + "）");
            if (!ReplayDownloads.videoFormat(job).allowsMime(response.getContentType())) {
                throw new IOException("站点未返回录像文件");
            }
            String codec = response.getHeaderField("Content-Encoding");
            if (codec != null && !"identity".equalsIgnoreCase(codec)) {
                throw new IOException("录播站返回了无法校验的压缩传输");
            }
            long total = length(response.getHeaderField("Content-Length"));
            long end = total;
            if (status == 206) {
                long[] bounds = contentRange(response.getHeaderField("Content-Range"));
                if (bounds == null || bounds[0] != offset || (total >= 0 && total != bounds[1] - bounds[0] + 1) ||
                        (offset > 0 && priorTotal > 0 && priorTotal != bounds[2])) {
                    throw new IOException("站点返回的录像断点不匹配");
                }
                end = bounds[1] + 1;
                total = bounds[2];
            } else {
                offset = 0;
                if (total < 0) end = total = job.optLong("size",-1) > 0 ? job.optLong("size") : -1;
            }
            String current = responseValidator(response);
            if (offset > 0 && !current.isEmpty() && !current.equals(validator)) {
                throw new IOException("在线录像已变更，请移除未完成的任务后重新下载");
            }
            if (current.isEmpty() && offset > 0) current = validator;
            long available = target.file==null ? 0 : target.file.getParentFile().getUsableSpace();
            if (total > 0 && available > 0 && total - offset > Math.max(0,available - RESERVE)) {
                throw new IOException("设备存储空间不足，清理空间后可继续");
            }
            try (InputStream input = response.getInputStream();
                 ParcelFileDescriptor.AutoCloseOutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(openOutput(directory,target,job))) {
                ReplaySaveLocation.truncate(output.getFD(),offset);
                job.put("validator",current).put("total",total);
                commit(directory,job);
                byte[] buffer = new byte[128 * 1024];
                long written = offset, lastCheck = 0;
                show(job,written,total);
                for (;;) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastCheck >= 350) {
                        check(directory,job);
                        lastCheck = now;
                    }
                    int read = input.read(buffer);
                    if (read < 0) break;
                    if (read == 0) continue;
                    if (end >= 0 && read > end - written) throw new IOException("录像响应字节数超过站点声明的长度");
                    output.write(buffer,0,read);
                    written += read;
                    if (now - lastNotice >= 1000) show(job,written,total);
                }
                if (written <= offset || end >= 0 && written != end) {
                    throw new IOException("网络连接提前结束。可从已下载位置继续");
                }
                output.getFD().sync();
                check(directory,job);
                if (total < 0) job.put("total",written);
                commit(directory,job);
                return written;
            }
        } finally {
            response.disconnect();
        }
    }

    static long[] contentRange(String value) {
        if (value == null) return null;
        Matcher parts = PARTIAL.matcher(value.trim());
        if (!parts.matches()) return null;
        long start = length(parts.group(1)), end = length(parts.group(2)), total = length(parts.group(3));
        return start >= 0 && end >= start && total > end ? new long[]{start,end,total} : null;
    }

    private static long length(String value) {
        try { return Long.parseLong(value); } catch (RuntimeException error) { return -1; }
    }

    private static String responseValidator(HttpURLConnection response) {
        String tag = response.getHeaderField("ETag");
        if (tag != null && tag.length() > 1 && tag.startsWith("\"") && tag.endsWith("\"")) return tag;
        String modified = response.getHeaderField("Last-Modified");
        return modified == null ? "" : modified;
    }

    // Validate the original container independently of this device's available video decoders.
    private static void verifyFragmentedMp4(ReplaySaveLocation.Media video) throws IOException {
        long length=video.length();
        boolean movie=false, samples=false;
        try (ParcelFileDescriptor fd=video.open("r");
             DataInputStream stream=new DataInputStream(new ParcelFileDescriptor.AutoCloseInputStream(fd))) {
            for (long position=0; length-position>=8; ) {
                ReplaySaveLocation.seek(fd.getFileDescriptor(),position);
                long size=stream.readInt() & 0xffffffffL;
                int type=stream.readInt(), header=8;
                if (size==1) {
                    if (length-position<16) break;
                    size=stream.readLong();
                    header=16;
                } else if (size==0) size=length-position;
                if (size<header || size>length-position) break;
                if (size>header) {
                    movie |= type==0x6d6f6f76;   // moov contains the initialization data
                    samples |= type==0x6d646174; // mdat contains encoded samples
                    if (movie && samples) return;
                }
                position+=size;
            }
        }
        throw new IOException("fMP4 录像缺少初始化信息或完整的媒体数据");
    }

    private static void verifyVideo(ReplaySaveLocation.Media video,ReplayRecordingFormat container) throws IOException {
        if (container == ReplayRecordingFormat.TS) {
            try (InputStream stream = video.input(0)) { container.verifyHeader(stream); }
            return;
        }
        if (container == ReplayRecordingFormat.FMP4) {
            verifyFragmentedMp4(video);
            return;
        }
        if (container == ReplayRecordingFormat.FLV) {
            try (ParcelFileDescriptor fd=video.open("r");
                 DataInputStream source=new DataInputStream(new ParcelFileDescriptor.AutoCloseInputStream(fd))) {
                byte[] header = new byte[9];
                source.readFully(header);
                container.verifyHeader(new java.io.ByteArrayInputStream(header));
                long length = fd.getStatSize();
                long pos = 4L + ((header[6]&255)<<16) + ((header[7]&255)<<8) + (header[8]&255);
                while (pos + 15 <= length) {
                    ReplaySaveLocation.seek(fd.getFileDescriptor(),pos);
                    int tag = source.readUnsignedByte();
                    int size = (source.readUnsignedByte()<<16) | (source.readUnsignedByte()<<8) | source.readUnsignedByte();
                    pos += 15L + size;
                    if (pos > length) break;
                    if ((tag & 31)==9 && size>1) return;
                }
                throw new IOException("FLV 里没有完整的视频数据，请等该段录制完成后再下载");
            }
        }
        MediaExtractor extractor = new MediaExtractor();
        try {
            video.extract(extractor);
            for (int index = 0; index < extractor.getTrackCount(); index++) {
                MediaFormat format = extractor.getTrackFormat(index);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("video/")) continue;
                extractor.selectTrack(index);
                if (extractor.getSampleTime() >= 0) return;
                extractor.unselectTrack(index);
            }
            throw new IOException("下载文件缺少可用的视频轨道");
        } catch (IOException | RuntimeException error) {
            throw new IOException("下载的文件未通过 MP4 校验",error);
        } finally {
            extractor.release();
        }
    }

    private void saveSidecars(File directory, JSONObject job, OnlineSources.DownloadSpec source) throws Exception {
        JSONObject files = source.sidecars();
        String events, cues;
        synchronized (ReplayDownloads.LOCK) {
            check(directory,job);
            events = files.has("eventsError") ? "弹幕获取失败" :
                    saveSidecar(directory,ReplayDownloads.EVENTS,files.optString("events",""),"弹幕未能保存");
            cues = files.has("subsError") ? "字幕获取失败" :
                    saveSidecar(directory,ReplayDownloads.CUES,files.optString("subs",""),"字幕未能保存");
        }
        String warning = ReplayDownloads.joinWarning(events,cues);
        if (!warning.isEmpty()) throw new IOException("视频已保存，" + warning + "。点「继续下载」补齐附件");
        job.remove("sidecarWarning");
    }

    private static String saveSidecar(File directory, String name, String raw, String warning) {
        try { ReplayDownloads.writeSidecar(directory,name,raw); return ""; }
        catch (IOException error) { return warning; }
    }

    private static final class DownloadPaused extends IOException {
        DownloadPaused() { super("下载已暂停"); }
    }

    private ParcelFileDescriptor openOutput(File directory, ReplaySaveLocation.Media target, JSONObject job) throws IOException {
        synchronized (ReplayDownloads.LOCK) {
            check(directory,job);
            return target.open("rw");
        }
    }

    private void check(File directory, JSONObject job) throws DownloadPaused {
        synchronized (ReplayDownloads.LOCK) {
            JSONObject current = ReplayDownloads.read(directory);
            if (destroyed || Thread.currentThread().isInterrupted() || current == null ||
                    !"running".equals(current.optString("state")) ||
                    !job.optString("lease").equals(current.optString("lease"))) {
                throw new DownloadPaused();
            }
        }
    }

    private void commit(File directory, JSONObject job) throws IOException {
        synchronized (ReplayDownloads.LOCK) {
            check(directory,job);
            ReplayDownloads.write(directory,job);
        }
    }

    private void show(JSONObject job, long bytes, long total) {
        lastNotice = SystemClock.elapsedRealtime();
        String title = job.optString("name",ReplayLocale.text("正在下载录播"));
        notices.notify(NOTICE,notification(title,bytes,total,true));
    }

    private Notification notification(String title, long bytes, long total, boolean ongoing) {
        Intent open = new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent click = PendingIntent.getActivity(this,NOTICE,open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26 ?
                new Notification.Builder(this,CHANNEL) : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(title)
                .setContentText(ReplayLocale.text("下载录播到本地")).setOnlyAlertOnce(true).setOngoing(ongoing)
                .setContentIntent(click).setProgress(100,total <= 0 ? 0 : (int)Math.min(100,bytes * 100.0 / total),total <= 0);
        return builder.build();
    }
}
