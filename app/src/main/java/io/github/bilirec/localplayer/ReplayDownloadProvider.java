package io.github.bilirec.localplayer;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import org.json.JSONObject;

import java.io.FileNotFoundException;
import java.io.IOException;

/** Read-only MediaExtractor entry point for recordings already committed to the local library. */
public final class ReplayDownloadProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        JSONObject job=ReplayDownloads.jobForUri(getContext(),uri);
        if (job==null) return null;
        return ReplayDownloads.videoFormat(job).mime;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("录像仅供读取");
        try{
            ReplaySaveLocation.Media media=ReplayDownloads.readyMedia(getContext(),ReplayDownloads.jobForUri(getContext(),uri));
            if(media!=null)return media.open("r");
        }catch(IOException ignored){}
        throw new FileNotFoundException("找不到已下载的录像");
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] arguments, String sortOrder) {
        JSONObject job=ReplayDownloads.jobForUri(getContext(),uri);
        if(job==null)return null;
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns,1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : columns) {
            if (OpenableColumns.SIZE.equals(column)) row.add(job.optLong("total"));
            else if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(job.optString("name",ReplayDownloads.videoName(job)));
            else row.add(null);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] arguments) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] arguments) { throw new UnsupportedOperationException(); }
}
