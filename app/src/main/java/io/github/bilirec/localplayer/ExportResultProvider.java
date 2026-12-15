package io.github.bilirec.localplayer;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.FileNotFoundException;
import java.io.IOException;
import org.json.JSONObject;

/** Each read grant names one immutable, validated result. */
public final class ExportResultProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        try {return ExportJobs.forResult(getContext(),uri)!=null ? "video/mp4" : null;}
        catch (IOException e) {return null;}
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode) || getType(uri) == null) throw new FileNotFoundException();
        synchronized (ExportJobs.LOCK) {
            try {
                ReplaySaveLocation.Media result=ExportJobs.resultMedia(getContext(),ExportJobs.forResult(getContext(),uri));
                if(result!=null)return result.open("r");
            }
            catch (IOException e) {throw new FileNotFoundException();}
            throw new FileNotFoundException();
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                 String[] selectionArgs, String order) {
        if (getType(uri) == null) return null;
        synchronized (ExportJobs.LOCK) {
            JSONObject task;
            try {task=ExportJobs.forResult(getContext(),uri);}
            catch (IOException e) {return null;}
            ReplaySaveLocation.Media result=ExportJobs.resultMedia(getContext(),task);
            if (result == null) return null;
            String[] columns = projection == null ?
                    new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
            MatrixCursor cursor = new MatrixCursor(columns, 1);
            MatrixCursor.RowBuilder row = cursor.newRow();
            String name = task.optString("filename","录播.mp4");
            for (String column : columns) {
                if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(name);
                else if (OpenableColumns.SIZE.equals(column)) row.add(task.optLong("resultBytes"));
                else row.add(null);
            }
            return cursor;
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String select, String[] args) {
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri uri, String select, String[] args) { throw new UnsupportedOperationException(); }
}
