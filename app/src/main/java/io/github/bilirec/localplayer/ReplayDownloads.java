package io.github.bilirec.localplayer;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.util.AtomicFile;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

final class ReplayDownloads {
    static final String AUTHORITY = "io.github.bilirec.player.downloads";
    static final String PART = "video.part";
    static final String EVENTS = "events";
    static final String CUES = "cues";
    static final Object LOCK = new Object();
    static volatile boolean working;
    static volatile long started;
    private static final Pattern ID = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern HAN = Pattern.compile("[\u3400-\u9fff]");
    // Keep in step with OnlineSources.MAX_SIDECAR: anything fetched online
    // must also be storable and readable after download.
    private static final int SIDECAR_LIMIT = 32 * 1024 * 1024;
    private final Context context;
    private final WebView web;
    private final OnlineSources station;
    private final ExecutorService calls = Executors.newSingleThreadExecutor();
    private volatile boolean closed;
    private static volatile WeakReference<ReplayDownloads> visibleLibrary = new WeakReference<>(null);

    ReplayDownloads(Context context, WebView web, OnlineSources station) {
        this.context = context.getApplicationContext();
        this.web = web;
        this.station = station;
        visibleLibrary = new WeakReference<>(this);
    }

    static void changed() {
        ReplayDownloads open = visibleLibrary.get();
        if (open != null && !open.closed) open.web.post(() -> {
            if (!open.closed) open.web.evaluateJavascript(
                    "window.replayRefreshDownloadState && replayRefreshDownloadState()",null);
        });
    }

    @JavascriptInterface public void request(int id, String action, String payload) {
        if (closed || id <= 0 || action == null || payload == null || payload.length() > 20_000) return;
        try {
            calls.execute(() -> {
                JSONObject result = new JSONObject();
                try {
                    JSONObject args = new JSONObject(payload);
                    Object data;
                    switch (action) {
                        case "list": data = library(context); break;
                        case "enqueue": data = enqueue(context, args); break;
                        case "open": data = open(args.getString("id")); break;
                        case "pause": data = change(context, args.getString("id"), false); break;
                        case "resume": data = change(context, args.getString("id"), true); break;
                        case "discard": data = discard(context, args.getString("id"), false); break;
                        case "cancelDownload": data = discard(context, args.getString("id"), true); break;
                        case "cancelCopy":
                            if (ReplayDownloadCopy.uses(context,args.getString("id"))) ReplayDownloadCopy.cancel(context);
                            data = new JSONObject(); break;
                        default: throw new IOException("无法识别的下载操作");
                    }
                    result.put("ok",true).put("data",data);
                } catch (Exception error) {
                    try { result.put("ok",false).put("error",readableError(error)); }
                    catch (Exception ignored) { return; }
                }
                if (closed) return;
                String reply = JSONObject.quote(result.toString())
                        .replace("\u2028","\\u2028").replace("\u2029","\\u2029");
                web.post(() -> {
                    if (!closed) web.evaluateJavascript("window.replayDownloadResult(" + id + "," + reply + ")",null);
                });
            });
        } catch (RejectedExecutionException ignored) {
            // The Activity is gone.
        }
    }

    void close() {
        closed = true;
        calls.shutdownNow();
    }

