package io.github.bilirec.localplayer;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public final class MainActivity extends Activity implements ReplayPlaybackService.Host, ReplayBackgroundAudio.Listener {
    private static final int PICK_DOCUMENT = 4;
    private static final int SAVE_DOCUMENT = 5;
    private static final int PICK_FOLDER = 7;
    private static final int PICK_DOWNLOAD_COPY = 8;
    private static final int PICK_DOWNLOAD_LOCATION = 0x120;
    private static final int PICK_EXPORT_LOCATION = 0x121;
    private static final int PICK_GLOBAL_FONT=0x122, PICK_CHAT_FONT=0x123, PICK_SUBTITLE_FONT=0x124;
    private ReplayFonts fonts;
    private boolean pageReady;
    private String pendingFontReply;
    private String pendingCopyId;
    private final ExecutorService exportActions = Executors.newSingleThreadExecutor();
    private final ExecutorService directoryReads = Executors.newSingleThreadExecutor();
    private WebView web;
    private FrameLayout playerWindow;
    private ReplayNativeVideo nativeVideo;
    private DanmakuXmlExport danmakuXmlExport;
    private OnlineSources station;
    private ReplayFlvSession flv;
    private ReplayDownloads downloads;
    private ReplayEmotes emotes;
    private ReplayIndexTranslation indexTranslation;
    private ReplayFullscreenLevels fullscreenLevels;
    private ValueCallback<Uri[]> fileResult;
    private volatile Uri[] lastSelection = new Uri[0];
    private volatile Uri localVideo;
    private boolean immersive;
    private boolean dark;
    private volatile boolean folderRequested;
    private int previousOrientation;
    private ReplayPictureInPicture pictureInPicture;
    private boolean visible;
    private boolean backgroundAudio;
    private ReplayBackgroundAudio audioPlayer;
    private boolean moveAfterAudioStarts, stoppedWithAudio;
    private boolean onlineAudioStartup;
    private String audioStartupStage="";
    private final Handler audioStartup = new Handler(Looper.getMainLooper());
    private final Runnable audioStartupTimeout = () -> {
        if (!moveAfterAudioStarts) return;
        String reason;
        switch (audioStartupStage) {
            case "preparing": reason="后台听音读取音轨超时"; break;
            case "prefetching": reason="后台听音预缓冲超时"; break;
            case "seeking": reason="后台听音定位进度超时"; break;
            case "starting": reason="后台听音起播超时"; break;
            default: reason="后台听音连接超时";
        }
        abortAudioStartup(reason);
    };
    private int audioRequest;
    private String audioUrl="", restoreUrl;
    private int restoreAudioRequest;
    private long restorePosition;
    private boolean restorePlaying, restoreVideoHeld;
    private int audioGeneration;
    private boolean smallWindow;
    private boolean backRequestPending;
    private Runnable unregisterSystemBack;
    private android.app.AlertDialog exitDialog;
    private final ReplayRemovalConfirm removalConfirm=new ReplayRemovalConfirm();
    private String mediaState = "empty", mediaTitle = "";
    private long mediaPositionMs, mediaDurationMs;
    private float mediaRate = 1f;
    private int mediaWidth, mediaHeight;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ReplayLocale.init(this);
        fonts=new ReplayFonts(this);
        SharedPreferences guide=getSharedPreferences("first_use_guide",MODE_PRIVATE);
        if (!guide.contains("pending")) {
            // Check before creating the WebView. An upgrade keeps its previous browsing
            // data, while clearing application data starts a genuinely fresh session.
            boolean used=new java.io.File(getApplicationInfo().dataDir,"app_webview").isDirectory()
                    || !playerPreferences().getAll().isEmpty();
            guide.edit().putBoolean("pending",!used).apply();
        }
        if (state!=null) pendingCopyId=state.getString("download_copy_selection");
        pictureInPicture = new ReplayPictureInPicture(this);
        fullscreenLevels = new ReplayFullscreenLevels(this);
        audioPlayer = new ReplayBackgroundAudio(this,this);
        ReplayPlaybackService.attach(this,this);
        String savedTheme = playerPreferences().getString("theme", null);
        dark = JSONObject.quote("dark").equals(savedTheme) ||
                (!JSONObject.quote("light").equals(savedTheme) && systemDark());
        applyBars();
        web = new WebView(this);
        playerWindow = new FrameLayout(this);
        playerWindow.setBackgroundColor(getColor(dark ? R.color.player_surface_dark : R.color.player_surface_light));
        web.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        nativeVideo = new ReplayNativeVideo(this, playerWindow, web);
        web.setVerticalScrollBarEnabled(false);
        WebSettings settings = web.getSettings();
        settings.setUserAgentString(ReplayUserAgent.VALUE);
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setDomStorageEnabled(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                android.webkit.WebResourceResponse font=fonts.response(request.getUrl());
                if (font!=null) return font;
                return emotes == null ? null : emotes.imageResponse(request.getUrl());
            }
            @Override public void onPageFinished(WebView view,String url) {
                if (!"file:///android_asset/index.html".equals(url)) return;
                pageReady=true;
                danmakuXmlExport.onPageReady();
                if (pendingFontReply!=null) {
                    view.evaluateJavascript(pendingFontReply,null);
                    pendingFontReply=null;
                }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            private final Bitmap emptyPoster = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);

            @Override public Bitmap getDefaultVideoPoster() {
                return emptyPoster;
            }

            @Override public boolean onJsConfirm(WebView view, String url, String message, android.webkit.JsResult result) {
                return removalConfirm.show(MainActivity.this,dark,view,url,message,result);
            }

            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                                       FileChooserParams params) {
                if (fileResult != null) fileResult.onReceiveValue(null);
                fileResult = callback;
                boolean folder = folderRequested;
                folderRequested = false;
                Intent pick = new Intent(folder ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                if (folder) pick.addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                else {
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    pick.setType("*/*");
                    pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                            params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                }
                try {
                    startActivityForResult(pick, folder ? PICK_FOLDER : PICK_DOCUMENT);
                } catch (android.content.ActivityNotFoundException error) {
                    fileResult = null;
                    callback.onReceiveValue(null);
                    Toast.makeText(MainActivity.this, ReplayLocale.text("手机上找不到系统文件选择器"), Toast.LENGTH_LONG).show();
                }
                return true;
            }
        });
        danmakuXmlExport = new DanmakuXmlExport(this, web, state);
        station = new OnlineSources(this, web);
        flv = new ReplayFlvSession(this,web,station);
        downloads = new ReplayDownloads(this, web, station);
        emotes = new ReplayEmotes(this, web);
        indexTranslation = new ReplayIndexTranslation(new ReplayTranslationProfiles(this), web);
        web.addJavascriptInterface(emotes, "EmoteBridge");
        web.addJavascriptInterface(indexTranslation, "IndexTranslationBridge");
        web.addJavascriptInterface(station, "StationBridge");
        web.addJavascriptInterface(downloads, "DownloadBridge");
        web.addJavascriptInterface(new PlayerWindow(), "PlayerWindow");
        web.addJavascriptInterface(new ExportWindow(), "ExportBridge");
        web.addJavascriptInterface(new StorageWindow(), "StorageBridge");
        web.addJavascriptInterface(new FontWindow(), "FontBridge");
        playerWindow.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(playerWindow);
        if (Build.VERSION.SDK_INT >= 33) unregisterSystemBack = SystemBack.register(this);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        danmakuXmlExport.saveState(state);
        if (pendingCopyId!=null) state.putString("download_copy_selection",pendingCopyId);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (danmakuXmlExport.onActivityResult(request,result,data)) return;
        if (request>=PICK_GLOBAL_FONT && request<=PICK_SUBTITLE_FONT) {
            String scope=request==PICK_GLOBAL_FONT ? "global" : request==PICK_CHAT_FONT ? "chat" : "subtitle";
            Uri uri=result==RESULT_OK && data!=null ? data.getData() : null;
            if (uri==null) fontReply(scope,"","");
            else directoryReads.execute(()->{
                try {String id=fonts.importDocument(uri); runOnUiThread(()->fontReply(scope,id,""));}
                catch (IOException | RuntimeException ex) {
                    String message=ex.getMessage()==null ? "无法读取选择的字体" : ex.getMessage();
                    runOnUiThread(()->fontReply(scope,"",message));
                }
            });
            return;
        }
        if (request==PICK_DOWNLOAD_LOCATION || request==PICK_EXPORT_LOCATION) {
            if(result==RESULT_OK && data!=null && data.getData()!=null)
                changeStorage(request==PICK_DOWNLOAD_LOCATION?ReplaySaveLocation.DOWNLOAD:ReplaySaveLocation.EXPORT,data.getData());
            return;
        }
        if (request==PICK_DOWNLOAD_COPY) {
            String id=pendingCopyId; pendingCopyId=null;
            if (id!=null && result==RESULT_OK && data!=null && data.getData()!=null) {
                Uri tree=data.getData();
                int grants=data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                try { ReplayDownloadCopy.start(this,id,tree,grants); }
                catch(Exception error) { android.widget.Toast.makeText(this,ReplayLocale.text(ReplayDownloads.readableError(error)),
                        android.widget.Toast.LENGTH_LONG).show(); }
            }
            if(web!=null) web.evaluateJavascript("window.replayRefreshDownloadState && replayRefreshDownloadState()",null);
            return;
        }
        if (request == SAVE_DOCUMENT || (request>=0x4000 && request<=0x7fff)) {
            android.content.SharedPreferences targets=getSharedPreferences("export-picker",MODE_PRIVATE);
            String task=targets.getString("task-"+request,null);
            targets.edit().remove("task-"+request).apply();
            if (result == RESULT_OK && data != null && data.getData() != null) {
                Uri output = data.getData();
                exportAction(() -> {
                    if (task!=null) ExportJobs.publish(this,task,output);
                    else if (request==SAVE_DOCUMENT) {
                        JSONObject legacy=ExportJobs.forResult(this,ExportJobs.resultUri());
                        if (legacy==null) throw new IOException("原任务已移除，请重新选择成片");
                        ExportJobs.publish(this,legacy.getString("id"),output);
                    } else throw new IOException("这份保存请求已经结束，请重新选择成片");
                },false);
            }
            return;
        }
        if (fileResult == null) return;
        if (request == PICK_FOLDER) {
            final ValueCallback<Uri[]> pending = fileResult;
            if (result != RESULT_OK || data == null || data.getData() == null) {
                finishSelection(pending, new ArrayList<>());
                return;
            }
            Uri tree = data.getData();
            directoryReads.execute(() -> {
                try {
                    ArrayList<RecordingFolder.Entry> entries = RecordingFolder.list(getContentResolver(), tree);
                    runOnUiThread(() -> {
                        if (!isDestroyed() && pending == fileResult)
                            RecordingFolder.choose(this, dark, entries, selected -> finishSelection(pending, selected));
                    });
                } catch (Exception error) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || pending != fileResult) return;
                        Toast.makeText(this, ReplayLocale.text("无法列出这个文件夹，请改用逐个选择文件"), Toast.LENGTH_LONG).show();
                        finishSelection(pending, new ArrayList<>());
                    });
                }
            });
            return;
        }
        if (request != PICK_DOCUMENT) return;
        ArrayList<Uri> uris = new ArrayList<>();
        if (result == RESULT_OK && data != null) {
            ClipData clips = data.getClipData();
            if (clips != null) {
                for (int i = 0; i < clips.getItemCount(); i++) addDocument(uris, clips.getItemAt(i).getUri());
            } else {
                addDocument(uris, data.getData());
            }
        }
        finishSelection(fileResult, uris);
    }

    private void finishSelection(ValueCallback<Uri[]> callback, ArrayList<Uri> uris) {
        if (fileResult != callback) return;
        fileResult = null;
        lastSelection = uris.toArray(new Uri[0]);
        callback.onReceiveValue(uris.isEmpty() ? null : lastSelection);
    }

    private static void addDocument(ArrayList<Uri> uris, Uri uri) {
        if (uri != null && "content".equals(uri.getScheme())) uris.add(uri);
    }

    private void changeStorage(String kind,Uri uri) {
        directoryReads.execute(()->{
            String message="";
            try{ReplaySaveLocation.set(this,kind,uri);}
            catch(IOException error){message=error.getMessage();}
            String notice=message;
            runOnUiThread(()->{
                if(isDestroyed())return;
                if(notice!=null&&!notice.isEmpty())Toast.makeText(this,ReplayLocale.text(notice),Toast.LENGTH_LONG).show();
                web.evaluateJavascript("window.replaySaveLocationChanged && replaySaveLocationChanged()",null);
            });
        });
    }

    private void fontReply(String scope,String id,String error) {
        if (isDestroyed() || isFinishing()) return;
        String script="window.replayFontPicked && window.replayFontPicked("+JSONObject.quote(scope)+","
                +JSONObject.quote(id)+","+JSONObject.quote(error)+")";
        if (pageReady) web.evaluateJavascript(script,null);
        else pendingFontReply=script;
    }

    private final class FontWindow {
        @JavascriptInterface public String list() { return fonts.list().toString(); }
        @JavascriptInterface public void pick(String scope) {
            int code;
            if ("global".equals(scope)) code=PICK_GLOBAL_FONT;
            else if ("chat".equals(scope)) code=PICK_CHAT_FONT;
            else if ("subtitle".equals(scope)) code=PICK_SUBTITLE_FONT;
            else return;
            runOnUiThread(()->{
                if (isDestroyed() || isFinishing()) return;
                // OEM file providers frequently serve fonts as application/octet-stream.
                Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {startActivityForResult(intent,code);}
                catch (android.content.ActivityNotFoundException unavailable) {fontReply(scope,"","无法打开系统文件选择器");}
            });
        }
    }

    private final class StorageWindow {
        @JavascriptInterface public String status() {
            try{return ReplaySaveLocation.describe(MainActivity.this).toString();}
            catch(Exception ignored){return "{}";}
        }
        @JavascriptInterface public void choose(String kind) {
            if(!ReplaySaveLocation.DOWNLOAD.equals(kind) && !ReplaySaveLocation.EXPORT.equals(kind))return;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(ReplaySaveLocation.PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                int request=ReplaySaveLocation.DOWNLOAD.equals(kind)?PICK_DOWNLOAD_LOCATION:PICK_EXPORT_LOCATION;
                try{startActivityForResult(pick,request);}
                catch(android.content.ActivityNotFoundException error){
                    Toast.makeText(MainActivity.this,ReplayLocale.text("手机上找不到系统文件选择器"),Toast.LENGTH_LONG).show();
                }
            });
        }
        @JavascriptInterface public void reset(String kind) {runOnUiThread(()->{
            if(!isDestroyed())changeStorage(kind,null);
        });}
    }

    private final class PlayerWindow {
        @JavascriptInterface public String onlineBufferState(String url,double time) {
            return station==null ? "" : station.onlineBufferState(url,time);
        }
        @JavascriptInterface public long onlineReceivedBytes(String url) {
            return station==null ? -1 : station.onlineReceivedBytes(url);
        }

        @JavascriptInterface public boolean shouldShowFirstRunGuide() {
            return getSharedPreferences("first_use_guide",MODE_PRIVATE).getBoolean("pending",false);
        }
        @JavascriptInterface public void dismissFirstRunGuide() {
            getSharedPreferences("first_use_guide",MODE_PRIVATE).edit().putBoolean("pending",false).apply();
        }
        @JavascriptInterface public String systemLanguageTag() {
            return android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0).toLanguageTag();
        }
        @JavascriptInterface public void setAppLanguage(String tag) {
            ReplayLocale.set(MainActivity.this,tag);
        }
        @JavascriptInterface public String xmlInputToken(int index) {
            Uri[] documents = lastSelection;
            return index >= 0 && index < documents.length ? danmakuXmlExport.remember(documents[index]) : "";
        }
        @JavascriptInterface public void exportCurrentXml(String kind, String token, String name) {
            runOnUiThread(() -> danmakuXmlExport.start(kind, token, name, dark));
        }
        @JavascriptInterface public void hideKeyboard() {
            runOnUiThread(() -> {
                if (web == null || isDestroyed()) return;
                android.view.inputmethod.InputMethodManager keyboard=getSystemService(android.view.inputmethod.InputMethodManager.class);
                if (keyboard!=null) keyboard.hideSoftInputFromWindow(web.getWindowToken(),0);
            });
        }
        @JavascriptInterface public void saveDownloadedFiles(String id) {
            if (id==null || !id.matches("[a-f0-9]{32}")) return;
            runOnUiThread(() -> {
                if (pendingCopyId!=null) return;
                if (ReplayDownloadCopy.busy(MainActivity.this)) {
                    android.widget.Toast.makeText(MainActivity.this,ReplayLocale.text("已有录像正在另存。"),android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                pendingCopyId=id;
                try { startActivityForResult(pick,PICK_DOWNLOAD_COPY); }
                catch (android.content.ActivityNotFoundException missing) {
                    pendingCopyId=null;
                    android.widget.Toast.makeText(MainActivity.this,ReplayLocale.text("系统没有可选择文件夹的应用。"),android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }
        @JavascriptInterface public void nextPickerFolder(boolean enabled) {
            folderRequested=enabled;
        }
        @JavascriptInterface public void selectLocalVideo(int index) {
            Uri[] documents = lastSelection;
            localVideo = index >= 0 && index < documents.length ? documents[index] : null;
            flv.select(localVideo);
        }
        @JavascriptInterface public boolean selectDownloadedVideo(String value) {
            if (value == null) return false;
            Uri candidate = Uri.parse(value);
            if (!ReplayDownloads.ownsUri(MainActivity.this,candidate)) return false;
            localVideo = candidate;
            flv.select(candidate);
            return true;
        }
        @JavascriptInterface public void nativeVideoOpen(int id, String url) {
            nativeVideoOpenMode(id, url, "auto", 0, false, 1, false);
        }
        @JavascriptInterface public void nativeVideoOpenMode(int id, String url, String mode, double seconds,
                                                            boolean playing, double rate, boolean muted) {
            if (id <= 0 || url == null || url.length() > 200) return;
            final Uri selected = url.startsWith("blob:") ? localVideo : null;
            final ReplayMediaGateway.Source source = selected == null ? station.videoSource(url) : null;
            final String videoUrl = selected != null || source != null ? url : "";
            runOnUiThread(() -> nativeVideo.open(id, videoUrl, selected, source, mode, seconds, playing, rate, muted));
        }
        @JavascriptInterface public void nativeVideoBox(int id, float x, float y, float w, float h) {
            runOnUiThread(() -> nativeVideo.box(id, x, y, w, h));
        }
        @JavascriptInterface public void nativeVideoPlay(int id) {
            runOnUiThread(() -> nativeVideo.play(id));
        }
        @JavascriptInterface public void nativeVideoPause(int id) {
            runOnUiThread(() -> nativeVideo.pause(id));
        }
        @JavascriptInterface public void nativeVideoSeek(int id, double seconds) {
            runOnUiThread(() -> nativeVideo.seek(id, seconds));
        }
        @JavascriptInterface public void nativeVideoRate(int id, double rate) {
            runOnUiThread(() -> nativeVideo.rate(id, rate));
        }
        @JavascriptInterface public void nativeVideoMuted(int id, boolean muted) {
            runOnUiThread(() -> nativeVideo.muted(id, muted));
        }
        @JavascriptInterface public void nativeVideoClose(int id) {
            runOnUiThread(() -> nativeVideo.close(id));
        }
        @JavascriptInterface public boolean prepareFlv(int requestId) { return flv.prepare(requestId,true); }
        @JavascriptInterface public boolean prepareTs(int requestId) { return flv.prepare(requestId,false); }
        @JavascriptInterface public boolean prepareFmp4(int requestId) { return flv.prepare(requestId,false); }
        @JavascriptInterface public void cancelFlv(int requestId) { flv.cancel(requestId); }
        @JavascriptInterface public boolean systemDark() { return MainActivity.this.systemDark(); }
        @JavascriptInterface public void applyTheme(boolean enabled) {
            runOnUiThread(() -> {
                dark = enabled;
                playerWindow.setBackgroundColor(getColor(dark ? R.color.player_surface_dark : R.color.player_surface_light));
                applyBars();
            });
        }
        @JavascriptInterface public void copyReplayText(String text) {
            if (text==null || text.isEmpty() || text.length()>65536) return;
            runOnUiThread(()->{
                android.content.ClipboardManager clipboard=(android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (clipboard!=null) clipboard.setPrimaryClip(ClipData.newPlainText(ReplayLocale.text("互动记录"),text));
            });
        }
        @JavascriptInterface public String getPreference(String name) {
            return isPreference(name) ? playerPreferences().getString(name, null) : null;
        }
        @JavascriptInterface public void setPreference(String name, String value) {
            if (isPreference(name) && value != null && value.length() <= 4096) {
                playerPreferences().edit().putString(name,value).apply();
            }
        }
        @JavascriptInterface public void openResource(String url) {
            if (!Arrays.asList("https://github.com/bilirec/bilirec","https://github.com/bilirec/bilirec-web",
                    "https://www.bilirec.org/zh-cn/").contains(url)) return;
            runOnUiThread(() -> openIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(url))));
        }
        @JavascriptInterface public void fullscreen(final boolean enabled) {
            runOnUiThread(() -> {
                if (smallWindow || pictureInPicture.activeOrEntering()) return;
                if (enabled != immersive) {
                    if (enabled) previousOrientation = getRequestedOrientation();
                    setRequestedOrientation(enabled ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : previousOrientation);
                }
                immersive = enabled;
                if (!enabled) fullscreenLevels.restore();
                updateBars();
            });
        }
        @JavascriptInterface public String readFullscreenLevel(String control) {
            return fullscreenLevels.read(control);
        }
        @JavascriptInterface public void setFullscreenLevel(int request, String control, int value) {
            if (request <= 0 || !(ReplayFullscreenLevels.BRIGHTNESS.equals(control) ||
                    ReplayFullscreenLevels.VOLUME.equals(control))) return;
            runOnUiThread(() -> {
                if (!visible || !immersive || smallWindow || pictureInPicture.activeOrEntering() || isDestroyed()) return;
                try { fullscreenLevels.set(control,value); }
                catch (RuntimeException unavailable) { /* Report the actual level if the route refused the change. */ }
                web.evaluateJavascript("window.replayFullscreenLevels && replayFullscreenLevels.applied("
                        + request + "," + JSONObject.quote(control) + "," + fullscreenLevels.read(control) + ")",null);
            });
        }
        @JavascriptInterface public void playing(final boolean enabled) {
            runOnUiThread(() -> {
                if (enabled && hasWindowFocus()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }
        @JavascriptInterface public boolean canPictureInPicture() {
            return pictureInPicture.supported();
        }
        @JavascriptInterface public boolean startPictureInPicture() {
            if (!pictureInPicture.supported() || isFinishing() || isDestroyed()) return false;
            runOnUiThread(() -> beginPictureInPicture());
            return true;
        }
        @JavascriptInterface public boolean startBackgroundAudio(String url, boolean online, String title, double seconds, double speed, int request) {
            if (isFinishing() || isDestroyed() || request<=0) return false;
            runOnUiThread(() -> beginBackgroundAudio(url,online,title,seconds,speed,request));
            return true;
        }
        @JavascriptInterface public void stopBackgroundPlayback() {
            runOnUiThread(() -> {
                if (moveAfterAudioStarts) abortAudioStartup(null);
                else if (backgroundAudio) finishAudio(audioPlayer.wantsPlayback());
                smallWindow=false;
                syncPresentation(); publishPresentation();
            });
        }
        @JavascriptInterface public void reportMediaState(String state, String title, double position,
                double duration, double rate, int width, int height) {
            if (!Arrays.asList("playing","buffering","paused","ended","empty","error").contains(state)) return;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                mediaState=state;
                mediaTitle=title==null ? "" : title.substring(0,Math.min(title.length(),512));
                mediaPositionMs=Math.max(0,Math.round(position*1000));
                mediaDurationMs=Double.isFinite(duration) ? Math.max(0,Math.round(duration*1000)) : 0;
                mediaRate=rate>=.25 && rate<=4 ? (float)rate : 1f;
                mediaWidth=Math.max(0,width); mediaHeight=Math.max(0,height);
                syncPresentation();
            });
        }
    }

    private void beginPictureInPicture() {
        if (!visible || isFinishing() || isDestroyed()) return;
        if (!"playing".equals(mediaState) && !"buffering".equals(mediaState)) {
            presentationError("请先播放一段录像，再选择后台播放方式。");
            return;
        }
        String error = pictureInPicture.enter(mediaWidth>0 && mediaHeight>0,mediaWidth,mediaHeight);
        if (!error.isEmpty()) {
            if (pictureInPicture.supported() && !pictureInPicture.userAllows()) {
                publishPresentation();
                new android.app.AlertDialog.Builder(this).setTitle(ReplayLocale.text("允许画中画"))
                        .setMessage(ReplayLocale.text("系统已关闭本应用的画中画权限。开启后，回到录像再点「小窗播放」。"))
                        .setPositiveButton(ReplayLocale.text("打开系统设置"),(dialog,which) -> {
                            if (!pictureInPicture.openSettings()) presentationError(error);
                        }).setNegativeButton(ReplayLocale.text("取消"),null).show();
            } else presentationError(error);
            return;
        }
        smallWindow=true;
        syncPresentation(); publishPresentation();
    }

    private void beginBackgroundAudio(String url,boolean online,String title,double seconds,double speed,int request) {
        if (isDestroyed() || isFinishing()) return;
        long position=Math.max(0,Math.round(seconds*1000));
        ReplayMediaGateway.Source input=online ? station.onlineAudioSource(url) : null;
        Uri uri=online ? (input!=null ? Uri.parse(url) : null) : flv.audioSource(url);
        if (uri==null || !visible || !Double.isFinite(seconds) || url==null || url.isEmpty()) {
            notifyAudioAbort(request,"无法接续这段录像的音轨。");
            return;
        }
        audioGeneration++;
        audioRequest=request;
        restoreUrl=null; audioUrl=url; stoppedWithAudio=false;
        backgroundAudio=true; smallWindow=false; moveAfterAudioStarts=true;
        onlineAudioStartup=online;
        audioStartupStage="";
        mediaTitle=title==null ? "" : title;
        audioStartup.removeCallbacks(audioStartupTimeout);
        if (!online) audioStartup.postDelayed(audioStartupTimeout,12000);
        if (online) station.closeOnlineVideoRequests(url);
        onStage("connecting");
        audioPlayer.start(uri,input,position,(float)speed,mediaTitle);
    }

    @Override public void onStage(String stage) {
        if (!moveAfterAudioStarts || isDestroyed()) return;
        boolean sameStage=stage.equals(audioStartupStage);
        if (sameStage && !"prefetching".equals(stage)) return;
        audioStartupStage=stage;
        if (!onlineAudioStartup) return;
        long timeout;
        switch (stage) {
            case "starting": timeout=8000; break;
            case "prefetching": timeout=35000; break;
            case "seeking": timeout=14000; break;
            default: timeout=20000;
        }
        audioStartup.removeCallbacks(audioStartupTimeout);
        audioStartup.postDelayed(audioStartupTimeout,timeout);
        if (sameStage) return;
        web.evaluateJavascript("window.replayBackgroundAudioStage && replayBackgroundAudioStage("
                +audioRequest+","+JSONObject.quote(stage)+")",null);
    }

    @Override public void onPrepared() {
        if (!backgroundAudio || !moveAfterAudioStarts || isDestroyed()) return;
        onStage("seeking");
        int generation=audioGeneration;
        web.evaluateJavascript("window.replayPauseForAudio && replayPauseForAudio("+audioRequest+")",answer -> {
            if (generation!=audioGeneration || !moveAfterAudioStarts || isDestroyed()) return;
            try {
                double at=Double.parseDouble(answer);
                if (!Double.isFinite(at) || at<0) throw new NumberFormatException();
                audioPlayer.startAt(Math.round(at*1000));
            } catch (IllegalArgumentException | NullPointerException unavailable) {
                abortAudioStartup("未能接续当前播放进度。");
            }
        });
    }

    @Override public void onState(String state,long positionMs,long durationMs,float rate,String title) {
        if (!backgroundAudio || isDestroyed()) return;
        ReplayPlaybackService.update(this,true,title,state,positionMs,durationMs,rate);
        if (!backgroundAudio) return;
        if ("playing".equals(state) && moveAfterAudioStarts) {
            moveAfterAudioStarts=false;
            audioStartup.removeCallbacks(audioStartupTimeout);
            publishPresentation();
            if (visible && !goHomeForAudio()) {
                finishAudio(true);
                presentationError("系统暂时无法返回桌面，已继续播放录像。");
            }
        } else if (("paused".equals(state) || "ended".equals(state)) && moveAfterAudioStarts) {
            abortAudioStartup("音频暂时无法开始。");
        } else if ("ended".equals(state)) finishAudio(false);
    }

    @Override public void onFailure(String message) {
        if (!backgroundAudio || isDestroyed()) return;
        if (moveAfterAudioStarts) { abortAudioStartup(message); return; }
        finishAudio(visible && !onlineAudioStartup, onlineAudioStartup);
        if (visible) presentationError(onlineAudioStartup ? ReplayLocale.format("{0} 点击播放可返回视频。",ReplayLocale.text(message)) : message);
        else Toast.makeText(this,ReplayLocale.text(message),Toast.LENGTH_LONG).show();
    }

    private boolean goHomeForAudio() {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException unavailable) {
            try { return moveTaskToBack(true); }
            catch (RuntimeException ignored) { return false; }
        }
    }

    private void abortAudioStartup(String message) {
        int generation=++audioGeneration, request=audioRequest;
        audioStartup.removeCallbacks(audioStartupTimeout);
        backgroundAudio=false; moveAfterAudioStarts=false; stoppedWithAudio=false;
        syncPresentation();
        audioPlayer.abortStartup(() -> {
            if (generation==audioGeneration) notifyAudioAbort(request,message);
        });
    }

    private void notifyAudioAbort(int request,String message) {
        if (web==null || isDestroyed()) return;
        publishPresentation();
        web.evaluateJavascript("window.replayAbortAudioHandoff && replayAbortAudioHandoff("
                +request+","+(message!=null)+")",null);
        if (message!=null) {
            if (visible) presentationError(onlineAudioStartup ? ReplayLocale.format("{0} 点击播放可返回视频。",ReplayLocale.text(message)) : message);
            else Toast.makeText(this,ReplayLocale.text(message),Toast.LENGTH_LONG).show();
        }
    }

    private void finishAudio(boolean resumeVideo) {
        finishAudio(resumeVideo,false);
    }

    private void finishAudio(boolean resumeVideo, boolean holdVideo) {
        if (!backgroundAudio) return;
        audioStartup.removeCallbacks(audioStartupTimeout);
        int generation=++audioGeneration, request=audioRequest;
        String url=audioUrl;
        backgroundAudio=false; moveAfterAudioStarts=false; stoppedWithAudio=false;
        syncPresentation();
        audioPlayer.stopAtPosition(position -> {
            if (generation!=audioGeneration || isDestroyed() || isFinishing()) return;
            restoreAudioRequest=request;
            restoreUrl=url; restorePosition=position; restorePlaying=resumeVideo; restoreVideoHeld=holdVideo;
            publishPresentation();
            if (visible) restoreVideo();
        });
    }

    private void restoreVideo() {
        if (restoreUrl==null || web==null || !visible) return;
        String url=restoreUrl; restoreUrl=null;
        web.evaluateJavascript("window.replayRestoreFromAudio && replayRestoreFromAudio("+
                (restorePosition/1000d)+","+restorePlaying+","+JSONObject.quote(url)+","+restoreVideoHeld+
                ","+restoreAudioRequest+")",null);
    }

    private void presentationError(String message) {
        publishPresentation();
        web.evaluateJavascript("window.replayPlayer && replayPlayer.say("+JSONObject.quote(message)+")",null);
    }

    private void syncPresentation() {
        pictureInPicture.update(smallWindow && "playing".equals(mediaState),mediaWidth,mediaHeight);
        if (!backgroundAudio) ReplayPlaybackService.update(this,smallWindow && visible,
                mediaTitle,mediaState,mediaPositionMs,mediaDurationMs,mediaRate);
    }

    private void publishPresentation() {
        if (web==null || isDestroyed()) return;
        String mode=smallWindow ? "pip" : backgroundAudio && !moveAfterAudioStarts ? "audio" : "normal";
        web.evaluateJavascript("window.replayPresentationChanged && replayPresentationChanged("+
                JSONObject.quote(mode)+","+(!visible)+")",null);
    }

    @Override public void onPlaybackCommand(String command) {
        if (web==null || isDestroyed()) return;
        if (ReplayPlaybackService.UNAVAILABLE.equals(command)) {
            if (moveAfterAudioStarts) {
                abortAudioStartup("系统暂时无法启动后台听音，已返回视频播放器。");
                return;
            }
            command="stop";
        }
        if (backgroundAudio) {
            if ("play".equals(command)) audioPlayer.play();
            else if ("pause".equals(command)) audioPlayer.pause();
            else if ("stop".equals(command)) {
                if (moveAfterAudioStarts) abortAudioStartup(null);
                else finishAudio(false);
            }
            return;
        }
        if ("stop".equals(command)) {
            boolean closingPip=smallWindow;
            backgroundAudio=false; smallWindow=false;
            syncPresentation(); publishPresentation();
            if (closingPip && isInPictureInPictureMode()) finish();
        }
        web.evaluateJavascript("window.replayMediaCommand && replayMediaCommand("+JSONObject.quote(command)+")",null);
    }

    private final class ExportWindow {
        @JavascriptInterface public boolean batteryExempt() {
            PowerManager power = (PowerManager)getSystemService(POWER_SERVICE);
            return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        }
        @JavascriptInterface public void batterySettings() {
            runOnUiThread(() -> {
                if (batteryExempt()) return;
                Intent request = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                try { startActivity(request); }
                catch (RuntimeException unavailable) {
                    openIntent(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            });
        }
        @JavascriptInterface public void start(String inputName, String payload) {
            final Uri selected = localVideo;
            enqueue(selected,inputName,payload);
        }
        @JavascriptInterface public String selectedInput() {
            Uri selected=localVideo;return selected==null ? "" : selected.toString();
        }
        @JavascriptInterface public void startForInput(String expected,String inputName,String payload) {
            Uri selected=localVideo;
            if (selected==null || !selected.toString().equals(expected)) {
                reportExport("当前录像已切换，请重新添加压制任务",false);
                return;
            }
            enqueue(selected,inputName,payload);
        }
        private void enqueue(Uri selected,String inputName,String payload) {
            if (selected == null) { reportExport("请重新选择本地录像", false); return; }
            exportAction(() -> {
                ExportJobs.start(MainActivity.this,selected,inputName,payload);
                runOnUiThread(() -> {
                    if (!isDestroyed() && Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                            !playerPreferences().getBoolean("notifications_asked", false)) {
                        playerPreferences().edit().putBoolean("notifications_asked", true).apply();
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 6);
                    }
                });
            }, true);
        }
        @JavascriptInterface public String status() { return ExportJobs.status(MainActivity.this).toString(); }
        @JavascriptInterface public String queue() { return ExportJobs.queue(MainActivity.this).toString(); }
        @JavascriptInterface public void pauseTask(String id) { exportAction(()->ExportJobs.pause(MainActivity.this,id),false); }
        @JavascriptInterface public void resumeTask(String id) { exportAction(()->ExportJobs.resume(MainActivity.this,id),false); }
        @JavascriptInterface public void discardTask(String id) { exportAction(()->ExportJobs.discard(MainActivity.this,id),false); }
        @JavascriptInterface public void saveTaskDownloads(String id) { exportAction(()->ExportJobs.publishToDownloads(MainActivity.this,id),false); }
        @JavascriptInterface public void pause() { exportAction(() -> ExportJobs.pause(MainActivity.this), false); }
        @JavascriptInterface public void resume() { exportAction(() -> ExportJobs.resume(MainActivity.this), false); }
        @JavascriptInterface public void discard() { exportAction(() -> ExportJobs.discard(MainActivity.this), false); }
        @JavascriptInterface public boolean canSaveToDownloads() { return Build.VERSION.SDK_INT >= 29; }
        @JavascriptInterface public void saveDownloads() { exportAction(() -> ExportJobs.publishToDownloads(MainActivity.this), false); }
        @JavascriptInterface public void saveResult() {
            exportAction(()->saveTask(ExportJobs.onlyId(MainActivity.this)),false);
        }
        @JavascriptInterface public void saveTask(String id) {
            if (!ExportJobs.validId(id)) {reportExport("无效的任务标识",false);return;}
            runOnUiThread(() -> {
                android.content.SharedPreferences targets=getSharedPreferences("export-picker",MODE_PRIVATE);
                int code=targets.getInt("last",0x3fff);
                int n=0;
                do {code=0x4000+((code-0x4000+1)&0x3fff);n++;}
                while(targets.contains("task-"+code) && n<0x4000);
                if (targets.contains("task-"+code) || !targets.edit().putString("task-"+code,id).putInt("last",code).commit()) {
                    reportExport("无法登记成片保存位置，请返回后重试",false);return;
                }
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                try {
                    startActivityForResult(intent,code);
                } catch (android.content.ActivityNotFoundException error) {
                    targets.edit().remove("task-"+code).apply();
                    reportExport("此设备没有可用的系统文件选择器",false);
                }
            });
        }
        @JavascriptInterface public void openResult() {
            exportAction(()->openTask(ExportJobs.onlyId(MainActivity.this)),false);
        }
        @JavascriptInterface public void openTask(String id) {
            exportAction(()->{
                JSONObject task=ExportJobs.read(MainActivity.this,id);
                if (ExportJobs.resultMedia(MainActivity.this,task)==null) throw new IOException("这项任务没有可打开的成片");
                runOnUiThread(()->openIntent(new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(ExportJobs.resultUri(id),"video/mp4")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
            },false);
        }
    }

    private interface ExportAction { void run() throws Exception; }

    private void exportAction(ExportAction action, boolean start) {
        if (exportActions.isShutdown()) return;
        exportActions.execute(() -> {
            try {
                action.run();
                reportExport("",start);
            } catch (Exception error) {
                String message = error.getMessage();
                reportExport(message == null || message.isEmpty() ? "无法执行压制操作" : message,false);
            }
        });
    }

    private void reportExport(String message,boolean started) {
        runOnUiThread(() -> {
            if (!isDestroyed()) web.evaluateJavascript(
                    "window.replayExportChanged && replayExportChanged(" + JSONObject.quote(message) + "," + started + ")",null);
        });
    }

    private void openIntent(Intent intent) {
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(this,ReplayLocale.text("没有可打开这项内容的应用"),Toast.LENGTH_SHORT).show();
        }
    }

    private boolean systemDark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }
    private static boolean isPreference(String name) {
        return "theme".equals(name) || "layers".equals(name) || "fonts".equals(name) || "export".equals(name) || "playbackRate".equals(name)
                || "browseAllWhenUnfollowed".equals(name) || "showEmoteResult".equals(name)
                || "indexTranslation".equals(name);
    }
    private SharedPreferences playerPreferences() { return getSharedPreferences("player_preferences",MODE_PRIVATE); }
    private void applyBars() {
        int chrome = getColor(dark ? R.color.player_chrome_dark : R.color.player_chrome_light);
        getWindow().setStatusBarColor(chrome);
        getWindow().setNavigationBarColor(Build.VERSION.SDK_INT < 26 ? getColor(R.color.player_chrome_dark) : chrome);
        updateBars();
    }
    private void updateBars() {
        int flags = immersive ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : View.SYSTEM_UI_FLAG_VISIBLE;
        if (!dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        web.evaluateJavascript("window.replaySystemThemeChanged && replaySystemThemeChanged()",null);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) updateBars();
    }
    private static final class SystemBack {
        static Runnable register(MainActivity activity) {
            android.window.OnBackInvokedDispatcher dispatcher = activity.getOnBackInvokedDispatcher();
            android.window.OnBackInvokedCallback callback = activity::onBackPressed;
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            return () -> dispatcher.unregisterOnBackInvokedCallback(callback);
        }
    }

    @Override public void onBackPressed() {
        if (backRequestPending || exitDialog!=null) return;
        backRequestPending=true;
        web.evaluateJavascript("typeof handleAndroidBack === 'function' && handleAndroidBack()", answer -> {
            backRequestPending=false;
            if ("true".equals(answer) || !visible || isFinishing() || isDestroyed()) return;
            exitDialog=new android.app.AlertDialog.Builder(this,dark ? R.style.FolderPickerDark : R.style.FolderPickerLight)
                    .setTitle(ReplayLocale.text("退出 Bilirec 播放器？"))
                    .setMessage(ReplayLocale.text("退出后，正在播放的录播将会关闭。"))
                    .setNegativeButton(ReplayLocale.text("留在这里"),null)
                    .setPositiveButton(ReplayLocale.text("退出"),(dialog,which) -> finish())
                    .setOnDismissListener(dialog -> exitDialog=null)
                    .show();
        });
    }
    @Override protected void onStart() {
        super.onStart();
        visible=true;
        exportAction(() -> ExportJobs.recover(this),false);
        if (web!=null) {
            web.onResume();
            if (backgroundAudio && stoppedWithAudio) {
                if (moveAfterAudioStarts) abortAudioStartup(null);
                else finishAudio(audioPlayer.wantsPlayback());
            }
            else { publishPresentation(); restoreVideo(); }
        }
    }
    @Override protected void onStop() {
        visible=false;
        fullscreenLevels.restore();
        publishPresentation();
        if (backgroundAudio) {
            stoppedWithAudio=true;
            if (moveAfterAudioStarts)
                web.evaluateJavascript("window.replayPauseForAudio && replayPauseForAudio("+audioRequest+")",null);
        } else {
            web.evaluateJavascript("window.replayPlayer && replayPlayer.pause()",null);
        }
        web.onPause();
        syncPresentation();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onStop();
    }
    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (smallWindow) pictureInPicture.onUserLeaveHint();
    }
    @Override public void onPictureInPictureModeChanged(boolean active) {
        super.onPictureInPictureModeChanged(active);
        pictureInPicture.onModeChanged(active);
        smallWindow=active;
        if (active) {
            backgroundAudio=false;
            fullscreenLevels.restore();
        }
        syncPresentation(); publishPresentation();
    }
    @Override protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            web.evaluateJavascript("window.replayBatteryChanged && replayBatteryChanged()", null);
        }
    }
    @Override protected void onDestroy() {
        nativeVideo.destroy();
        removalConfirm.close();
        if (unregisterSystemBack != null) unregisterSystemBack.run();
        if (exitDialog != null) exitDialog.dismiss();
        ++audioGeneration;
        audioStartup.removeCallbacks(audioStartupTimeout);
        backgroundAudio=false;
        audioPlayer.stop();
        ReplayPlaybackService.detach(this,this);
        if (fileResult != null) fileResult.onReceiveValue(null);
        exportActions.shutdown();
        directoryReads.shutdownNow();
        if (flv != null) flv.close();
        if (station != null) station.close();
        if (downloads != null) downloads.close();
        if (emotes != null) emotes.close();
        if (indexTranslation != null) indexTranslation.close();
        web.removeJavascriptInterface("EmoteBridge");
        web.removeJavascriptInterface("IndexTranslationBridge");
        web.removeJavascriptInterface("StationBridge");
        web.removeJavascriptInterface("DownloadBridge");
        web.removeJavascriptInterface("ExportBridge");
        web.removeJavascriptInterface("StorageBridge");
        web.removeJavascriptInterface("PlayerWindow");
        danmakuXmlExport.close();
        web.destroy();
        super.onDestroy();
    }
}
