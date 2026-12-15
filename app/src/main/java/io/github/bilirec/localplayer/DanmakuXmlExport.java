package io.github.bilirec.localplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.AtomicFile;
import android.webkit.WebView;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Drives the system file pickers while all disk I/O runs off the main thread. */
final class DanmakuXmlExport {
    private static final int PICK_INPUT = 0x125;
    private static final int PICK_OUTPUT = 0x126;
    private static final String STATE_FILE = "danmaku_xml_stage";
    private static final String STATE_EXPORTED = "danmaku_xml_exported";
    private static final String STATE_SKIPPED = "danmaku_xml_skipped";
    private static final String STATE_SOURCE = "danmaku_xml_source";
    private static final String STATE_DOWNLOAD = "danmaku_xml_download";
    private static final String PREFIX = "danmaku-export-";
    private static final String SUFFIX = ".xml.tmp";
    private static final long STAGING_EXPIRY_MS = 24L * 60 * 60 * 1000;
    private final Activity activity;
    private final WebView web;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, Uri> selectedFiles = new HashMap<>();
    private AlertDialog sourceDialog;
    private Uri pendingSource;
    private boolean pendingDownload;
    private File pending;
    private long exported;
    private long skipped;
    private boolean preserve;
    private boolean busy;
    private boolean closed;
    private boolean pageReady;
    private String deferredStatus;

    DanmakuXmlExport(Activity activity, WebView web, Bundle state) {
        this.activity = activity;
        this.web = web;
        if (state == null) return;
        String source = state.getString(STATE_SOURCE);
        if (source != null) {
            pendingSource = Uri.parse(source);
            pendingDownload = state.getBoolean(STATE_DOWNLOAD);
            busy = true;
        }
        String name = state.getString(STATE_FILE, "");
        if (isStageName(name)) {
            File saved = new File(activity.getCacheDir(), name);
            if (saved.isFile()) {
                pending = saved;
                exported = state.getLong(STATE_EXPORTED);
                skipped = state.getLong(STATE_SKIPPED);
                busy = true;
            }
        }
    }

    synchronized String remember(Uri file) {
        if (file == null || !"content".equals(file.getScheme())) return "";
        String token = UUID.randomUUID().toString();
        selectedFiles.put(token, file);
        return token;
    }

    private synchronized Uri selectedFile(String token) {
        return selectedFiles.get(token);
    }

    void start(String kind, String token, String name, boolean dark) {
        if (closed || busy || activity.isFinishing() || sourceDialog != null) return;
        boolean download = "download".equals(kind);
        if ("local".equals(kind) || download) {
            Uri source = download ? Uri.parse(token == null ? "" : token) : selectedFile(token);
            if (source == null || (download && !ReplayDownloads.AUTHORITY.equals(source.getAuthority()))) {
                status("source", 0, 0);
                return;
            }
            pendingSource = source;
            pendingDownload = download;
            busy = true;
            chooseDestination(xmlName(name));
            return;
        }
        String detail = "xml".equals(kind)
                ? "当前弹幕已经是 XML 格式。要转换其他弹幕，请选择对应的 JSONL 文件。"
                : "当前没有可导出的 JSONL。先选择一个 JSONL 文件，再选择 XML 的保存位置。";
        sourceDialog = new AlertDialog.Builder(activity, dark ? R.style.FolderPickerDark : R.style.FolderPickerLight)
                .setTitle(ReplayLocale.text("导出弹幕 XML"))
                .setMessage(ReplayLocale.text(detail))
                .setPositiveButton(ReplayLocale.text("选择 JSONL 文件"), (dialog, which) -> chooseInput())
                .setNegativeButton(ReplayLocale.text("取消"), null)
                .create();
        sourceDialog.setOnDismissListener(dialog -> sourceDialog = null);
        sourceDialog.show();
    }

    private void chooseInput() {
        Intent choose = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // Android can report a .jsonl sidecar as generic binary.
        try {
            activity.startActivityForResult(choose, PICK_INPUT);
            busy = true;
        } catch (RuntimeException unavailable) {
            status("picker", 0, 0);
        }
    }

    boolean onActivityResult(int request, int result, Intent data) {
        if (request != PICK_INPUT && request != PICK_OUTPUT) return false;
        Uri uri = result == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (request == PICK_INPUT) {
            busy = uri != null;
            if (uri != null) {
                status("working", 0, 0);
                worker.execute(() -> stage(uri, false, null));
            }
        } else {
            File stage = pending;
            Uri source = pendingSource;
            boolean download = pendingDownload;
            pendingSource = null;
            pendingDownload = false;
            pending = null;
            preserve = false;
            if (uri != null && source != null && !uri.equals(source)) {
                status("working", 0, 0);
                worker.execute(() -> stage(source, download, uri));
            } else if (uri != null && stage != null) {
                long count = exported;
                long ignored = skipped;
                status("saving", 0, 0);
                worker.execute(() -> save(stage, uri, count, ignored));
            } else {
                if (stage != null) stage.delete();
                busy = false;
                status(uri == null ? "idle" : "error", 0, 0);
            }
        }
        return true;
    }

