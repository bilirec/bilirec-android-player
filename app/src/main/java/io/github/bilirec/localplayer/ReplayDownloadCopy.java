package io.github.bilirec.localplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Copies an existing private recording bundle to a user-granted document tree. */
public final class ReplayDownloadCopy extends Service {
    private static final String CHANNEL="replay_copy", CANCEL="cancel";
    private static final int NOTICE=1641;
    private static final Object LOCK=ReplayDownloads.LOCK;
    private static volatile boolean running;
    private static long startAt;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile boolean cancelled;
    private volatile String active="";

    private static SharedPreferences prefs(Context c) {return c.getSharedPreferences("library_copy",MODE_PRIVATE);}
    static boolean busy(Context c) {return "copying".equals(prefs(c).getString("state",""));}
    static boolean uses(Context c,String id) {return busy(c) && id.equals(prefs(c).getString("id",""));}

    static void describe(Context c,String id,JSONObject result) throws Exception {
        SharedPreferences p=prefs(c);
        if (!id.equals(p.getString("id",""))) return;
        result.put("copyState",p.getString("state","")).put("copyPercent",p.getInt("percent",0))
                .put("copyMessage",p.getString("message",""));
    }

    static void start(Context c,String id,Uri tree,int grants) throws IOException {
        synchronized (LOCK) {
            if (busy(c)) throw new IOException("已有文件正在另存，请等待完成。");
            if (ReplayDownloads.video(c,id)==null) throw new IOException("录像尚未完整下载。");
            String token=UUID.randomUUID().toString();
            SharedPreferences p=prefs(c);
            int acquired=grants;
            for (android.content.UriPermission permission:c.getContentResolver().getPersistedUriPermissions()) {
                if (!tree.equals(permission.getUri())) continue;
                if (permission.isReadPermission()) acquired&=~Intent.FLAG_GRANT_READ_URI_PERMISSION;
                if (permission.isWritePermission()) acquired&=~Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            }
            try { if(acquired!=0)c.getContentResolver().takePersistableUriPermission(tree,acquired); }
            catch(SecurityException sessionOnly){acquired=0;}
            if (!p.edit().clear().putString("token",token).putString("id",id).putString("tree",tree.toString())
                    .putInt("grants",acquired).putString("state","copying").putString("created","[]").commit()) {
                releaseGrant(c,tree,acquired);
                throw new IOException("无法记录另存任务。");
            }
            Intent intent=new Intent(c,ReplayDownloadCopy.class).putExtra("token",token);
            try {
                startAt=SystemClock.elapsedRealtime();
                if (Build.VERSION.SDK_INT>=26) c.startForegroundService(intent); else c.startService(intent);
            } catch (RuntimeException error) {
                releaseGrant(c,tree,acquired);
                p.edit().putString("state","error").putString("message","请返回应用后重新另存。").commit();
                throw new IOException("请返回应用后重新另存。",error);
            }
        }
    }

    private static void releaseGrant(Context c,Uri tree,int grants) {
        try { if(grants!=0)c.getContentResolver().releasePersistableUriPermission(tree,grants); }
        catch(SecurityException ignored){ }
    }

    static void recover(Context c) {
        synchronized(LOCK) {
            if(!busy(c) || running || SystemClock.elapsedRealtime()-startAt<8000)return;
            startAt=SystemClock.elapsedRealtime();
            Intent intent=new Intent(c,ReplayDownloadCopy.class).putExtra("token",prefs(c).getString("token",""));
            try {if(Build.VERSION.SDK_INT>=26)c.startForegroundService(intent);else c.startService(intent);}
            catch(IllegalStateException | SecurityException background){/* Recheck when the library is next visible. */}
        }
    }

    static void cancel(Context c) {
        if (!busy(c)) return;
        prefs(c).edit().putBoolean("cancelled",true).apply();
        Intent intent=new Intent(c,ReplayDownloadCopy.class).setAction(CANCEL)
                .putExtra("token",prefs(c).getString("token",""));
        if (Build.VERSION.SDK_INT>=26) c.startForegroundService(intent); else c.startService(intent);
    }