    private static JSONObject enqueue(Context context, JSONObject data) throws Exception {
        String source = data.optString("sourceId"), path = data.optString("path");
        String title = data.optString("name").trim();
        long size = Math.max(0,data.optLong("size",0));
        if (source.isEmpty() || source.length() > 1024 || path.isEmpty() || path.length() > 12_000 ||
                ReplayRecordingFormat.of(path) == null) {
            throw new IOException("请先连接站源并选择录像");
        }
        if(data.optBoolean("recording")) throw new IOException("这段录像仍在录制，结束后可下载");
        if (title.isEmpty()) title = path.substring(path.lastIndexOf('/') + 1);
        if (title.length() > 360) title = title.substring(0,360);
        JSONObject job = null;
        synchronized (LOCK) {
            for (File dir : directories(context)) {
                JSONObject prior = read(dir);
                if (prior != null && source.equals(prior.optString("sourceId")) && path.equals(prior.optString("path"))) {
                    job = prior;
                    break;
                }
            }
            if (job == null) {
                String id = UUID.randomUUID().toString().replace("-","");
                File directory = directory(context,id);
                if (!directory.mkdirs()) throw new IOException("无法创建录像下载目录");
                job = new JSONObject().put("id",id).put("sourceId",source).put("path",path)
                        .put("name",title).put("size",size).put("created",System.currentTimeMillis())
                        .put("state","queued");
                ReplaySaveLocation.snapshot(context,job,ReplaySaveLocation.DOWNLOAD);
                job.put("outputName",ReplaySaveLocation.name(title,id,ReplayRecordingFormat.of(path).extension));
                write(directory,job);
            }
        }
        String id = job.getString("id");
        if (!readyFile(context,job)) return change(context,id,true);
        return describe(context,job);
    }

    private static JSONObject change(Context context, String id, boolean resume) throws Exception {
        JSONObject job;
        synchronized (LOCK) {
            File directory = directory(context,id);
            job = require(directory);
            String state = job.optString("state");
            if (!"ready".equals(state) || resume && !readyFile(context,job)) {
                if (!resume || !"running".equals(state) || !working) {
                    job.put("state",resume ? "queued" : "paused").remove("error");
                    write(directory,job);
                }
            }
        }
        if (resume && !"ready".equals(job.optString("state"))) {
            try {
                started = android.os.SystemClock.elapsedRealtime();
                Intent intent = new Intent(context,ReplayDownloadService.class);
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
                else context.startService(intent);
            } catch (RuntimeException error) {
                started = 0;
                throw new IOException("请返回应用，并在已下载录像中继续下载",error);
            }
        }
        return describe(context,job);
    }

    private static JSONObject discard(Context context, String id, boolean unfinishedOnly) throws Exception {
        synchronized (ExportJobs.LOCK) {
            synchronized (LOCK) {
                if (ReplayDownloadCopy.uses(context,id)) throw new IOException("正在另存这段录像，请先完成或取消另存。");
                File dir = directory(context,id);
                JSONObject job = require(dir);
                String state = job.optString("state");
                if (unfinishedOnly && !("paused".equals(state) || "queued".equals(state) || "running".equals(state))) {
                    throw new IOException("只能取消尚未完成的下载。请刷新下载状态");
                }
                if (ExportJobs.referencesInput(context,Uri.parse(mediaUri(id,job)))) {
                    throw new IOException("压制任务仍需要这段录像。请先完成或清除压制任务");
                }
                if (unfinishedOnly && !"paused".equals(state)) {
                    job.put("state","paused");
                    write(dir,job);
                } else if (!unfinishedOnly && ("running".equals(state) && working || "queued".equals(state) &&
                        (working || started != 0 && android.os.SystemClock.elapsedRealtime() - started < 6_000))) {
                    throw new IOException("请先暂停下载，再移除录像");
                }
                if(ReplaySaveLocation.configured(job)) {
                    ReplaySaveLocation.Media media=destination(context,job,dir,false);
                    if(media!=null) media.delete();
                }
                File journalFile = journal(dir).getBaseFile();
                File[] children = dir.listFiles();
                if (children != null) {
                    for (File child : children) {
                        if (!child.equals(journalFile) && !child.delete()) throw new IOException("无法移除录像文件");
                    }
                }
                if (!journalFile.delete()) throw new IOException("无法移除下载记录");
                if (!dir.delete()) throw new IOException("无法移除录像目录");
            }
        }
        if (unfinishedOnly) changed();
        return new JSONObject().put("id",id);
    }

    private static JSONArray library(Context context) throws Exception {
        ReplayDownloadCopy.recover(context);
        List<JSONObject> items = new ArrayList<>();
        synchronized (LOCK) {
            for (File dir : directories(context)) {
                JSONObject job = read(dir);
                if (job != null) items.add(describe(context,job));
            }
        }
        items.sort(Comparator.comparingLong((JSONObject item) -> item.optLong("created")).reversed());
        JSONArray rows = new JSONArray();
        for (JSONObject item : items) rows.put(item);
        return rows;
    }

