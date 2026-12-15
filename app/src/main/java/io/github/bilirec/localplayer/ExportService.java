package io.github.bilirec.localplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.MediaStore;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Foreground, sequential hardware pipeline. Only sealed chunks are journalled. */
public final class ExportService extends Service {
    private static final String TAG = "ReplayExport";
    private static final String CHANNEL = "offline-video-export";
    private static final String PAUSE = "io.github.bilirec.player.action.PAUSE_EXPORT";
    private static final int NOTIFICATION_ID = 611;
    private static final long LEGACY_CHUNK_US = 45_000_000L;
    private static final long FAST_CHUNK_US = 120_000_000L;
    private static final long MIN_LAST_CHUNK_US = 500_000L;
    private static final long FREE_RESERVE = 24L * 1024L * 1024L;
    private static final ReentrantLock PIPELINE = new ReentrantLock();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean working = new AtomicBoolean();
    private volatile boolean destroyed;
    private volatile boolean timedOut;
    private volatile long notificationAt;
    private volatile String processingId="";
    private volatile long processingAttempt;
    private NotificationManager notifications;
    private PowerManager power;

    @Override public void onCreate() {
        super.onCreate();
        ReplayLocale.init(this);
        power = getSystemService(PowerManager.class);
        notifications = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(new NotificationChannel(CHANNEL, ReplayLocale.text("离线视频压制"), NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notice = notification("准备恢复压制任务", ExportJobs.liveProgress, true);
        if (Build.VERSION.SDK_INT >= 35) startForeground(NOTIFICATION_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
        else if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIFICATION_ID, notice);
        ExportJobs.serviceActive = true;
        if (intent != null && PAUSE.equals(intent.getAction())) {
            try { ExportJobs.pause(this,intent.getStringExtra("taskId"),intent.getLongExtra("attempt",0),"notification"); }
            catch (IOException error) { Log.e(TAG, "Pausing", error); }
        }
        schedule();
        return START_STICKY;
    }

    private void schedule() {
        if (!working.compareAndSet(false, true)) return;
        worker.execute(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 3);
            try { runTask(); }
            finally { main.post(this::finished); }
        });
    }

    private void finished() {
        working.set(false);
        if (destroyed || timedOut) return;
        synchronized (ExportJobs.LOCK) {
            try {
                JSONObject current = ExportJobs.read(this,processingId);
                String state = current == null ? "" : current.optString("state");
                if ("ready".equals(state)) notifications.notify(NOTIFICATION_ID + 1,
                        notification("压制完成，可打开应用保存成片", 100, false));
                if ("completed".equals(state)) {
                    String directory = ExportJobs.savedDirectory(current);
                    String message = directory.isEmpty() ? "成片已保存到所选文件夹" : ReplayLocale.format("成片已保存到 {0} 目录内",directory);
                    notifications.notify(NOTIFICATION_ID + 1, notification(message, 100, false));
                }
                if ("error".equals(state)) notifications.notify(NOTIFICATION_ID + 1,
                        notification("压制任务需要处理，点此打开", ExportJobs.liveProgress, false));
                ExportJobs.activeId="";
                if (ExportJobs.next(this)!=null) {schedule();return;}
            } catch (IOException error) { Log.e(TAG, "Reporting completion", error); }
            ExportJobs.startedAt = 0;
            ExportJobs.activeId="";
            ExportJobs.serviceActive = false;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        timedOut = true;
        try { ExportJobs.pause(this,processingId,processingAttempt,"timeLimit"); }
        catch (IOException error) { Log.e(TAG, "Checkpointing at platform time limit", error); }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        destroyed = true;
        if (!working.get()) ExportJobs.activeId="";
        ExportJobs.startedAt = 0;
        ExportJobs.serviceActive = false;
        worker.shutdownNow();
        super.onDestroy();
    }

    private void runTask() {
        JSONObject task = null;
        long token = ExportJobs.generation;
        PowerManager.WakeLock awake = null;
        boolean acquired = false;
        try {
            PIPELINE.lockInterruptibly();
            acquired = true;
            synchronized (ExportJobs.LOCK) {
                if (destroyed || timedOut) return;
                task = ExportJobs.next(this);
                if (task == null) return;
                processingId=task.getString("id");
                ExportJobs.activeId=processingId;
                ExportJobs.liveProgress=ExportJobs.phaseProgress(task);
                ExportJobs.liveStage="";
                ExportJobs.resetSpeed();
                token = ExportJobs.generation;
                processingAttempt = task.optLong("runAttempt") + 1;
                ExportJobs.put(task,"runAttempt",processingAttempt);
                if (!task.has("saveKind")) ExportJobs.put(task, "state", "running");
                ExportJobs.save(this, task);
            }
            awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":replay-export");
            awake.acquire();
            if (task.has("saveKind")) saveCopy(task, token);
            else compress(task, token);
        } catch (OutOfMemoryError memory) {
            Log.e(TAG, "Export exceeds available memory", memory);
            if (!cancelled(token)) markError(task, token, new IOException("设备可用内存不足。可降低输出清晰度或减少压制叠层后重试"));
        } catch (Exception failure) {
            if (!cancelled(token)) {
                Log.e(TAG, "Export operation failed", failure);
                markError(task, token, failure);
            }
        } finally {
            if (awake != null && awake.isHeld()) awake.release();
            if (acquired) {
                synchronized (ExportJobs.LOCK) {
                    if (destroyed && processingId.equals(ExportJobs.activeId)) ExportJobs.activeId="";
                }
                PIPELINE.unlock();
            }
        }
    }


