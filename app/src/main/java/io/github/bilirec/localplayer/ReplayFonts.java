package io.github.bilirec.localplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ReplayFonts {
    private static final Pattern ID=Pattern.compile("[a-f0-9]{64}");
    private final Context context;
    private final File folder;
    private final SharedPreferences names;

    ReplayFonts(Context context) {
        this.context=context.getApplicationContext();
        folder=new File(this.context.getFilesDir(),"imported-fonts");
        names=this.context.getSharedPreferences("imported-font-names",Context.MODE_PRIVATE);
    }

    JSONArray list() {
        Map<String,?> entries=names.getAll();
        ArrayList<String> ids=new ArrayList<>(entries.keySet());
        Collections.sort(ids,(a,b)->String.valueOf(entries.get(a)).compareToIgnoreCase(String.valueOf(entries.get(b))));
        JSONArray result=new JSONArray();
        for (String id:ids) {
            if (file(id)==null) continue;
            try {result.put(new JSONObject().put("id",id).put("name",entries.get(id)));}
            catch (JSONException ignored) {}
        }
        return result;
    }

    private File file(String id) {
        if (!ID.matcher(id).matches()) return null;
        File ttf=new File(folder,id+".ttf");
        if (ttf.isFile()) return ttf;
        File otf=new File(folder,id+".otf");
        return otf.isFile() ? otf : null;
    }

    private String displayName(Uri uri) {
        try (Cursor c=context.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if (c!=null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (RuntimeException ignored) {}
        String fallback=uri.getLastPathSegment();
        return fallback==null ? "自定义字体" : new File(fallback).getName();
    }

    // Inspect the actual sfnt container. Document providers sometimes label valid fonts as BIN.
    private static String extension(File file) throws IOException {
        try (RandomAccessFile in=new RandomAccessFile(file,"r")) {
            long length=in.length();
            if (length<12) throw invalidFont();
            int signature=in.readInt(), tables=in.readUnsignedShort();
            boolean otf=signature==0x4f54544f;
            if ((!otf && signature!=0x00010000 && signature!=0x74727565)
                    || tables==0 || 12L+16L*tables>length) throw invalidFont();
            boolean cmap=false,head=false,outlines=false;
            in.seek(12);
            for (int i=0;i<tables;i++) {
                int tag=in.readInt();
                in.readInt();
                long offset=in.readInt()&0xffffffffL, bytes=in.readInt()&0xffffffffL;
                if (offset+bytes>length) throw invalidFont();
                if (bytes==0) continue;
                if (tag==0x636d6170) cmap=true;
                if (tag==0x68656164) head=true;
                if (tag==0x676c7966 || tag==0x43464620 || tag==0x43464632
                        || tag==0x43424454 || tag==0x73626978) outlines=true;
            }
            if (!cmap || !head || !outlines) throw invalidFont();
            return otf ? ".otf" : ".ttf";
        }
    }

    private static IOException invalidFont() {return new IOException("请选择有效的单字体 TTF 或 OTF 文件");}

    private static Typeface open(File path) {
        if (Build.VERSION.SDK_INT>=26) return new Typeface.Builder(path).build();
        return Typeface.createFromFile(path);
    }

    String importDocument(Uri uri) throws IOException {
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) throw new IOException("无法创建字体目录");
        File part=File.createTempFile("import-",".tmp",folder);
        try {
            MessageDigest sha;
            try {sha=MessageDigest.getInstance("SHA-256");}
            catch (NoSuchAlgorithmException unavailable) {throw new AssertionError(unavailable);}
            try (InputStream in=context.getContentResolver().openInputStream(uri); FileOutputStream out=new FileOutputStream(part)) {
                if (in==null) throw new IOException("无法打开选择的字体文件");
                byte[] block=new byte[65536];
                for (int size;(size=in.read(block))!=-1;) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("导入已中断");
                    out.write(block,0,size);
                    sha.update(block,0,size);
                }
            }
            StringBuilder id=new StringBuilder(64);
            for (byte b:sha.digest()) id.append(Character.forDigit((b & 255) >>> 4,16)).append(Character.forDigit(b & 15,16));
            String key=id.toString(), ext=extension(part);
            File target=new File(folder,key+ext);
            if (!target.isFile()) {
                try {if (open(part)==null) throw invalidFont();}
                catch (RuntimeException unreadable) {throw invalidFont();}
                if (!part.renameTo(target) && !target.isFile()) throw new IOException("无法保存字体文件");
            }
            names.edit().putString(key,displayName(uri)).apply();
            return key;
        } finally {if (part.exists()) part.delete();}
    }

    WebResourceResponse response(Uri uri) {
        String path=uri.getPath();
        if (!"https".equals(uri.getScheme()) || !"replay-assets.invalid".equals(uri.getHost())
                || path==null || !path.startsWith("/fonts/")) return null;
        File chosen=file(path.substring(7));
        Map<String,String> headers=Collections.singletonMap("Access-Control-Allow-Origin","*");
        if (chosen!=null) try {
            return new WebResourceResponse(chosen.getName().endsWith(".otf") ? "font/otf" : "font/ttf",
                    null,200,"OK",headers,new FileInputStream(chosen));
        } catch (IOException ignored) {}
        return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",headers,new ByteArrayInputStream(new byte[0]));
    }

    private Typeface family(String id,Typeface fallback) {
        if ("inherit".equals(id)) return fallback;
        if ("serif".equals(id)) return Typeface.SERIF;
        if ("monospace".equals(id)) return Typeface.MONOSPACE;
        File font=file(id);
        if (font!=null) try {
            Typeface face=open(font);
            if (face!=null) return face;
        } catch (RuntimeException ignored) {}
        return "system".equals(id) ? Typeface.SANS_SERIF : fallback;
    }

    // A job carries immutable font IDs. Resolve them once, across all its independently encoded segments.
    static final class Faces {
        final Typeface global, scBody, chat, subtitle;
        Faces(Typeface global,Typeface chat,Typeface subtitle) {
            this.global=Typeface.create(global,Typeface.BOLD);
            scBody=global==Typeface.SANS_SERIF ? Typeface.create("sans-serif-medium",Typeface.NORMAL) : global;
            this.chat=Typeface.create(chat,Typeface.BOLD);
            this.subtitle=Typeface.create(subtitle,Typeface.BOLD);
        }
    }

    static final Faces SYSTEM=new Faces(Typeface.SANS_SERIF,Typeface.SANS_SERIF,Typeface.SANS_SERIF);

    Faces faces(JSONObject options) {
        if (options.optInt("engineVersion")<15) return SYSTEM;
        String globalId=options.optString("globalFont","system");
        Typeface global=family(globalId,Typeface.SANS_SERIF);
        String chatId=options.optString("chatFont","inherit"), subtitleId=options.optString("subtitleFont","inherit");
        Typeface chat=chatId.equals(globalId) ? global : family(chatId,global);
        Typeface subtitle=subtitleId.equals(chatId) ? chat : subtitleId.equals(globalId) ? global : family(subtitleId,global);
        return new Faces(global,chat,subtitle);
    }
}