    @Override public void onCreate() {
        super.onCreate();
        ReplayLocale.init(this);
        running=true;
        if (Build.VERSION.SDK_INT>=26) {
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,ReplayLocale.text("另存已下载的录像"),NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        Notification note=notice(prefs(this).getInt("percent",0));
        if (Build.VERSION.SDK_INT>=29) startForeground(NOTICE,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTICE,note);
        SharedPreferences p=prefs(this);
        String requested=intent==null ? "" : intent.getStringExtra("token");
        if (!busy(this) || requested==null || !requested.equals(p.getString("token",""))) {
            if (active.isEmpty()) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (CANCEL.equals(intent.getAction())) {cancelled=true; p.edit().putBoolean("cancelled",true).apply();}
        if (!requested.equals(active)) {
            active=requested;
            cancelled=p.getBoolean("cancelled",false);
            worker.execute(() -> copy(p,requested));
        }
        return START_REDELIVER_INTENT;
    }

    private void copy(SharedPreferences p,String token) {
        JSONArray created=new JSONArray();
        String state="error",message;
        try {
            created=new JSONArray(p.getString("created","[]"));
            if (!clean(created,p)) throw new IOException("上次另存中断，目标目录中的临时文件未能清理。");
            checkCancelled(p);
            Uri tree=Uri.parse(p.getString("tree",""));
            String id=p.getString("id","");
            ReplaySaveLocation.Media video=ReplayDownloads.video(this,id);
            if (video==null) throw new IOException("已下载的原片不可用。");
            File dir=ReplayDownloads.directory(this,id);
            JSONObject job=ReplayDownloads.require(dir);
            List<File> sources=new ArrayList<>(); List<String> extensions=new ArrayList<>();
            String videoExtension=ReplayDownloads.videoFormat(job).extension;
            extensions.add(videoExtension);
            addSidecar(dir,ReplayDownloads.EVENTS,sources,extensions);
            addSidecar(dir,ReplayDownloads.CUES,sources,extensions);
            String name=job.optString("name","录播.mp4");
            int dot=name.lastIndexOf('.');
            String base=safeStem(dot>0 ? name.substring(0,dot) : name);
            Set<String> names=new HashSet<>(), oldIds=new HashSet<>();
            String folder=DocumentsContract.getTreeDocumentId(tree);
            Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,folder);
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder);
            ContentResolver resolver=getContentResolver();
            String[] columns={DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_DOCUMENT_ID};
            try(Cursor cursor=resolver.query(children,columns,null,null,null)) {
                if (cursor==null) throw new IOException("无法检查目标文件夹中已有的文件。");
                while(cursor.moveToNext()) {
                    names.add(cursor.getString(0).toLowerCase(Locale.ROOT));oldIds.add(cursor.getString(1));
                }
            }
            String stem=availableStem(base,names);
            long done=0,lastUpdate=0; int lastPercent=-1;
            long videoSize=video.length();
            long total=videoSize;
            for(File f:sources) total+=f.length();
            byte[] buffer=new byte[256*1024];
            for(int i=0;i<extensions.size();i++) {
                checkCancelled(p);
                String ext=extensions.get(i), display=stem+ext;
                Uri result=DocumentsContract.createDocument(resolver,parent,mime(ext),display);
                if (result==null || oldIds.contains(DocumentsContract.getDocumentId(result)))
                    throw new IOException("目标文件夹未能创建新文件，已停止另存。");
                oldIds.add(DocumentsContract.getDocumentId(result));
                created.put(result.toString());
                if(!p.edit().putString("created",created.toString()).commit()) throw new IOException("无法记录新建文件。");
                try(Cursor cursor=resolver.query(result,new String[]{columns[0]},null,null,null)) {
                    if(cursor==null || !cursor.moveToFirst() || !display.equals(cursor.getString(0)))
                        throw new IOException("目标文件夹更改了文件名，请选择支持该名称的文件夹后重试。");
                }
                File sidecar=i==0 ? null : sources.get(i-1); long copied=0;
                long expected=i==0 ? videoSize : sidecar.length();
                try(InputStream in=i==0 ? video.input(0) : new FileInputStream(sidecar);
                    OutputStream out=resolver.openOutputStream(result,"w")) {
                    if(out==null) throw new IOException("目标目录无法写入。");
                    for(int n;(n=in.read(buffer))>=0;) {
                        checkCancelled(p);
                        if(n==0) continue;
                        out.write(buffer,0,n); copied+=n; done+=n;
                        int percent=(int)Math.min(99,done*100d/Math.max(1,total));
                        long now=SystemClock.elapsedRealtime();
                        if(percent!=lastPercent && now-lastUpdate>=750) {
                            lastUpdate=now; lastPercent=percent;
                            p.edit().putInt("percent",percent).apply();
                            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(NOTICE,notice(percent));
                        }
                    }
                }
                if(copied!=expected) throw new IOException("复制未完成，请检查目标剩余空间。");
            }
            checkCancelled(p);
            state="done"; message="已另存 "+extensions.size()+" 个文件："+stem+videoExtension;
        } catch(Exception failure) {
            boolean removed=clean(created,p);
            message=cancelled || p.getBoolean("cancelled",false) ? "已取消另存。" : failure.getMessage();
            if(message==null || !message.matches(".*[\\u3400-\\u9fff].*"))
                message="另存失败，请检查目录权限、可用空间或重新选择文件夹。";
            if(!removed) message+=" 部分本次创建的文件无法清理，请查看所选目录。";
        }
        synchronized(LOCK) {
            if(token.equals(p.getString("token",""))) {
                releaseGrant(this,Uri.parse(p.getString("tree","")),p.getInt("grants",0));
                p.edit().putString("state",state).putString("message",message)
                        .putInt("percent","done".equals(state)?100:0).remove("created").remove("tree").remove("grants").commit();
                ReplayDownloads.changed();
            }
        }
        new android.os.Handler(getMainLooper()).post(() -> {
            if (token.equals(active) && token.equals(p.getString("token",""))) {
                active="";cancelled=false;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
            }
        });
    }