    private static JSONObject describe(Context context, JSONObject job) throws Exception {
        String id = job.getString("id");
        File dir = directory(context,id);
        String state = job.optString("state");
        boolean active = working || started != 0 && android.os.SystemClock.elapsedRealtime() - started < 6_000;
        if (!active && ("running".equals(state) || "queued".equals(state))) state = "paused";
        long downloaded = 0;
        String error=job.optString("error");
        try {
            ReplaySaveLocation.Media target=destination(context,job,dir,false);
            if(target!=null) downloaded=Math.max(0,target.length());
            if(!ReplaySaveLocation.configured(job) && downloaded==0) downloaded=new File(dir,PART).length();
        } catch(IOException inaccessible) { /* Card can still explain the saved location. */ }
        if ("ready".equals(state) && !(downloaded>0 && downloaded==job.optLong("total",-1))) {
            state="error";
            error="已保存的录像不可用，请检查目录权限，或点继续下载";
        }
        JSONObject result = new JSONObject().put("id",id).put("name",job.optString("name")).put("state",state)
                .put("created",job.optLong("created")).put("size",job.optLong("total",job.optLong("size")))
                .put("bytes",downloaded).put("error",error)
                .put("hasEvents",new File(dir,EVENTS).length() > 0).put("hasCues",new File(dir,CUES).length() > 0)
                .put("warning",job.optString("sidecarWarning"))
                .put("outputLocation",job.optString("outputLocation"))
                .put("sourceId",job.optString("sourceId")).put("path",job.optString("path"));
        ReplayDownloadCopy.describe(context,id,result);
        return result;
    }

    private JSONObject open(String id) throws Exception {
        File dir = directory(context,id);
        JSONObject job = require(dir);
        ReplaySaveLocation.Media video = video(context,id);
        if (video == null) {
            throw new IOException("录像尚未下载完成");
        }
        ReplayRecordingFormat format = videoFormat(job);
        long size=job.getLong("total");
        JSONObject result = new JSONObject().put("id",id).put("title",job.optString("name"))
                .put("format",format.extension.substring(1)).put("url",format != ReplayRecordingFormat.MP4 ? "" : station.shareLocalMedia(new ReplayMediaGateway.LocalSource() {
                    @Override long size(){return size;}
                    @Override java.io.InputStream openAt(long offset)throws IOException{return video.input(offset);}
                }))
                .put("uri",mediaUri(id,job));
        String warning = job.optString("sidecarWarning");
        warning = joinWarning(warning,loadSidecar(result,dir,EVENTS,"无法读取本地弹幕"));
        warning = joinWarning(warning,loadSidecar(result,dir,CUES,"无法读取本地字幕"));
        if (!warning.isEmpty()) result.put("warning",warning);
        return result;
    }

    static boolean ownsUri(Context context, Uri uri) {
        return jobForUri(context,uri) != null;
    }

    static ReplayRecordingFormat videoFormat(JSONObject job) {
        ReplayRecordingFormat format = ReplayRecordingFormat.of(job.optString("path"));
        return format != null ? format : ReplayRecordingFormat.MP4;
    }

    static String videoName(JSONObject job) {
        return "video" + videoFormat(job).extension;
    }
    private static String mediaUri(String id,JSONObject job) { return "content://" + AUTHORITY + "/" + id + "/" + videoName(job); }