    void saveState(Bundle state) {
        if (pendingSource != null) {
            state.putString(STATE_SOURCE, pendingSource.toString());
            state.putBoolean(STATE_DOWNLOAD, pendingDownload);
        }
        if (pending == null) return;
        preserve = true;
        state.putString(STATE_FILE, pending.getName());
        state.putLong(STATE_EXPORTED, exported);
        state.putLong(STATE_SKIPPED, skipped);
    }

    void close() {
        closed = true;
        if (sourceDialog != null) sourceDialog.dismiss();
        if (!preserve && pending != null) pending.delete();
        worker.shutdown();
    }

    private InputStream openInput(Uri source, boolean download) throws IOException {
        if (download) {
            if (ReplayDownloads.jobForUri(activity, source) == null) throw new IOException("Download unavailable");
            File directory = ReplayDownloads.directory(activity, source.getPathSegments().get(0));
            return new AtomicFile(new File(directory, ReplayDownloads.EVENTS)).openRead();
        }
        InputStream input = activity.getContentResolver().openInputStream(source);
        if (input == null) throw new IOException("No source");
        return input;
    }

    private void stage(Uri source, boolean download, Uri destination) {
        File directory = activity.getCacheDir();
        File[] stale = directory.listFiles(file -> isStageName(file.getName()));
        long expiry = System.currentTimeMillis() - STAGING_EXPIRY_MS;
        if (stale != null) {
            for (File file : stale) {
                if (file.lastModified() < expiry) file.delete();
            }
        }
        File temporary = null;
        try {
            temporary = File.createTempFile(PREFIX, SUFFIX, directory);
            DanmakuXml.Result counts;
            try (InputStream input = openInput(source, download);
                 BufferedWriter output = new BufferedWriter(new OutputStreamWriter(
                         new FileOutputStream(temporary), StandardCharsets.UTF_8))) {
                counts = DanmakuXml.convert(new InputStreamReader(input, StandardCharsets.UTF_8), output);
            }
            if (counts.events == 0) {
                temporary.delete();
                finished("empty", 0, 0);
                return;
            }
            if (destination != null) {
                save(temporary, destination, counts.events, counts.skipped);
            } else {
                File ready = temporary;
                String suggestedName = exportName(source);
                activity.runOnUiThread(() -> requestDestination(ready, suggestedName, counts));
            }
        } catch (IOException | RuntimeException error) {
            if (temporary != null) temporary.delete();
            finished("error", 0, 0);
        }
    }

    private void requestDestination(File stage, String name, DanmakuXml.Result counts) {
        if (closed || activity.isFinishing()) {
            stage.delete();
            return;
        }
        pending = stage;
        exported = counts.events;
        skipped = counts.skipped;
        chooseDestination(name);
    }

    private void chooseDestination(String name) {
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/xml")
                .putExtra(Intent.EXTRA_TITLE, name);
        try {
            activity.startActivityForResult(save, PICK_OUTPUT);
            status("idle", 0, 0);
        } catch (RuntimeException unavailable) {
            if (pending != null) pending.delete();
            pending = null;
            pendingSource = null;
            pendingDownload = false;
            busy = false;
            status("picker", 0, 0);
        }
    }

    private String exportName(Uri source) {
        String original = "";
        try (Cursor cursor = activity.getContentResolver().query(source,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) original = cursor.getString(0);
        } catch (RuntimeException missingName) {
            // The display name is optional for nonstandard providers.
        }
        return xmlName(original);
    }

    private static String xmlName(String original) {
        if (original == null) original = "";
        int dot = original.lastIndexOf('.');
        if (dot > 0) original = original.substring(0, dot);
        original = original.replace('/', '_').replace('\\', '_').trim();
        return (original.isEmpty() ? "danmaku" : original) + ".xml";
    }

    private void save(File stage, Uri destination, long count, long ignored) {
        ContentResolver resolver = activity.getContentResolver();
        try (InputStream input = new FileInputStream(stage);
             OutputStream output = resolver.openOutputStream(destination, "wt")) {
            if (output == null) throw new IOException("No destination");
            byte[] buffer = new byte[64 * 1024];
            int bytes;
            while ((bytes = input.read(buffer)) >= 0) output.write(buffer, 0, bytes);
        } catch (IOException | RuntimeException error) {
            finished("error", 0, 0);
            return;
        } finally {
            stage.delete();
        }
        finished("saved", count, ignored);
    }

    private void finished(String state, long count, long ignored) {
        activity.runOnUiThread(() -> {
            busy = false;
            status(state, count, ignored);
        });
    }

    private static boolean isStageName(String name) {
        return name.startsWith(PREFIX) && name.endsWith(SUFFIX)
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0;
    }

    private void status(String state, long count, long ignored) {
        if (closed) return;
        String script = "window.onDanmakuXmlExport && onDanmakuXmlExport("
                + org.json.JSONObject.quote(state) + "," + count + "," + ignored + ")";
        if (pageReady) web.evaluateJavascript(script, null);
        else deferredStatus = script;
    }

    void onPageReady() {
        pageReady = true;
        if (deferredStatus != null) {
            web.evaluateJavascript(deferredStatus, null);
            deferredStatus = null;
        }
    }
}
