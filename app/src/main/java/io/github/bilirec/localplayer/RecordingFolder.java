package io.github.bilirec.localplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.widget.ListView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;

/** List by display-name extension because document providers often use octet-stream for sidecars. */
final class RecordingFolder {
    interface Result { void accept(ArrayList<Uri> selected); }

    static final class Entry {
        final Uri uri;
        final String name;
        final String stem;
        final String extension;
        final int kind;
        Entry(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
            int dot = name.lastIndexOf('.');
            stem = (dot < 0 ? name : name.substring(0, dot)).toLowerCase(Locale.ROOT);
            extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
            switch (extension) {
                case "mp4": case "m4v": case "flv": case "ts": case "fmp4": kind = 0; break;
                case "jsonl": case "xml": kind = 1; break;
                case "vtt": case "srt": kind = 2; break;
                default: kind = -1;
            }
        }
        int priority() { return extension.equals("xml") || extension.equals("srt") ? 1 : 0; }
    }

    static ArrayList<Entry> list(ContentResolver resolver, Uri tree) throws IOException {
        ArrayList<Entry> entries = new ArrayList<>();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor cursor = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cursor == null) throw new IOException("无法读取文件夹");
            while (cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("读取已取消");
                if (cursor.isNull(0) || cursor.isNull(1) || Document.MIME_TYPE_DIR.equals(cursor.getString(2))) continue;
                Entry entry = new Entry(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)), cursor.getString(1));
                if (entry.kind >= 0) entries.add(entry);
            }
        }
        entries.sort(Comparator.comparing((Entry entry) -> entry.stem).thenComparingInt(entry -> entry.kind)
                .thenComparingInt(Entry::priority).thenComparing(entry -> entry.name));
        return entries;
    }

    static void choose(Activity activity, boolean dark, ArrayList<Entry> entries, Result result) {
        AlertDialog.Builder dialogBuilder = new AlertDialog.Builder(activity, dark ? R.style.FolderPickerDark : R.style.FolderPickerLight);
        if (entries.isEmpty()) {
            dialogBuilder.setMessage(ReplayLocale.text("这个文件夹里没有可选的录像、弹幕或字幕文件。请选择直接存放录像的子文件夹，或逐个选择文件。"))
                    .setPositiveButton(ReplayLocale.text("知道了"), (dialog, button) -> {}).show();
            result.accept(new ArrayList<>());
            return;
        }
        String[] kinds = {ReplayLocale.text("录像"), ReplayLocale.text("弹幕"), ReplayLocale.text("字幕")};
        String[] labels = new String[entries.size()];
        boolean[] checked = new boolean[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            labels[i] = kinds[entry.kind] + "　" + entry.name;
        }
        AlertDialog picker = dialogBuilder.setTitle(ReplayLocale.text("选录像，自动勾选同名弹幕和字幕"))
                .setMultiChoiceItems(labels, checked, (dialog, index, enabled) -> {
                    AlertDialog box = (AlertDialog)dialog;
                    Entry choice = entries.get(index);
                    checked[index] = enabled;
                    if (enabled) {
                        ListView list = box.getListView();
                        boolean[] matched = new boolean[3];
                        for (int i = 0; i < checked.length; i++) {
                            if (i == index) continue;
                            Entry candidate = entries.get(i);
                            if (choice.kind != 0 && candidate.kind != choice.kind) continue;
                            boolean pair = choice.kind == 0 && candidate.kind > 0 &&
                                    candidate.stem.equals(choice.stem) && !matched[candidate.kind];
                            if (pair) matched[candidate.kind] = true;
                            checked[i] = pair;
                            list.setItemChecked(i, pair);
                        }
                    }
                    box.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(hasSelection(checked));
                })
                .setNegativeButton(ReplayLocale.text("取消"), (dialog, button) -> result.accept(new ArrayList<>()))
                .setPositiveButton(ReplayLocale.text("载入所选文件"), (dialog, button) -> {
                    ArrayList<Uri> chosen = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) chosen.add(entries.get(i).uri);
                    result.accept(chosen);
                })
                .setOnCancelListener(dialog -> result.accept(new ArrayList<>()))
                .create();
        picker.show();
        picker.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    }

    private static boolean hasSelection(boolean[] checked) {
        for (boolean value : checked) if (value) return true;
        return false;
    }
}