    static JSONObject jobForUri(Context context, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority())) return null;
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 2 || ReplayRecordingFormat.of(parts.get(1)) == null) return null;
        try{
            JSONObject job=read(directory(context,parts.get(0)));
            return job!=null && videoName(job).equals(parts.get(1)) && readyMedia(context,job)!=null ? job : null;
        } catch(IOException error){return null;}
    }

    static ReplaySaveLocation.Media video(Context context, String id) {
        if (!ID.matcher(id).matches()) return null;
        try {
            JSONObject job=read(directory(context,id));
            return readyMedia(context,job);
        } catch (IOException error) {
            return null;
        }
    }

    static ReplaySaveLocation.Media readyMedia(Context context,JSONObject job)throws IOException {
        if(job==null || !"ready".equals(job.optString("state")))return null;
        long total=job.optLong("total",-1);
        ReplaySaveLocation.Media media=destination(context,job,directory(context,job.optString("id")),false);
        return total>0 && media!=null && media.length()==total ? media : null;
    }

    private static boolean readyFile(Context context,JSONObject job) {
        try{return readyMedia(context,job)!=null;}
        catch(IOException unavailable){return false;}
    }

    static ReplaySaveLocation.Media destination(Context context,JSONObject job,File directory,boolean create)throws IOException {
        File legacy=new File(directory,videoName(job));
        String name=job.optString("outputName",legacy.getName());
        return create ? ReplaySaveLocation.create(context,job,ReplaySaveLocation.DOWNLOAD,legacy,name,
                videoFormat(job).documentMime()) :
                ReplaySaveLocation.existing(context,job,ReplaySaveLocation.DOWNLOAD,legacy,name);
    }

    static File root(Context context) { return new File(context.getFilesDir(),"replay-library"); }

    static File directory(Context context, String id) throws IOException {
        if (id == null || !ID.matcher(id).matches()) throw new IOException("无效的录像编号");
        return new File(root(context),id);
    }

    static File[] directories(Context context) {
        File[] dirs = root(context).listFiles(dir -> dir.isDirectory() && ID.matcher(dir.getName()).matches());
        if (dirs == null) return new File[0];
        Arrays.sort(dirs,Comparator.comparingLong(File::lastModified));
        return dirs;
    }

    static JSONObject read(File directory) {
        synchronized (LOCK) {
            try { return new JSONObject(new String(journal(directory).readFully(),StandardCharsets.UTF_8)); }
            catch (Exception error) { return null; }
        }
    }

    static JSONObject require(File directory) throws IOException {
        JSONObject job = read(directory);
        if (job == null) throw new IOException("下载任务不存在");
        return job;
    }

    static void write(File directory, JSONObject job) throws IOException {
        saveAtomic(journal(directory),job.toString().getBytes(StandardCharsets.UTF_8));
    }

    static void writeSidecar(File directory, String name, String value) throws IOException {
        if (value == null || value.isEmpty()) return;
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > SIDECAR_LIMIT) throw new IOException("互动文件超过本地导入上限");
        saveAtomic(new AtomicFile(new File(directory,name)),bytes);
    }

    private static String readSidecar(File directory, String name) throws IOException {
        File file = new File(directory,name);
        if (!file.isFile()) return null;
        if (file.length() > SIDECAR_LIMIT) throw new IOException("互动文件超过本地导入上限");
        return new String(new AtomicFile(file).readFully(),StandardCharsets.UTF_8);
    }

    private static String loadSidecar(JSONObject result, File directory, String name, String warning) throws Exception {
        try {
            String value = readSidecar(directory,name);
            if (value != null) result.put(name,value);
            return "";
        } catch (IOException error) { return warning; }
    }

    static String joinWarning(String first, String second) {
        if (first == null || first.isEmpty()) return second;
        return second.isEmpty() ? first : first + "，" + second;
    }

    private static AtomicFile journal(File directory) { return new AtomicFile(new File(directory,"download.json")); }

    private static void saveAtomic(AtomicFile file, byte[] value) throws IOException {
        FileOutputStream output = file.startWrite();
        try { output.write(value); file.finishWrite(output); }
        catch (IOException error) { file.failWrite(output); throw error; }
    }

    static String readableError(Exception error) {
        String message = error.getMessage();
        if (message != null && message.length() <= 140 && HAN.matcher(message).find()) return message;
        return "下载暂时无法完成。请检查网络和存储空间后重试";
    }
}