    private void compress(JSONObject task, long token) throws Exception {
        Uri source = Uri.parse(task.getString("input"));
        publishProgress(ExportJobs.phaseProgress(task), "检查录像");
        ReplayRecordingFormat format = ReplayFlvCache.exportFormat(this, source, task.optString("source"));
        JSONArray chunks = task.optJSONArray("chunks");
        boolean committed = chunks != null && chunks.length() > 0;
        boolean flv = format == ReplayRecordingFormat.FLV;
        // Sealed chunks from earlier releases use the original extractor's time base.
        // For new tasks normalize fMP4 and TS once, before probing, segment seeks and audio merge.
        boolean container = task.optBoolean("containerPrepared") || (!committed &&
                (format == ReplayRecordingFormat.FMP4 || format == ReplayRecordingFormat.TS));
        if (!flv && !container) {
            compressPrepared(task, token, source, source, sourceFingerprint(getContentResolver(), source));
            return;
        }
        publishProgress(ExportJobs.phaseProgress(task), flv ? "正在准备 FLV 录像" : "正在建立录像压制索引");
        ReplayFlvCache.Lease lease;
        try {
            lease = ReplayFlvCache.acquire(this, source, flv, (bytes, total) -> check(token));
        } catch (IOException failure) {
            check(token);
            if (format != ReplayRecordingFormat.TS || committed || task.optBoolean("containerPrepared")) throw failure;
            // Some TS codec combinations are supported directly by the device but cannot be put in MP4.
            try {
                publishProgress(ExportJobs.phaseProgress(task), "检查录像");
                compressPrepared(task, token, source, source, sourceFingerprint(getContentResolver(), source));
            } catch (Exception directFailure) {
                directFailure.addSuppressed(failure);
                throw directFailure;
            }
            return;
        }
        try (ReplayFlvCache.Lease prepared = lease) {
            Uri seekable = Uri.fromFile(prepared.file);
            Uri verificationSource = prepared.sourceFingerprint != null ? source : seekable;
            String fingerprint = prepared.sourceFingerprint != null ? prepared.sourceFingerprint
                    : sourceFingerprint(getContentResolver(), seekable);
            if (container && !flv) {
                // A previous failed probe may have saved an incomplete duration without encoding a frame.
                if (!committed && !task.optBoolean("containerPrepared")) task.remove("totalUs");
                task.put("containerPrepared", true);
            }
            compressPrepared(task, token, verificationSource, seekable, fingerprint);
        }
    }

