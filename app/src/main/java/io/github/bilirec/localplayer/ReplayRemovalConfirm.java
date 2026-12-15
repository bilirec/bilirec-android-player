package io.github.bilirec.localplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.webkit.JsResult;
import android.webkit.WebView;

/** Native confirmation for destructive actions on the bundled player page. */
final class ReplayRemovalConfirm {
    private AlertDialog dialog;
    private JsResult pending;

    boolean show(Activity activity, boolean dark, WebView view, String url, String message, JsResult result) {
        if (!"file:///android_asset/index.html".equals(view.getUrl()) || url==null || !url.startsWith("file:") ||
                message==null) return false;
        int newline=message.indexOf('\n');
        String title=newline>0 ? message.substring(0,newline) : "", action;
        String details=newline>0 ? message.substring(newline+1) : message;
        if ("移除已下载录像".equals(title)) action="移除";
        else if ("清除压制任务记录".equals(title)) action="清除";
        else if ("取消下载".equals(title)) action="确认取消";
        else {
            title="Bilirec 播放器";
            details=message;
            action="继续";
        }
        if (activity.isFinishing() || activity.isDestroyed() || pending!=null) {
            result.cancel();
            return true;
        }
        pending=result;
        dialog=new AlertDialog.Builder(activity,dark ? R.style.FolderPickerDark : R.style.FolderPickerLight)
                .setTitle(ReplayLocale.text(title))
                .setMessage(newline>0 ? localizedDetails(title,details) : ReplayLocale.text(details))
                .setNegativeButton(ReplayLocale.text("取消下载".equals(title)?"保留任务":"取消"),(d,which)->finish(result,false))
                .setPositiveButton(ReplayLocale.text(action),(d,which)->finish(result,true))
                .setOnDismissListener(d->{
                    if (dialog==d) dialog=null;
                    finish(result,false);
                }).show();
        return true;
    }

    private static String localizedDetails(String title, String message) {
        String start;
        String end;
        if ("取消下载".equals(title)) {
            start = "确定取消「";
            end = "」的下载？将删除本次已下载的文件和下载记录。";
        } else if ("移除已下载录像".equals(title)) {
            start = "将移除「";
            end = "」的下载文件、已缓存的配套文件和这条下载记录。";
        } else {
            start = "清除「";
            end = "」的压制记录？";
        }
        int boundary = message.lastIndexOf(end);
        if (!message.startsWith(start) || boundary < start.length()) return ReplayLocale.text(message);
        String filename = message.substring(start.length(), boundary);
        String note = message.substring(boundary + end.length()).trim();
        String detail = ReplayLocale.format(start + "{0}" + end, filename);
        return note.isEmpty() ? detail : detail + "\n" + ReplayLocale.text(note);
    }

    private void finish(JsResult result, boolean confirmed) {
        if (pending!=result) return;
        pending=null;
        if (confirmed) result.confirm(); else result.cancel();
    }

    void close() {
        if (pending!=null) finish(pending,false);
        if (dialog!=null) dialog.dismiss();
        dialog=null;
    }
}
