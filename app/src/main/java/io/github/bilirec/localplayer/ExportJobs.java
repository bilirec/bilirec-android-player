package io.github.bilirec.localplayer;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/** The journal is private to the app and survives process death, reboot, and app updates. */
public final class ExportJobs {
    static final Object LOCK = new Object();
    private static final String TAG = "ReplayExport";
    private static final int OVERLAY_LIMIT_BYTES = 28 * 1024 * 1024;
    static volatile long generation;
    static volatile long startedAt;
    static volatile boolean serviceActive;
    static volatile String activeId = "";
    // Only read-only snapshots are shared with list/status calls. Workers obtain a private record.
    private static final HashMap<File,JSONObject> snapshots = new HashMap<>();
    static volatile int liveProgress;
    static volatile String liveStage = "";
    static volatile double liveRate;
    static volatile long liveEtaSeconds;
    static volatile JSONObject liveCodec;
    static volatile JSONArray liveCodecFailures;
    static final String RESULT_AUTHORITY = "io.github.bilirec.player.exports";
    static final String DOWNLOAD_DIRECTORY = "Download/Bilirec player";
    private ExportJobs() {}

    public static void start(Context app, Uri input, String inputName, String overlayJson) throws Exception {
        if (input == null || !"content".equals(input.getScheme())) {
            throw new IOException("请先使用系统文件选择器打开手机上的录像");
        }
        if (overlayJson == null || !overlayJson.startsWith("{")) throw new IOException("无法读取压制参数");
        long budget = Math.min(OVERLAY_LIMIT_BYTES, Runtime.getRuntime().maxMemory() / 12);
        if (overlayJson.length() > budget) {
            throw new IOException("本机内存不足以导入这份互动数据。可减少压制叠层后重试");
        }
        if (overlayJson.length() > budget / 3 && overlayJson.getBytes(StandardCharsets.UTF_8).length > budget) {
            throw new IOException("本机内存不足以导入这份互动数据。可减少压制叠层后重试");
        }
        synchronized (LOCK) {
            List<JSONObject> entries = entries(app);
            if (!ReplayDownloads.ownsUri(app,input)) ensureGrant(app.getContentResolver(), input, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            File folder = root(app);
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法建立压制工作目录");
            String id = UUID.randomUUID().toString();
            File jobDirectory = new File(folder, id);
            if (!jobDirectory.mkdir()) throw new IOException("无法建立压制工作目录");
            try {
                // Most recordings with text-only layers need no image snapshot or second JSON parse.
                byte[] overlay = overlayJson.contains("\"emoteFiles\"") || overlayJson.contains("\"_emoteDir\"")
                        ? ReplayEmotes.snapshot(app, jobDirectory, overlayJson) : overlayJson.getBytes(StandardCharsets.UTF_8);
                writeAtomic(new File(jobDirectory, "overlays.json"), overlay);
                JSONObject task = new JSONObject();
                task.put("id", id);
                long created = System.currentTimeMillis();
                if (!entries.isEmpty()) created = Math.max(created,entries.get(entries.size()-1).optLong("created")+1);
                task.put("created",created);
                task.put("input", input.toString());
                task.put("source", inputName == null ? "" : inputName);
                task.put("filename", outputName(inputName));
                ReplaySaveLocation.snapshot(app,task,ReplaySaveLocation.EXPORT);
                task.put("outputName",ReplaySaveLocation.name(task.getString("filename"),id,".mp4"));
                task.put("engineVersion", 16);
                task.put("state", "queued");
                save(app, task);
            } catch (Exception error) {
                cleanup(jobDirectory);
                throw error;
            }
        }
        kick(app);
    }

    public static JSONObject status(Context app) {
        synchronized (LOCK) {
            JSONObject status = new JSONObject();
            try {
                JSONObject task = read(app);
                if (task == null) return status.put("state", "idle").put("progress", 0);
                return summary(app,task);
            } catch (Exception error) {
                Log.e(TAG,"Reading export status",error);
                return put(put(status,"state","error"),"error","无法读取已保存的压制任务");
            }
        }
    }
    static JSONObject queue(Context app) {
        synchronized (LOCK) {
            JSONObject result=new JSONObject();
            JSONArray items=new JSONArray();
            try {
                for (JSONObject task : entries(app)) items.put(summary(app,task));
            } catch (Exception e) {
                Log.e(TAG,"Reading export queue",e); put(result,"error","无法读取压制任务列表");
            }
            return put(put(result,"tasks",items),"activeId",activeId);
        }
    }
    private static JSONObject summary(Context app,JSONObject task) throws JSONException {
                JSONObject status=new JSONObject();
                String state=task.getString("state");
                boolean active=serviceActive && activeId.equals(task.optString("id"));
                status.put("id",task.getString("id")).put("created",task.optLong("created")).put("active",active);
                int progress = phaseProgress(task);
                status.put("state", state);
                if ("paused".equals(state)) status.put("pauseReason", task.optString("pauseReason"));
                status.put("progress", active ? Math.max(progress, liveProgress) : progress);
                status.put("stage", active ? liveStage : "");
                JSONObject codec = active && liveCodec != null ? liveCodec : task.optJSONObject("codec");
                if ("error".equals(state) && task.optJSONObject("failedCodec")!=null) codec=task.optJSONObject("failedCodec");
                if (codec != null) status.put("codec",codec);
                JSONArray failures = active && liveCodecFailures != null ? liveCodecFailures : task.optJSONArray("codecFailures");
                if (failures != null && failures.length() > 0) status.put("codecFailures",failures);
                status.put("engineVersion",task.optInt("engineVersion",1));
                if (active && liveRate > 0) {
                    status.put("rate", liveRate);
                    status.put("etaSeconds", liveEtaSeconds);
                }
                status.put("error", task.optString("error"));
                status.put("source", task.optString("source"));
                status.put("filename", task.optString("filename"));
                status.put("savedUri", task.optString("savedUri"));
                status.put("savedDirectory", savedDirectory(task));
                status.put("checkpointUs", task.optLong("positionUs"));
                status.put("durationUs", task.optLong("totalUs"));
                status.put("hasResult", resultMedia(app, task) != null);
                status.put("directFolder",ReplaySaveLocation.custom(task));
                if (status.optString("savedDirectory").isEmpty() && status.optBoolean("hasResult"))
                    status.put("savedDirectory",task.optString("outputLocation"));
                status.put("downloads", Build.VERSION.SDK_INT >= 29);
                return status;
    }

    static String savedDirectory(JSONObject task) {
        if (task.has("savedDirectory")) return task.optString("savedDirectory");
        // Older journals kept only the published URI. SAF folder exports have document URIs.
        String saved = task.optString("savedUri");
        if (!saved.startsWith("content://media/")) return "";
        List<String> path = Uri.parse(saved).getPathSegments();
        return path.size() == 3 && "downloads".equals(path.get(1)) ? DOWNLOAD_DIRECTORY : "";
    }

    public static void pause(Context app) throws IOException {
        synchronized (LOCK) {
            if (!activeId.isEmpty()) pause(app,activeId);
            else {
                List<JSONObject> jobs=entries(app);
                if (jobs.size()==1) pause(app,jobs.get(0).optString("id"));
            }
        }
    }
    public static void pause(Context app,String id) throws IOException {
        pause(app,id,0,"manual");
    }

    static void pause(Context app,String id,long attempt,String reason) throws IOException {
        synchronized (LOCK) {
            if (id == null || id.isEmpty()) return;
            boolean scoped = !"manual".equals(reason);
            if (scoped && (!id.equals(activeId) || attempt <= 0)) return;
            JSONObject task = read(app,id);
            if (task == null) return;
            String state = task.optString("state");
            if (scoped && (attempt != task.optLong("runAttempt") || "queued".equals(state))) return;
            if (!"queued".equals(state) && !"running".equals(state) && !"saving".equals(state)) return;
            put(task, "state", "paused");
            put(task, "pauseReason", reason);
            save(app, task);
            if (id.equals(activeId)) generation++;
        }
    }

    public static void resume(Context app) throws IOException {
        resume(app,onlyId(app));
    }
    public static void resume(Context app,String id) throws IOException {
        synchronized (LOCK) {
            JSONObject task = read(app,id);
            if (task == null) return;
            String state = task.optString("state");
            if ("ready".equals(state) || "completed".equals(state)) return;
            if (id.equals(activeId) && !"paused".equals(state) && !"error".equals(state)) return;
            put(task, "state", task.has("saveKind") ? "saving" : "queued");
            task.remove("pauseReason");
            // A resumed save is immediately runnable, even before a worker reclaims it.
            // Invalidate the last notification as part of the same journal update.
            put(task, "runAttempt", task.optLong("runAttempt") + 1);
            task.remove("error");
            save(app, task);
        }
        kick(app);
    }

    public static void discard(Context app) throws IOException {
        discard(app,onlyId(app));
    }
    public static void discard(Context app,String id) throws IOException {
        JSONObject task;
        synchronized (LOCK) {
            task = read(app,id);
            if (task == null) return;
            if (id.equals(activeId)) throw new IOException("请先暂停这项任务，稍后再删除");
            if(ReplaySaveLocation.configured(task) && (!ReplaySaveLocation.custom(task) || !task.optBoolean("staged"))) {
                ReplaySaveLocation.Media output=destination(app,task,false);
                if(output!=null)output.delete();
                File scratch=output==null || output.file==null ? null : new File(output.file.getParentFile(),id+".part");
                if(scratch!=null && scratch.isFile() && !scratch.delete())
                    throw new IOException("无法清理未完成的压制文件");
            }
            app.revokeUriPermission(resultUri(id), Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (task.optBoolean("legacyResultUri")) app.revokeUriPermission(resultUri(),Intent.FLAG_GRANT_READ_URI_PERMISSION);
            taskJournal(app,id).delete();
            snapshots.remove(directory(app,task));
        }
        ExportService.clearIncompleteDestination(app, task);
        cleanup(directory(app, task));
    }

    public static boolean supportsDownloads() { return Build.VERSION.SDK_INT >= 29; }

    public static void publishToDownloads(Context app) throws IOException {
        publishToDownloads(app,onlyId(app));
    }
    public static void publishToDownloads(Context app,String id) throws IOException {
        if (!supportsDownloads()) throw new IOException("请通过文件选择器指定保存位置");
        prepareSave(app,id,"downloads",null);
    }

    public static void publish(Context app, Uri target) throws IOException {
        publish(app,onlyId(app),target);
    }
    public static void publish(Context app,String id,Uri target) throws IOException {
        if (target == null || !"content".equals(target.getScheme()) || !DocumentsContract.isTreeUri(target)) {
            throw new IOException("请选择一个文件夹作为保存位置");
        }
        ensureGrant(app.getContentResolver(), target,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        prepareSave(app,id,"folder",target);
    }

    private static void prepareSave(Context app,String id,String kind,Uri destination) throws IOException {
        synchronized (LOCK) {
            JSONObject task = read(app,id);
            if (task == null || resultFile(app, task) == null) throw new IOException("没有可保存的成片");
            if (id.equals(activeId) || "saving".equals(task.optString("state"))) throw new IOException("这项任务正在处理，请稍候");
            if (task.has("saveKind")) ExportService.clearIncompleteDestination(app, task);
            put(task, "state", "saving");
            put(task, "saveKind", kind);
            task.remove("destination");
            task.remove("proposedFilename");
            if (destination == null) {
                task.remove("tree");
                task.remove("saveTicket");
            } else {
                put(task, "tree", destination.toString());
                put(task, "saveTicket", UUID.randomUUID().toString());
            }
            task.remove("error");
            save(app, task);
        }
        kick(app);
    }

    public static File resultFile(Context app) {
        synchronized (LOCK) {
            try { return resultFile(app, read(app)); }
            catch (IOException error) { return null; }
        }
    }

    static File resultFile(Context app, JSONObject task) {
        ReplaySaveLocation.Media media=resultMedia(app,task);
        return media==null ? null : media.file;
    }

    static ReplaySaveLocation.Media resultMedia(Context app, JSONObject task) {
        if (task == null || !task.optBoolean("staged")) return null;
        try {
            ReplaySaveLocation.Media media=destination(app,task,false);
            return media!=null && media.length()==task.optLong("resultBytes",-2) ? media : null;
        } catch(IOException inaccessible){return null;}
    }

    static ReplaySaveLocation.Media destination(Context app,JSONObject task,boolean create)throws IOException {
        File legacy=new File(directory(app,task),"result.mp4");
        String name=task.optString("outputName",legacy.getName());
        return create ? ReplaySaveLocation.create(app,task,ReplaySaveLocation.EXPORT,legacy,name,"video/mp4") :
                ReplaySaveLocation.existing(app,task,ReplaySaveLocation.EXPORT,legacy,name);
    }

    public static Uri resultUri() {
        return Uri.parse("content://" + RESULT_AUTHORITY + "/current.mp4");
    }
    public static Uri resultUri(String id) {
        if (!validId(id)) throw new IllegalArgumentException("无效任务标识");
        return Uri.parse("content://"+RESULT_AUTHORITY+"/result/"+id+".mp4");
    }
    static JSONObject forResult(Context app,Uri uri) throws IOException {
        synchronized (LOCK) {
            if (resultUri().equals(uri)) {
                for (JSONObject item : entries(app)) if (item.optBoolean("legacyResultUri")) return item;
                return null;
            }
            String part=uri.getLastPathSegment();
            if (part==null || !part.endsWith(".mp4")) return null;
            String id=part.substring(0,part.length()-4);
            return validId(id) && resultUri(id).equals(uri) ? read(app,id) : null;
        }
    }
    static boolean referencesInput(Context app,Uri uri) throws IOException {
        synchronized (LOCK) {
            for (JSONObject item : entries(app)) {
                if (uri.toString().equals(item.optString("input")) && !item.optBoolean("staged")) return true;
            }
            return false;
        }
    }
    static boolean validId(String id) {return id!=null && id.matches("[a-f0-9-]{36}");}
    static String onlyId(Context app) throws IOException {
        synchronized (LOCK) {
            List<JSONObject> tasks=entries(app);
            if (tasks.size()!=1) throw new IOException("请在列表中选择具体的压制任务");
            return tasks.get(0).optString("id");
        }
    }
    static JSONObject next(Context app) throws IOException {
        for (JSONObject job : entries(app)) {
            String state=job.optString("state");
            if ("queued".equals(state) || "running".equals(state) || "saving".equals(state)) return read(app,job.optString("id"));
        }
        return null;
    }

    static JSONObject read(Context app) throws IOException {
        synchronized (LOCK) {
            if (!activeId.isEmpty()) {JSONObject job=read(app,activeId);if(job!=null)return job;}
            List<JSONObject> tasks=entries(app);
            return tasks.isEmpty()?null:read(app,tasks.get(0).optString("id"));
        }
    }
    static JSONObject read(Context app,String id) throws IOException {
        synchronized (LOCK) {
            if (!validId(id)) return null;
            migrate(app);
            JSONObject job=readJournal(taskJournal(app,id));
            if (job!=null && !id.equals(job.optString("id"))) throw new IOException("压制任务目录与记录不一致");
            return job;
        }
    }
    private static JSONObject readJournal(AtomicFile journal) throws IOException {
        try {
            if (!journal.getBaseFile().isFile() && !new File(journal.getBaseFile() + ".bak").isFile()) return null;
            JSONObject result = new JSONObject(new String(journal.readFully(), StandardCharsets.UTF_8));
            if (!result.optString("id").matches("[a-f0-9-]{36}")) throw new IOException("任务标识错误");
            return result;
        } catch (JSONException ex) { throw new IOException("无法读取压制记录", ex); }
    }

    static void save(Context app, JSONObject task) throws IOException {
        String id=task.optString("id");
        if (!validId(id)) throw new IOException("无效任务标识");
        synchronized (LOCK) {
            snapshots.remove(directory(app,task));
            write(taskJournal(app,id),task.toString().getBytes(StandardCharsets.UTF_8));
        }
    }
    private static AtomicFile taskJournal(Context app,String id) {
        return new AtomicFile(new File(new File(root(app),id),"job.json"));
    }
    private static void migrate(Context app) throws IOException {
        AtomicFile old=journal(app);
        JSONObject legacy=readJournal(old);
        if (legacy==null) return;
        String id=legacy.optString("id");
        if (readJournal(taskJournal(app,id))==null) {
            put(legacy,"legacyResultUri",true);put(legacy,"created",old.getBaseFile().lastModified());
            save(app,legacy);
        }
        old.delete();
    }
    private static List<JSONObject> entries(Context app) throws IOException {
        migrate(app);
        List<JSONObject> records=new ArrayList<>();
        File[] folders=root(app).listFiles(file -> file.isDirectory() && validId(file.getName()));
        if (folders!=null) for (File folder : folders) {
            JSONObject task=snapshots.get(folder);
            if (task==null) {
                task=read(app,folder.getName());
                if (task!=null) snapshots.put(folder,task);
            }
            if (task!=null) records.add(task);
        }
        records.sort(Comparator.comparingLong((JSONObject row)->row.optLong("created")).thenComparing(row->row.optString("id")));
        return records;
    }

    static void writeAtomic(File path, byte[] data) throws IOException {
        write(new AtomicFile(path), data);
    }

    private static void write(AtomicFile file, byte[] data) throws IOException {
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(data);
            stream.getFD().sync();
            file.finishWrite(stream);
        } catch (IOException error) {
            file.failWrite(stream);
            throw error;
        }
    }

    static int phaseProgress(JSONObject task) {
        if (task.optBoolean("staged")) return 100;
        long total = task.optLong("totalUs");
        if (total <= 0) return 0;
        return (int) Math.min(92, 92.0 * task.optLong("positionUs") / total);
    }

    static void resetSpeed() {
        liveCodec = null;
        liveCodecFailures = null;
        liveRate = 0;
        liveEtaSeconds = 0;
    }

    static JSONObject put(JSONObject target, String key, Object value) {
        try { return target.put(key, value); }
        catch (JSONException error) { throw new IllegalArgumentException(key, error); }
    }

    static File directory(Context app, JSONObject task) {
        return new File(root(app), task.optString("id"));
    }

    static void cleanup(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) cleanup(child);
        if (file.exists() && !file.delete()) Log.w(TAG, "Could not remove a private job file");
    }

    private static File root(Context app) { return new File(app.getNoBackupFilesDir(), "replay-export"); }
    private static AtomicFile journal(Context app) { return new AtomicFile(new File(root(app), "task.json")); }

    static void ensureGrant(ContentResolver resolver, Uri uri, int mode) throws IOException {
        Uri grant = DocumentsContract.isTreeUri(uri)
                ? DocumentsContract.buildTreeDocumentUri(uri.getAuthority(), DocumentsContract.getTreeDocumentId(uri))
                : uri;
        for (android.content.UriPermission saved : resolver.getPersistedUriPermissions()) {
            if (saved.getUri().equals(grant)
                    && ((mode & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0 || saved.isReadPermission())
                    && ((mode & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0 || saved.isWritePermission())) return;
        }
        try { resolver.takePersistableUriPermission(grant, mode); }
        catch (SecurityException invalid) { throw new IOException("系统未能保留文件访问权限，请从本地文件目录重新选择", invalid); }
    }

    static void recover(Context app) throws IOException {
        synchronized (LOCK) {
            if (!serviceActive && next(app)!=null) kick(app);
        }
    }
    private static void kick(Context app) throws IOException {
        synchronized (LOCK) {
            if (serviceActive || startedAt!=0 && SystemClock.elapsedRealtime()-startedAt<3500) return;
            launch(app);
        }
    }
    private static void launch(Context app) throws IOException {
        startedAt = SystemClock.elapsedRealtime();
        Intent start = new Intent(app, ExportService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(start);
            else app.startService(start);
        } catch (RuntimeException error) {
            startedAt = 0;
            throw new IOException("Android 暂时无法启动后台压制，请在应用打开时点继续", error);
        }
    }

    private static String outputName(String inputName) {
        String name = inputName == null || inputName.trim().isEmpty() ? "录播" : inputName.trim();
        name = name.replaceFirst("(?i)\\.[a-z0-9]{1,6}$", "").replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]", "_");
        if (name.length() > 62) name = name.substring(0, 62);
        return name + "-带画面叠层.mp4";
    }
}