    private boolean clean(JSONArray created,SharedPreferences p) {
        boolean ok=true;
        for(int i=created.length()-1;i>=0;i--) {
            Uri uri=Uri.parse(created.optString(i));
            try {
                if(DocumentsContract.deleteDocument(getContentResolver(),uri)) created.remove(i);
                else ok=false;
            } catch(java.io.FileNotFoundException gone) {created.remove(i);}
            catch(Exception failure){ok=false;}
        }
        p.edit().putString("created",created.toString()).commit();return ok;
    }

    private void checkCancelled(SharedPreferences p) throws IOException {
        if(cancelled || p.getBoolean("cancelled",false) || Thread.currentThread().isInterrupted())
            throw new IOException("已取消另存。");
    }

    static String availableStem(String base,Set<String> names) {
        String[] extensions={".mp4",".flv",".fmp4",".ts",".jsonl",".xml",".vtt",".srt"};
        for(int number=0;;number++) {
            String stem=number==0 ? base : base+" ("+number+")";
            boolean exists=false;
            for(String extension:extensions) if(names.contains((stem+extension).toLowerCase(Locale.ROOT))) {exists=true;break;}
            if(!exists)return stem;
        }
    }

    static String safeStem(String name) {
        String clean=name.replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]","_").trim();
        while(clean.endsWith(".")) clean=clean.substring(0,clean.length()-1);
        while(clean.getBytes(StandardCharsets.UTF_8).length>235)
            clean=clean.substring(0,clean.offsetByCodePoints(clean.length(),-1));
        return clean.isEmpty() ? "录播" : clean;
    }

    static void addSidecar(File dir,String slot,List<File> files,List<String> extensions) throws IOException {
        File f=new File(dir,slot);
        if(!f.isFile() || f.length()==0)return;
        String prefix;
        try(InputStreamReader input=new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8)) {
            char[] chars=new char[1024];
            int n=input.read(chars); prefix=n>0 ? new String(chars,0,n).replace("\uFEFF","").trim() : "";
        }
        boolean events=ReplayDownloads.EVENTS.equals(slot);
        files.add(f);
        extensions.add(events ? (prefix.startsWith("<") ? ".xml" : ".jsonl") :
                (prefix.startsWith("WEBVTT") ? ".vtt" : ".srt"));
    }

    private static String mime(String extension) {
        ReplayRecordingFormat format=ReplayRecordingFormat.of("video"+extension);
        if(format!=null)return format.documentMime();
        if(".xml".equals(extension))return "application/xml";
        if(".vtt".equals(extension))return "text/vtt";
        return "application/octet-stream";
    }

    private Notification notice(int progress) {
        Notification.Builder builder=Build.VERSION.SDK_INT>=26 ? new Notification.Builder(this,CHANNEL) : new Notification.Builder(this);
        Intent open=new Intent(this,MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Intent cancel=new Intent(this,ReplayDownloadCopy.class).setAction(CANCEL)
                .putExtra("token",prefs(this).getString("token",""));
        int flags=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        return builder.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(ReplayLocale.text("另存原片和配套文件"))
                .setContentText(ReplayLocale.format("正在复制到所选文件夹 · {0}%", progress)).setProgress(100,progress,false)
                .setContentIntent(PendingIntent.getActivity(this,NOTICE,open,flags))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,ReplayLocale.text("取消另存"),PendingIntent.getService(this,NOTICE,cancel,flags))
                .setOnlyAlertOnce(true).setOngoing(true).build();
    }

    @Override public void onTimeout(int startId,int fgsType) {cancelled=true;stopSelf(startId);}
    @Override public void onDestroy() {running=false;cancelled=true;worker.shutdownNow();super.onDestroy();}
    @Override public IBinder onBind(Intent intent) {return null;}
}