    private void compressPrepared(JSONObject task,long token,Uri source,Uri input,String fingerprint) throws Exception {
        publishProgress(ExportJobs.phaseProgress(task), "读取视频轨道信息");
        if (task.has("sourceFingerprint") && !fingerprint.equals(task.getString("sourceFingerprint"))) {
            throw new IOException("源录像已变更。请清除任务并重新选择原录像");
        }
        File folder = ExportJobs.directory(this, task);
        int engineVersion = task.optInt("engineVersion",1);
        JSONArray savedChunks = task.optJSONArray("chunks");
        boolean hasSealedChunks = savedChunks != null && savedChunks.length() > 0;
        boolean applyLeadingEdits = !hasSealedChunks || task.optBoolean("leadingEditTiming");
        ReplayEncoder.Info info = ReplayEncoder.probe(this, input,engineVersion>=9,engineVersion>=15,applyLeadingEdits);
        if (info.durationUs <= 0) throw new IOException("无法读取录像时长");
        if ((hasSealedChunks || task.optBoolean("leadingEditTiming")) && task.has("totalUs")
                && task.getLong("totalUs") != info.durationUs) {
            throw new IOException("源录像时长已变更，请建立新任务");
        }
        if (applyLeadingEdits) task.put("leadingEditTiming", true);
        ExportJobs.put(task, "sourceFingerprint", fingerprint);
        ExportJobs.put(task, "totalUs", info.durationUs);
        long chunkLength = engineVersion >= 2 ? FAST_CHUNK_US : LEGACY_CHUNK_US;
        JSONArray journal = task.optJSONArray("chunks");
        if (journal == null) journal = new JSONArray();
        List<File> chunks = new ArrayList<>();
        List<Long> spans = new ArrayList<>();
        long position = resumeChunks(journal, folder, chunks, spans, info.durationUs,chunkLength);
        while (journal.length() > chunks.size()) journal.remove(journal.length() - 1);
        ExportJobs.put(task, "positionUs", position);
        ExportJobs.put(task, "chunks", journal);
        checkpoint(task, token);
        ExportJobs.liveProgress = ExportJobs.phaseProgress(task);
        JSONObject configuration = readOverlay(new File(folder, "overlays.json"));
        JSONObject options = configuration.optJSONObject("options");
        if (options == null) options = new JSONObject();
        options.remove("_emoteDir");
        File taskImages = new File(folder,"emotes");
        if (taskImages.isDirectory()) options.put("_emoteDir",taskImages.getCanonicalPath());
        configuration.put("options",options);
        options.put("engineVersion",engineVersion);
        options.put("_serialCodec",task.optBoolean("serialCodec"));
        JSONObject priorCodec = chunks.isEmpty() ? null : task.optJSONObject("codec");
        if (engineVersion >= 2 && priorCodec != null) pinCodec(options,priorCodec);
        ExportJobs.liveCodec = priorCodec;
        ExportJobs.liveCodecFailures = task.optJSONArray("codecFailures");
        boolean throttle = options.optBoolean("throttle");
        Process.setThreadPriority(throttle ? Process.THREAD_PRIORITY_BACKGROUND : Process.THREAD_PRIORITY_DEFAULT);
        long initialPosition = position, started = SystemClock.elapsedRealtime();
        try (ReplayEncoder.SegmentSource video = new ReplayEncoder.SegmentSource(this, input,engineVersion>=15)) {
            while (position < info.durationUs) {
                check(token);
                requireSpace(folder, FREE_RESERVE);
                int index = chunks.size();
                long from = position;
                long to = chunkEnd(from, info.durationUs,chunkLength);
                long span = to - from;
                File scratch = new File(folder, "chunk.part");
                File chunk = chunkFile(folder, index);
                remove(scratch); remove(chunk);
                int segmentNumber = index + 1;
                long segmentTotal = chunkCount(info.durationUs,chunkLength);
                String template = "压制第 {0} 段，共 {1} 段";
                String segment = ReplayLocale.fill(template,segmentNumber,segmentTotal);
                java.util.function.Supplier<String> notice = () -> ReplayLocale.format(template,segmentNumber,segmentTotal);
                publishProgress((int) (92.0 * from / info.durationUs), segment, notice);
                ReplayEncoder.Progress segmentProgress = progress(token,
                        fraction -> {
                            double processed = from + fraction * span;
                            updateSpeed(initialPosition,started,processed,info.durationUs);
                            publishProgress((int) (92.0 * processed / info.durationUs), segment, notice);
                        });
                try {
                    ReplayEncoder.encodeSegment(video, scratch, info, from, to, configuration, segmentProgress);
                } catch (IOException failure) {
                    check(token);
                    JSONObject attempted = ExportJobs.liveCodec;
                    if (engineVersion < 4 || options.optBoolean("_serialCodec") || attempted == null
                            || !attempted.optBoolean("parallel") || !ReplayEncoder.canRetrySerial(failure)) throw failure;
                    // No part of the current segment is committed. Retry with one submitting thread,
                    // retaining any pinned codec parameters and all previously sealed segments.
                    options.put("_serialCodec", true);
                    task.put("serialCodec", true);
                    checkpoint(task, token);
                    remove(scratch);
                    publishProgress((int) (92.0 * from / info.durationUs), "编解码器响应较慢，切换单路重试当前分段");
                    ReplayEncoder.encodeSegment(video, scratch, info, from, to, configuration, segmentProgress);
                }
                if (engineVersion < 13) video.close();
                check(token);
                verifyVideo(scratch);
                // A vendor may select different AVC parameters when recovering from
                // a dropped Surface frame. Validate the candidate before journaling it.
                if (!chunks.isEmpty() && "original".equals(options.optString("quality")))
                    ReplayEncoder.verifySegmentFormat(chunks.get(0), scratch);
                seal(scratch, chunk);
                JSONObject entry = new JSONObject();
                entry.put("endUs", to);
                entry.put("firstFrameOffsetUs",video.firstFrameOffsetUs);
                entry.put("bytes", chunk.length());
                journal.put(entry);
                chunks.add(chunk);
                spans.add(span);
                position = to;
                JSONObject codec = ExportJobs.liveCodec;
                if (codec != null) {
                    task.put("codec",codec);
                    if (engineVersion >= 2) pinCodec(options,codec);
                }
                if (ExportJobs.liveCodecFailures != null) task.put("codecFailures",ExportJobs.liveCodecFailures);
                ExportJobs.put(task, "positionUs", position);
                checkpoint(task, token);
            }
        }
        check(token);
        ExportJobs.liveRate = 0;
        if (!fingerprint.equals(sourceFingerprint(getContentResolver(),source))) {
            throw new IOException("压制期间源录像发生变更，请清除任务并重新选择原录像");
        }
        long videoBytes = 0;
        for (File chunk : chunks) videoBytes += chunk.length();
        ReplaySaveLocation.Media result=ExportJobs.destination(this,task,true);
        boolean custom=result.document!=null;
        if(custom && !result.document.toString().equals(task.optString("outputDocument"))) {
            try {
                task.put("outputDocument",result.document.toString());
                checkpoint(task,token);
            } catch(Exception failure) {
                try{result.delete();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
        publishProgress(92, "合并成片");
        List<Long> firstOffsets=new ArrayList<>(journal.length());
        for (int i=0;i<journal.length();i++) firstOffsets.add(journal.getJSONObject(i).optLong("firstFrameOffsetUs",0));
        ReplayEncoder.Progress mergeProgress=progress(token,
                fraction->publishProgress(92+(int)(7.0*fraction),"合并成片"));
        if(custom && Build.VERSION.SDK_INT>=26) {
            try(ParcelFileDescriptor output=result.open("rw")) {
                ReplaySaveLocation.truncate(output.getFileDescriptor(),0);
                ReplayEncoder.merge(this,input,chunks,spans,firstOffsets,null,output.getFileDescriptor(),mergeProgress);
                output.getFileDescriptor().sync();
            }
        } else {
            File outputFolder=custom ? folder : result.file.getParentFile();
            requireSpace(outputFolder,FREE_RESERVE+videoBytes);
            File scratch=new File(outputFolder,task.getString("id")+".part");
            remove(scratch);
            try {
                ReplayEncoder.merge(this,input,chunks,spans,firstOffsets,scratch,null,mergeProgress);
                check(token);
                verifyVideo(scratch);
                if(custom) {
                    copyFile(getContentResolver(),scratch,result.document,token);
                    if(result.length()!=scratch.length())throw new IOException("成片写入不完整，请检查可用空间");
                } else seal(scratch,result.file);
            } finally {ExportJobs.cleanup(scratch);}
        }
        check(token);
        verifyVideo(result);
        ExportJobs.put(task, "resultBytes", result.length());
        ExportJobs.put(task, "staged", true);
        ExportJobs.put(task, "state",custom ? "completed" : "ready");
        if(custom) {
            task.put("savedUri",result.document.toString());
            task.put("savedDirectory",task.optString("outputLocation"));
        }
        checkpoint(task, token);
        // Retain just the sealed result when the journal says it is complete.
        for (File chunk : chunks) ExportJobs.cleanup(chunk);
        publishProgress(100, "成片已就绪");
    }

    private static void pinCodec(JSONObject options,JSONObject codec) throws Exception {
        options.put("codecEncoder",codec.getString("encoder"));
        options.put("codecDecoder",codec.getString("decoder"));
        options.put("codecCompositor",codec.getString("compositor"));
        if (codec.has("mode")) options.put("codecMode",codec.getString("mode"));
        if (codec.has("color")) options.put("codecColor",codec.getInt("color"));
        if (options.optInt("engineVersion") >= 15) {
            options.put("codecWidth",codec.getInt("width"));
            options.put("codecHeight",codec.getInt("height"));
            options.put("codecFps",codec.getInt("fps"));
        }
    }

    private static void updateSpeed(long initial,long start,double current,long total) {
        long elapsed = SystemClock.elapsedRealtime() - start;
        if (elapsed < 3000 || current <= initial) return;
        double rate = (current - initial) / (1000 * (double) elapsed);
        ExportJobs.liveRate = rate;
        ExportJobs.liveEtaSeconds = Math.round((total - current) / (rate * 1_000_000));
    }

    private static long resumeChunks(JSONArray journal, File directory, List<File> chunks,
                                     List<Long> spans, long total,long length) throws Exception {
        long position = 0;
        for (int index = 0; index < journal.length(); index++) {
            JSONObject entry = journal.optJSONObject(index);
            if (entry == null) break;
            long end = entry.optLong("endUs");
            File part = chunkFile(directory, index);
            if (position >= total || end != chunkEnd(position, total,length)
                    || !part.isFile() || part.length() != entry.optLong("bytes")) break;
            try { verifyVideo(part); }
            catch (Exception invalid) { break; }
            spans.add(end - position);
            chunks.add(part);
            position = end;
        }
        return position;
    }

    private static File chunkFile(File directory, int index) { return new File(directory, "chunk-" + index + ".mp4"); }

    private static long chunkEnd(long start, long duration,long length) {
        long remaining = duration - start;
        // Keep very short tails in the previous segment so they contain video samples.
        return remaining <= length + MIN_LAST_CHUNK_US ? duration : start + length;
    }

    private static long chunkCount(long duration,long length) {
        return 1 + Math.max(0, duration - MIN_LAST_CHUNK_US - 1) / length;
    }

    private static JSONObject readOverlay(File path) throws Exception {
        byte[] bytes = new android.util.AtomicFile(path).readFully();
        return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    }

    static String sourceFingerprint(ContentResolver resolver, Uri input) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (ParcelFileDescriptor descriptor = resolver.openFileDescriptor(input, "r")) {
            if (descriptor == null) throw new IOException("源文件无法读取");
            long bytes = descriptor.getStatSize();
            digest.update(ByteBuffer.allocate(8).putLong(bytes).array());
            byte[] sample = new byte[32768];
            int leading = Os.pread(descriptor.getFileDescriptor(), sample, 0, sample.length, 0);
            if (leading > 0) digest.update(sample, 0, leading);
            if (bytes > sample.length) {
                int tail = Os.pread(descriptor.getFileDescriptor(), sample, 0, sample.length, bytes - sample.length);
                if (tail > 0) digest.update(sample, 0, tail);
            }
        }
        return android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP);
    }

    private static void verifyVideo(File file) throws IOException {
        verifyVideo(new ReplaySaveLocation.Media(null,file,null));
    }

    private static void verifyVideo(ReplaySaveLocation.Media media) throws IOException {
        if (media.length() < 64) throw new IOException("压制输出为空或不完整");
        MediaExtractor extractor = new MediaExtractor();
        try {
            media.extract(extractor);
            for (int track = 0; track < extractor.getTrackCount(); track++) {
                MediaFormat format = extractor.getTrackFormat(track);
                String type = format.getString(MediaFormat.KEY_MIME);
                if (type != null && type.startsWith("video/")) {
                    extractor.selectTrack(track);
                    if (extractor.getSampleTime() >= 0 && (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) return;
                    throw new IOException("视频缺少可解码的起始关键帧");
                }
            }
            throw new IOException("压制输出没有视频轨道");
        } finally { extractor.release(); }
    }

    private static void requireSpace(File directory, long minimum) throws IOException {
        if (directory.getUsableSpace() < minimum) throw new IOException("存储空间不足，请清理空间后继续任务");
    }
    private static void remove(File file) throws IOException {
        if (file.exists() && !file.delete()) throw new IOException("无法整理上次中断的临时文件");
    }
    private static void seal(File before, File destination) throws IOException {
        try (FileOutputStream output = new FileOutputStream(before, true)) { output.getFD().sync(); }
        if (!before.renameTo(destination)) throw new IOException("无法提交压制文件");
        // A journal after this rename must never reference a directory entry that was not flushed.
        try {
            java.io.FileDescriptor parent = Os.open(destination.getParent(), OsConstants.O_RDONLY, 0);
            try { Os.fsync(parent); }
            finally { Os.close(parent); }
        } catch (android.system.ErrnoException ignored) {
            Log.d(TAG, "Directory fsync unavailable; chunks are re-verified before reuse");
        }
    }

    private void saveCopy(JSONObject task, long token) throws Exception {
        File result = ExportJobs.resultFile(this, task);
        if (result == null) throw new IOException("找不到完整的压制文件");
        if ("folder".equals(task.getString("saveKind"))) {
            saveToFolder(result, task, token);
            return;
        }
        if (!"downloads".equals(task.getString("saveKind")) || Build.VERSION.SDK_INT < 29) {
            throw new IOException("请重新选择成片保存位置");
        }
        ContentResolver resolver = getContentResolver();
        Uri destination = task.has("destination") ? Uri.parse(task.getString("destination")) : null;
        DownloadState download = destination == null ? DownloadState.MISSING
                : downloadState(resolver, destination, result.length());
        if (download == DownloadState.COMPLETE) {
            markSaved(task, token, destination);
            return;
        }
        if (download == DownloadState.MISSING) {
            destination = createPendingDownload(resolver, task);
            ExportJobs.put(task, "destination", destination.toString());
            try { checkpoint(task, token); }
            catch (Exception error) { resolver.delete(destination, null, null); throw error; }
        }
        publishProgress(100, "保存成片");
        copyFile(resolver, result, destination, token);
        check(token);
        if (documentBytes(resolver, destination, token, result.length()) != result.length()) {
            throw new IOException("保存文件的大小校验失败");
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        if (resolver.update(destination, values, null, null) != 1) throw new IOException("无法完成下载目录发布");
        markSaved(task, token, destination);
    }

    private void saveToFolder(File result, JSONObject task, long token) throws Exception {
        ContentResolver resolver = getContentResolver();
        Uri tree = Uri.parse(task.getString("tree"));
        String ticket = task.getString("saveTicket");
        String temporary = pendingName(ticket);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Uri destination = findDocument(resolver, tree, temporary);
        String proposed = task.optString("proposedFilename");
        if (!proposed.isEmpty() && destination == null) {
            Uri published = findDocument(resolver, tree, proposed);
            if (published != null && documentBytes(resolver, published, token, result.length()) == result.length()
                    && matchesResult(resolver,published,result,token)) {
                markSaved(task, token, published);
                return;
            }
        }
        if (destination == null) {
            if ((documentFlags(resolver, parent) & Document.FLAG_DIR_SUPPORTS_CREATE) == 0) {
                throw new IOException("该文件夹无法新建成片，请选择手机内部存储中的可写文件夹");
            }
            destination = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", temporary);
            if (destination == null) throw new IOException("无法在所选文件夹建立临时文件");
        }
        ExportJobs.put(task, "destination", destination.toString());
        checkpoint(task, token);
        if ((documentFlags(resolver, destination) & Document.FLAG_SUPPORTS_RENAME) == 0) {
            DocumentsContract.deleteDocument(resolver, destination);
            throw new IOException("该文件夹不支持安全重命名。成片已保留，请换一个本地文件夹");
        }
        copyFile(resolver, result, destination, token);
        if (documentBytes(resolver, destination, token, result.length()) != result.length()) {
            throw new IOException("保存文件的大小校验失败");
        }
        proposed = task.getString("filename");
        if (findDocument(resolver, tree, proposed) != null) {
            proposed = proposed.substring(0, proposed.length() - 4) + "-" + ticket.substring(0, 12) + ".mp4";
            if (findDocument(resolver, tree, proposed) != null) throw new IOException("所选文件夹已有同名文件，请更换保存位置");
        }
        ExportJobs.put(task, "proposedFilename", proposed);
        checkpoint(task, token);
        check(token);
        Uri published = DocumentsContract.renameDocument(resolver, destination, proposed);
        if (published == null) throw new IOException("无法完成成片重命名。成片已保留，可重试或更换文件夹");
        markSaved(task, token, published);
    }

    private static String pendingName(String ticket) { return "bilirec-player-" + ticket + ".part"; }

    // After a crash between rename and checkpoint, a different same-sized file can occupy that name.
    private boolean matchesResult(ContentResolver resolver,Uri published,File result,long token) throws IOException {
        java.io.InputStream stream=resolver.openInputStream(published);
        if (stream==null) return false;
        try (java.io.DataInputStream candidate=new java.io.DataInputStream(stream);
             FileInputStream expected=new FileInputStream(result)) {
            byte[] left=new byte[64*1024], right=new byte[left.length];
            int count;
            while ((count=expected.read(left))!=-1) {
                check(token);
                candidate.readFully(right,0,count);
                for (int i=0;i<count;i++) if (left[i]!=right[i]) return false;
            }
            return candidate.read()==-1;
        } catch (java.io.EOFException truncated) {return false;}
    }

    private static Uri findDocument(ContentResolver resolver, Uri tree, String name) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor cursor = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            if (cursor == null) throw new IOException("无法读取保存文件夹");
            while (cursor.moveToNext()) {
                if (name.equals(cursor.getString(1))) return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
            }
        }
        return null;
    }

    private static int documentFlags(ContentResolver resolver, Uri uri) throws IOException {
        try (Cursor cursor = resolver.query(uri, new String[]{Document.COLUMN_FLAGS}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("无法核对子文件权限");
            return cursor.getInt(0);
        }
    }

    private long documentBytes(ContentResolver resolver, Uri uri, long token, long expected) throws IOException {
        ParcelFileDescriptor fd = resolver.openFileDescriptor(uri, "r");
        if (fd == null) throw new IOException("无法重新读取保存的文件");
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            long total = fd.getStatSize();
            if (total >= 0) return total;
            total = 0;
            int count;
            byte[] buffer = new byte[1024 * 1024];
            while ((count = input.read(buffer)) != -1 && total <= expected) {
                check(token);
                total += count;
            }
            return total;
        }
    }

    private Uri createPendingDownload(ContentResolver resolver, JSONObject task) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, task.optString("filename", "录播-带画面叠层.mp4"));
        values.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, ExportJobs.DOWNLOAD_DIRECTORY);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("无法在下载目录建立成片");
        return uri;
    }

    private enum DownloadState {MISSING, PENDING, COMPLETE}

    private static DownloadState downloadState(ContentResolver resolver, Uri uri, long expectedBytes) {
        try (Cursor cursor = resolver.query(uri, new String[] {
                MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.SIZE }, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) return DownloadState.MISSING;
            if (cursor.getInt(0) != 0) return DownloadState.PENDING;
            // A visible file of a different size may have been edited outside the app.
            return cursor.getLong(1) == expectedBytes ? DownloadState.COMPLETE : DownloadState.MISSING;
        }
    }

    private void copyFile(ContentResolver resolver, File source, Uri destination, long token) throws Exception {
        ParcelFileDescriptor descriptor = resolver.openFileDescriptor(destination, "rwt");
        if (descriptor == null) throw new IOException("无法打开保存位置");
        try (ParcelFileDescriptor.AutoCloseOutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(descriptor);
             FileInputStream input = new FileInputStream(source)) {
            byte[] buffer = new byte[1024 * 1024];
            long copied = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                check(token);
                output.write(buffer, 0, count);
                copied += count;
                String percent = (100 * copied / source.length()) + "%";
                publishProgress(100, "保存成片 " + percent, () -> ReplayLocale.format("保存成片 {0}",percent));
            }
            output.flush();
            if (descriptor.getStatSize() >= 0) {
                output.getFD().sync();
                if (descriptor.getStatSize() != source.length()) throw new IOException("保存文件的大小校验失败");
            }
            if (copied != source.length()) throw new IOException("未能完整复制成片");
        }
    }

    private void markSaved(JSONObject task, long token, Uri destination) throws IOException {
        ExportJobs.put(task, "savedUri", destination.toString());
        ExportJobs.put(task, "savedDirectory", "downloads".equals(task.optString("saveKind")) ? ExportJobs.DOWNLOAD_DIRECTORY : "");
        ExportJobs.put(task, "state", "completed");
        task.remove("saveKind");
        task.remove("destination");
        task.remove("tree");
        task.remove("saveTicket");
        task.remove("proposedFilename");
        checkpoint(task, token);
    }

    static void clearIncompleteDestination(Context context, JSONObject task) {
        if (!task.has("saveKind")) return;
        ContentResolver resolver = context.getContentResolver();
        try {
            if ("downloads".equals(task.optString("saveKind")) && task.has("destination") && Build.VERSION.SDK_INT >= 29) {
                Uri destination = Uri.parse(task.optString("destination"));
                try (Cursor cursor = resolver.query(destination, new String[] {MediaStore.MediaColumns.IS_PENDING},
                        null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && cursor.getInt(0) != 0) resolver.delete(destination, null, null);
                }
            } else if ("folder".equals(task.optString("saveKind")) && task.has("tree") && task.has("saveTicket")) {
                Uri tree = Uri.parse(task.optString("tree"));
                Uri pending = findDocument(resolver, tree, pendingName(task.optString("saveTicket")));
                if (pending != null) DocumentsContract.deleteDocument(resolver, pending);
            }
        } catch (Exception ignored) { Log.w(TAG, "Could not remove interrupted save target"); }
    }

    private void checkpoint(JSONObject task, long token) throws IOException {
        synchronized (ExportJobs.LOCK) {
            check(token);
            ExportJobs.save(this, task);
        }
    }

    private void markError(JSONObject task, long token, Exception failure) {
        if (task == null) return;
        synchronized (ExportJobs.LOCK) {
            if (cancelled(token)) return;
            ExportJobs.put(task, "state", "error");
            if (ExportJobs.liveCodecFailures != null) ExportJobs.put(task,"codecFailures",ExportJobs.liveCodecFailures);
            // The last attempted decoder is diagnostic only. Resumption still uses the sealed segments' codec.
            ExportJobs.put(task,"failedCodec",ExportJobs.liveCodec);
            String message = failure.getLocalizedMessage();
            if (message==null) message="无法完成压制";
            String stage=ExportJobs.liveStage;
            if (stage!=null && !stage.isEmpty()) message=stage+"："+message;
            ExportJobs.put(task, "error", message.substring(0, Math.min(message.length(), 280)));
            try { ExportJobs.save(this, task); }
            catch (IOException error) { Log.e(TAG, "Saving error state", error); }
        }
    }

    private boolean cancelled(long token) {
        return destroyed || timedOut || token != ExportJobs.generation || Thread.currentThread().isInterrupted();
    }
    private void check(long token) throws InterruptedIOException {
        if (cancelled(token)) throw new InterruptedIOException("压制已暂停");
    }

    private ReplayEncoder.Progress progress(long token, java.util.function.DoubleConsumer writer) {
        return new ReplayEncoder.Progress() {
            private String negotiatedMode = "";
            private int negotiatedColor = -1;
            private JSONObject chosenCodec;
            private int width, height, fps, bitrate;
            private String bitrateMode;
            private int sourceFps, fpsLimit;
            private Boolean parallel;
            @Override public void outputPolicy(String mode, int sourceFps, int fpsLimit) {
                bitrateMode = mode;
                this.sourceFps = sourceFps;
                this.fpsLimit = fpsLimit;
            }
            @Override public void scheduling(boolean parallel) { this.parallel = parallel; }
            @Override public void outputFormat(int width, int height, int fps, int bitrate) {
                this.width = width;
                this.height = height;
                this.fps = fps;
                this.bitrate = bitrate;
            }
            @Override public boolean cancelled() { return ExportService.this.cancelled(token); }
            @Override public void convertingAudio() { publishProgress(92,"正在转换兼容音轨"); }
            @Override public void negotiated(String mode,int color) {
                negotiatedMode = mode;
                negotiatedColor = color;
                publishCodec();
            }
            @Override public void pipelineFailure(String stage,String codec,String reason) {
                if (cancelled()) return;
                JSONArray previous = ExportJobs.liveCodecFailures;
                JSONArray updated = new JSONArray();
                if (previous != null) for (int i = Math.max(0,previous.length() - 15); i < previous.length(); i++) {
                    updated.put(previous.optJSONObject(i));
                }
                JSONObject failure = new JSONObject();
                ExportJobs.put(failure,"stage",stage);
                ExportJobs.put(failure,"codec",codec);
                ExportJobs.put(failure,"reason",reason == null ? "" : reason.substring(0,Math.min(reason.length(),250)));
                updated.put(failure);
                ExportJobs.liveCodecFailures = updated;
            }
            @Override public void codec(String encoder,String decoder,String compositor,boolean hardwareEncoder,boolean hardwareDecoder) {
                JSONObject codec = new JSONObject();
                ExportJobs.put(codec,"encoder",encoder);
                ExportJobs.put(codec,"decoder",decoder);
                ExportJobs.put(codec,"compositor",compositor);
                ExportJobs.put(codec,"hardwareEncoder",hardwareEncoder);
                ExportJobs.put(codec,"hardwareDecoder",hardwareDecoder);
                ExportJobs.put(codec,"width",width);
                ExportJobs.put(codec,"height",height);
                ExportJobs.put(codec,"fps",fps);
                ExportJobs.put(codec,"bitrate",bitrate);
                if (bitrateMode != null) {
                    ExportJobs.put(codec,"bitrateMode",bitrateMode);
                    ExportJobs.put(codec,"sourceFps",sourceFps);
                    ExportJobs.put(codec,"fpsLimit",fpsLimit);
                }
                if (parallel != null) ExportJobs.put(codec,"parallel",parallel);
                chosenCodec = codec;
                publishCodec();
            }
            private void publishCodec() {
                if (chosenCodec == null) return;
                if (negotiatedColor >= 0) {
                    ExportJobs.put(chosenCodec,"mode",negotiatedMode);
                    ExportJobs.put(chosenCodec,"color",negotiatedColor);
                }
                ExportJobs.liveCodec = chosenCodec;
            }
            @Override public void update(float fraction) {
                writer.accept(Math.max(0, Math.min(1, fraction)));
            }
        };
    }

    private void publishProgress(int percentage, String stage) {
        publishProgress(percentage, stage, null);
    }

    private void publishProgress(int percentage, String stage, java.util.function.Supplier<String> localizedStage) {
        ExportJobs.liveProgress = percentage;
        ExportJobs.liveStage = stage;
        long now = SystemClock.elapsedRealtime();
        if (destroyed || now - notificationAt < 850) return;
        notificationAt = now;
        notifications.notify(NOTIFICATION_ID, notification(localizedStage == null ? stage : localizedStage.get(), percentage, true));
    }

    private Notification notification(String text, int progress, boolean ongoing) {
        Notification.Builder notice = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent go = PendingIntent.getActivity(this, 611, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        notice.setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle(ReplayLocale.text("Bilirec 播放器"))
                .setContentText(ReplayLocale.text(text)).setContentIntent(go).setOnlyAlertOnce(true).setOngoing(ongoing);
        if (ongoing) {
            notice.setProgress(100, progress, progress <= 0);
            synchronized (ExportJobs.LOCK) {
                String id=processingId;
                long attempt=processingAttempt;
                if (!id.isEmpty() && attempt>0 && id.equals(ExportJobs.activeId)) {
                    Intent pause = new Intent(this, ExportService.class).setAction(PAUSE)
                            .setData(Uri.parse("replay-export:pause/"+id+"/"+attempt)).putExtra("taskId",id).putExtra("attempt",attempt);
                    PendingIntent stop = PendingIntent.getService(this, 612, pause, PendingIntent.FLAG_IMMUTABLE);
                    notice.addAction(new Notification.Action.Builder(null, ReplayLocale.text("暂停"), stop).build());
                }
            }
        } else notice.setAutoCancel(true);
        return notice.build();
    }
}
