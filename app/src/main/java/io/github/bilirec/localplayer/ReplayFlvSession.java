package io.github.bilirec.localplayer;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebView;
import org.json.JSONObject;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Owns the current player's temporary MP4 and its local HTTP capability. */
final class ReplayFlvSession {
    private final Context context;
    private final WebView web;
    private final OnlineSources station;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile Request current;
    private Uri selected;
    private boolean closed;

    private static final class Request {
        final int id;
        final Uri source;
        final boolean flv;
        Future<?> work;
        ReplayFlvCache.Lease lease;
        String url;
        int lastPercent=Integer.MIN_VALUE;
        long lastUpdate;
        Request(int id,Uri source,boolean flv) { this.id=id; this.source=source; this.flv=flv; }
    }

    ReplayFlvSession(Context context,WebView web,OnlineSources station) {
        this.context=context.getApplicationContext();
        this.web=web;
        this.station=station;
        worker.execute(() -> ReplayFlvCache.cleanInterrupted(this.context));
    }
    synchronized void select(Uri source) {
        if (selected==null ? source!=null : !selected.equals(source)) {
            retire();
            selected=source;
        }
    }
    synchronized boolean prepare(int id,boolean flv) {
        if (closed || selected==null || id<0) return false;
        if (current!=null && current.id==id) return true;
        retire();
        Request request=new Request(id,selected,flv);
        current=request;
        request.work=worker.submit(() -> build(request));
        return true;
    }
    synchronized void cancel(int id) {
        if (current!=null && current.id==id) retire();
    }
    synchronized Uri audioSource(String url) {
        if (current==null) return selected;
        return current.url!=null && current.url.equals(url) ? Uri.parse(current.url) : null;
    }
    synchronized void close() {
        if (closed) return;
        closed=true;
        retire();
        selected=null;
        worker.shutdown();
    }
    private void retire() {
        Request previous=current;
        if (previous==null) return;
        current=null;
        previous.work.cancel(true);
        if (previous.lease!=null) worker.execute(() -> release(previous.url,previous.lease));
    }
    private void release(String url,ReplayFlvCache.Lease lease) {
        try { if (url!=null) station.releaseLocalFile(url); }
        finally { if (lease!=null) lease.close(); }
    }
    private void build(Request request) {
        ReplayFlvCache.Lease lease=null;
        String url=null;
        try {
            lease=ReplayFlvCache.acquire(context,request.source,request.flv,(bytes,total) -> {
                if (current!=request || Thread.currentThread().isInterrupted()) throw new IOException("已取消准备");
                int percent=total>0?(int)Math.min(99,100d*bytes/total):-1;
                long now=SystemClock.elapsedRealtime();
                if (percent!=request.lastPercent && (request.lastPercent==Integer.MIN_VALUE || now-request.lastUpdate>=150)) {
                    request.lastPercent=percent;
                    request.lastUpdate=now;
                    publish(request,percent,"","");
                }
            });
            if (current!=request) return;
            url=station.loopbackFile(lease.file);
            synchronized(this) {
                if (current!=request) return;
                request.lease=lease;
                request.url=url;
                lease=null;
            }
            publish(request,100,url,"");
        } catch (Exception failed) {
            String reason=failed.getMessage();
            publish(request,-1,"",reason==null || reason.isEmpty() ? "无法准备这段录像" : reason);
        } finally {
            if (lease!=null) release(url,lease);
        }
    }
    private void publish(Request request,int percent,String url,String error) {
        main.post(() -> {
            if (current!=request) return;
            web.evaluateJavascript("window.replayFlvUpdate && window.replayFlvUpdate("+request.id+","+percent+","
                    +JSONObject.quote(url)+","+JSONObject.quote(error)+")",null);
        });
    }
}
