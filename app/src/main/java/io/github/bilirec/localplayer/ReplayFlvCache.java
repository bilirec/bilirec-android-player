package io.github.bilirec.localplayer;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.UUID;

/** A seekable, losslessly repackaged source shared by the player and active export worker. */
final class ReplayFlvCache {
    interface Progress { void update(long bytes, long total) throws IOException; }
    private static final Object BUILD = new Object();
    private static final HashMap<String, Entry> active = new HashMap<>();
    private static final HashSet<String> preparing = new HashSet<>();
    private static final long RESERVE = 16L * 1024 * 1024;
    private static boolean initialized;

    private static final class Entry {
        final File file;
        final String key;
        final String sourceFingerprint;
        int users;
        Entry(String key, File file,String sourceFingerprint) { this.key=key; this.file=file; this.sourceFingerprint=sourceFingerprint; }
    }
    static final class Lease implements AutoCloseable {
        final File file;
        final String sourceFingerprint;
        private Entry owner;
        private Lease(Entry entry) { owner=entry; file=entry.file; sourceFingerprint=entry.sourceFingerprint; entry.users++; }
        @Override public void close() {
            synchronized (BUILD) {
                Entry entry=owner;
                if (entry==null) return;
                owner=null;
                if (--entry.users>0) return;
                if (active.get(entry.key)==entry) active.remove(entry.key);
            }
            file.delete();
        }
    }

    static boolean isFlvName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".flv");
    }

    static boolean hasHeader(Context context, Uri source) throws IOException {
        try (InputStream stream=context.getContentResolver().openInputStream(source)) {
            if (stream==null) throw new IOException("无法读取录像文件");
            return stream.read()=='F' && stream.read()=='L' && stream.read()=='V' && stream.read()==1;
        }
    }

    static ReplayRecordingFormat exportFormat(Context context, Uri source, String name) throws IOException {
        ReplayRecordingFormat named = ReplayRecordingFormat.of(name);
        if (named != null && named != ReplayRecordingFormat.MP4) return named;
        try (AssetFileDescriptor descriptor = context.getContentResolver().openAssetFileDescriptor(source, "r")) {
            if (descriptor == null) throw new IOException("无法读取录像文件");
            try (FileInputStream stream = descriptor.createInputStream()) {
                if (new DataInputStream(stream).readInt() == 0x464c5601) return ReplayRecordingFormat.FLV;
                long length = descriptor.getLength();
                if (length >= 8) {
                    try {
                        if (!ReplayMp4AudioIndex.isFragmented(ReplayMp4AudioIndex.local(
                                stream.getChannel(), descriptor.getStartOffset(), length))) {
                            return ReplayRecordingFormat.MP4;
                        }
                    } catch (IOException unreadableIndex) {
                        if (Thread.currentThread().isInterrupted()) throw unreadableIndex;
                    }
                }
                // The native container reader also supports sequential SAF descriptors.
                return ReplayRecordingFormat.FMP4;
            }
        }
    }

    private static File directory(Context context) { return new File(context.getCacheDir(),"replay-flv"); }

    static void cleanInterrupted(Context context) {
        synchronized (BUILD) {
            if (initialized) return;
            File[] files=directory(context).listFiles();
            if (files!=null) for (File file:files) if (file.isFile()) file.delete();
            initialized=true;
        }
    }

    static Lease acquire(Context context, Uri source, Progress progress) throws IOException {
        return acquire(context, source, true, progress);
    }

    static Lease acquire(Context context, Uri source, boolean flv, Progress progress) throws IOException {
        String key,sourceFingerprint=null;
        try {
            sourceFingerprint=ExportService.sourceFingerprint(context.getContentResolver(),source);
            key=source.toString()+"|"+flv+"|"+sourceFingerprint;
        }
        catch (Exception sequentialOnly) { key=UUID.randomUUID().toString(); }
        cleanInterrupted(context);
        while (true) {
            progress.update(0,-1);
            synchronized (BUILD) {
                Entry existing=active.get(key);
                if (existing!=null && existing.file.isFile()) return new Lease(existing);
                if (preparing.add(key)) break;
                try { BUILD.wait(200); }
                catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    throw new IOException("已取消准备",cancelled);
                }
            }
        }
        try {
            File dir=directory(context);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法创建录像播放缓存");
            File out=File.createTempFile("local-", ".mp4", dir);
            boolean complete=false;
            try (AssetFileDescriptor input=context.getContentResolver().openAssetFileDescriptor(source,"r")) {
                if (input==null) throw new IOException("无法读取录像文件");
                long total=input.getLength();
                if (dir.getUsableSpace()-RESERVE < Math.max(total,0)) throw new IOException("可用空间不足，准备录像需要大约一份原片大小的临时空间");
                progress.update(0,total);
                final long[] lastCheck={0};
                ReplayFlvRemux.Progress report=bytes -> {
                    if (bytes-lastCheck[0] >= 4L*1024*1024) {
                        if (dir.getUsableSpace()<RESERVE) throw new IOException("剩余空间不足，未能完成录像转封装");
                        lastCheck[0]=bytes;
                    }
                    progress.update(bytes,total);
                };
                if (flv) {
                    try (InputStream stream=input.createInputStream()) { ReplayFlvRemux.convert(stream,out,report); }
                    catch (ReplayFlvRemux.RequiresNativeDemux extended) {
                        lastCheck[0]=0;
                        progress.update(0,total);
                        try (AssetFileDescriptor fresh=context.getContentResolver().openAssetFileDescriptor(source,"r")) {
                            if (fresh==null) throw new IOException("无法读取录像文件");
                            ReplayContainerRemux.convert(fresh,out,report);
                        }
                    }
                } else ReplayContainerRemux.convert(input,out,report);
                progress.update(total,total);
                Entry entry=new Entry(key,out,sourceFingerprint);
                synchronized (BUILD) {
                    active.put(key,entry);
                    complete=true;
                    return new Lease(entry);
                }
            } finally { if (!complete) out.delete(); }
        } finally {
            synchronized (BUILD) { preparing.remove(key); BUILD.notifyAll(); }
        }
    }
    private ReplayFlvCache() {}
}
