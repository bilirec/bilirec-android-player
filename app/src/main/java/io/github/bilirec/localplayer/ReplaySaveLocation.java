package io.github.bilirec.localplayer;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class ReplaySaveLocation {
    static final String DOWNLOAD = "downloads";
    static final String EXPORT = "exports";
    static final int PERMISSION = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final String KEY = "outputTree";

    private ReplaySaveLocation() {}

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("replay-output-location",Context.MODE_PRIVATE);
    }

    static void set(Context context,String kind,Uri tree) throws IOException {
        if (!DOWNLOAD.equals(kind) && !EXPORT.equals(kind)) throw new IOException("无法识别保存类型");
        if (tree != null) {
            if (!"content".equals(tree.getScheme()) || !DocumentsContract.isTreeUri(tree))
                throw new IOException("请选择文件夹");
            ExportJobs.ensureGrant(context.getContentResolver(),tree,PERMISSION);
            Uri folder=folderDocument(tree);
            try (Cursor row=context.getContentResolver().query(folder,
                    new String[]{DocumentsContract.Document.COLUMN_FLAGS},null,null,null)) {
                if (row==null || !row.moveToFirst() || (row.getInt(0)&DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE)==0)
                    throw new IOException("这个文件夹不允许创建文件，请选择手机存储或 SD 卡上的可写文件夹");
            } catch (RuntimeException denied) {throw new IOException("无法访问所选文件夹",denied);}
        }
        if (!settings(context).edit().putString(kind,tree==null?"":tree.toString()).commit())
            throw new IOException("无法保存文件夹设置");
    }

    static JSONObject describe(Context context) throws JSONException {
        JSONObject rows=new JSONObject();
        for (String kind:new String[]{DOWNLOAD,EXPORT}) {
            String selected=settings(context).getString(kind,"");
            String label=selected.isEmpty() ? defaultLabel(context,kind) : label(context,Uri.parse(selected));
            rows.put(kind,new JSONObject().put("custom",!selected.isEmpty()).put("label",label));
        }
        return rows;
    }

    static String defaultLabel(Context context,String kind) {
        return "Android/data/"+context.getPackageName()+"/files/"+kind;
    }

    static String label(Context context, Uri tree) {
        String name="";
        try (Cursor c=context.getContentResolver().query(folderDocument(tree),
                new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(c!=null && c.moveToFirst() && !c.isNull(0)) name=c.getString(0);
        } catch (RuntimeException ignored) {}
        return name.isEmpty() ? "自选文件夹" : name;
    }

    static void snapshot(Context context,JSONObject job,String kind) throws JSONException {
        String tree=settings(context).getString(kind,"");
        job.put(KEY,tree);
        job.put("outputLocation",tree.isEmpty() ? defaultLabel(context,kind) : label(context,Uri.parse(tree)));
    }

    static boolean custom(JSONObject job) {return !job.optString(KEY).isEmpty();}
    static boolean configured(JSONObject job) {return job.has(KEY);}

    private static File externalFile(Context context,String kind,String name) throws IOException {
        File base=context.getExternalFilesDir(kind);
        if(base==null) throw new IOException("Android/data 保存位置不可用，请在设置中选择其他文件夹");
        return new File(base,name);
    }

    private static Uri folderDocument(Uri tree) {
        return DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
    }

    static Media existing(Context context,JSONObject job,String kind,File legacy,String name) throws IOException {
        if(!configured(job))return new Media(context,legacy,null);
        if(!custom(job))return new Media(context,externalFile(context,kind,name),null);
        String saved=job.optString("outputDocument");
        return saved.isEmpty() ? null : new Media(context,null,Uri.parse(saved));
    }

    // The caller checkpoints the returned URI before writing to it. This is the only copy in the selected tree.
    static Media create(Context context,JSONObject job,String kind,File legacy,String name,String mime) throws IOException {
        Media existing=existing(context,job,kind,legacy,name);
        if(existing!=null && (existing.document==null || existing.length()>=0)) return existing;
        Uri tree=Uri.parse(job.optString(KEY));
        Uri uri;
        try {uri=DocumentsContract.createDocument(context.getContentResolver(),folderDocument(tree),mime,name);}
        catch(RuntimeException e){throw new IOException("无法在所选目录创建文件，请检查目录权限",e);}
        if(uri==null)throw new IOException("所选目录未能创建文件，请检查权限与存储空间");
        return new Media(context,null,uri);
    }

    static String name(String title,String id,String extension) {
        int dot=title.lastIndexOf('.');
        String stem=ReplayDownloadCopy.safeStem(dot>0 ? title.substring(0,dot) : title);
        while(stem.getBytes(StandardCharsets.UTF_8).length>208)
            stem=stem.substring(0,stem.offsetByCodePoints(stem.length(),-1));
        return stem+" ["+id.substring(0,12)+"]"+extension;
    }

    static final class Media {
        private final Context context;
        final File file;
        final Uri document;

        Media(Context context,File file,Uri document) {
            this.context=context;
            this.file=file;
            this.document=document;
        }

        long length() throws IOException {
            if (file!=null) return file.isFile() ? file.length() : -1;
            try (ParcelFileDescriptor fd=open("r")) {
                long size=fd.getStatSize();
                if(size<0)throw new IOException("所选目录无法提供可定位文件，请选择手机存储或 SD 卡上的文件夹");
                return size;
            } catch (FileNotFoundException gone) {return -1;}
        }

        ParcelFileDescriptor open(String mode) throws IOException {
            if (file!=null) return ParcelFileDescriptor.open(file,ParcelFileDescriptor.parseMode(mode));
            try {
                ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(document,mode);
                if(fd==null)throw new IOException("无法打开所选目录中的文件");
                return fd;
            } catch (SecurityException e) {throw new IOException("无法访问已保存文件，请在设置中重新授予目录权限",e);}
        }

        InputStream input(long offset) throws IOException {
            ParcelFileDescriptor fd=open("r");
            try {
                seek(fd.getFileDescriptor(),offset);
                return new ParcelFileDescriptor.AutoCloseInputStream(fd);
            } catch(IOException e) {fd.close();throw e;}
        }

        void extract(MediaExtractor extractor) throws IOException {
            try(ParcelFileDescriptor descriptor=open("r")){extractor.setDataSource(descriptor.getFileDescriptor());}
        }

        void delete() throws IOException {
            if(file!=null) {
                if(file.exists()&&!file.delete())throw new IOException("无法删除原录像文件");
            } else if(length()>=0) {
                try {
                    if(!DocumentsContract.deleteDocument(context.getContentResolver(),document))
                        throw new IOException("无法删除所选目录中的文件");
                } catch(RuntimeException error){throw new IOException("无法删除所选目录中的文件",error);}
            }
        }
    }

    static void seek(FileDescriptor fd,long offset) throws IOException {
        try{Os.lseek(fd,offset,OsConstants.SEEK_SET);}
        catch(ErrnoException e){throw new IOException("所选目录不支持随机定位，请选择手机存储或 SD 卡上的文件夹",e);}
    }

    static void truncate(FileDescriptor fd,long offset) throws IOException {
        try{Os.ftruncate(fd,offset);}
        catch(ErrnoException e){throw new IOException("所选目录不支持断点写入，请选择手机存储或 SD 卡上的文件夹",e);}
        seek(fd,offset);
    }
}
