package io.github.bilirec.localplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import java.io.*;
import java.net.URL;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import org.json.*;

/** Only Bilibili image URLs leave the device. Task-local bitmaps survive cache eviction and restart. */
final class ReplayEmotes implements AutoCloseable {
    private static final Pattern TOKEN = Pattern.compile("\\[[^\\[\\]\\r\\n]{1,100}\\]");
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final int CACHE_HEIGHT=80, CACHE_PIXELS=65536, CACHE_SIDE=2048;
    private final Context app;
    private final WebView view;
    private final File cache;
    private final ExecutorService coordinator = Executors.newSingleThreadExecutor();
    private volatile int generation;
    private volatile boolean closed;

    ReplayEmotes(Context context, WebView web) {
        app = context.getApplicationContext(); view = web; cache = new File(app.getFilesDir(),"emote-cache");
    }

    @JavascriptInterface public void prepare(int id, String room, String json) {
        if (closed || id <= 0) return;
        generation = id;
        coordinator.execute(() -> {
            if (generation != id || closed) return;
            try { warm(id,room,new JSONObject(json)); }
            catch (Exception failed) { send(id,new JSONObject(),true); }
        });
    }
    @JavascriptInterface public void cancel(int id) { generation = id; }
    private boolean connected() {
        ConnectivityManager manager = (ConnectivityManager)app.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo info = manager == null ? null : manager.getActiveNetworkInfo();
        return info != null && info.isConnected();
    }
    private static byte[] read(InputStream raw, int limit) throws IOException {
        try (InputStream stream = raw; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n=stream.read(buffer))!=-1) {
                if (bytes.size()+n>limit) throw new IOException("文件过大");
                bytes.write(buffer,0,n);
            }
            return bytes.toByteArray();
        }
    }
    private static String clean(String raw) {
        if (raw == null || raw.length()>1800) return "";
        if (raw.startsWith("//")) raw = "https:"+raw;
        Uri parsed = Uri.parse(raw);
        String host = parsed.getHost(), path = parsed.getEncodedPath();
        if (host == null || path == null || !path.startsWith("/bfs/") || parsed.getUserInfo()!=null ||
                parsed.getPort()!=-1 || !("https".equals(parsed.getScheme()) || "http".equals(parsed.getScheme())) ||
                !(host.endsWith(".hdslb.com") || host.endsWith(".biliimg.com"))) return "";
        return parsed.buildUpon().scheme("https").fragment(null).build().toString();
    }
    private static String hash(String url) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder(64);
        for (byte b:bytes) out.append(Character.forDigit(b>>4 & 15,16)).append(Character.forDigit(b & 15,16));
        return out.toString();
    }
    private static byte[] fetch(String url, int cap) throws IOException {
        HttpURLConnection c = (HttpURLConnection)new URL(url).openConnection();
        try {
            c.setConnectTimeout(3800); c.setReadTimeout(5000); c.setInstanceFollowRedirects(false);
            ReplayUserAgent.applyTo(c);
            c.setRequestProperty("Referer","https://live.bilibili.com/");
            if (c.getResponseCode()!=200 || c.getContentLength()>cap) throw new IOException("图片暂不可用");
            return read(c.getInputStream(),cap);
        } finally { c.disconnect(); }
    }
    private static void roomPack(JSONObject catalog, String room, boolean online, Context app) {
        if (room==null || !room.matches("[1-9][0-9]{0,15}")) return;
        android.content.SharedPreferences store = app.getSharedPreferences("emote_rooms",Context.MODE_PRIVATE);
        String key = "r"+room, value = store.getString(key,"{}");
        if (online && System.currentTimeMillis()-store.getLong(key+"-at",0)>86400000L) {
            try {
                byte[] response = fetch("https://api.live.bilibili.com/xlive/web-ucenter/v2/emoticon/GetEmoticons?platform=pc&room_id="+room,2*1024*1024);
                JSONObject data = new JSONObject(new String(response,StandardCharsets.UTF_8)).getJSONObject("data");
                JSONArray packs = data.getJSONArray("data"); JSONObject aliases = new JSONObject();
                for (int p=0;p<packs.length();p++) {
                    JSONArray items = packs.getJSONObject(p).optJSONArray("emoticons");
                    if (items==null) continue;
                    for (int j=0;j<items.length();j++) {
                        JSONObject item=items.getJSONObject(j); String label=item.optString("emoji"), url=clean(item.optString("url"));
                        if (!label.isEmpty() && label.length()<=100 && !url.isEmpty()) aliases.put(label,url);
                    }
                }
                if (aliases.length()>0) {
                    value=aliases.toString();
                    store.edit().putString(key,value).putLong(key+"-at",System.currentTimeMillis()).apply();
                }
            } catch (Exception ignored) { /* Bundled and observed aliases still work offline. */ }
        }
        try {
            JSONObject aliases = new JSONObject(value);
            for (Iterator<String> it=aliases.keys();it.hasNext();) {String token=it.next();catalog.put(token,aliases.getString(token));}
        } catch (JSONException ignored) {}
    }
    private void warm(int id,String room,JSONObject request) throws Exception {
        if (!cache.isDirectory() && !cache.mkdirs()) throw new IOException("无法建立表情缓存");
        boolean online = connected();
        JSONObject catalog = new JSONObject(new String(read(app.getAssets().open("emote-catalog.json"),1024*1024),StandardCharsets.UTF_8));
        boolean missing=false;
        for (Iterator<String> it=request.keys();it.hasNext();) {
            String label=it.next();
            if (request.optString(label).isEmpty() && !catalog.has(label)) {missing=true;break;}
        }
        if (missing) roomPack(catalog,room,online,app);
        Map<String,List<String>> aliases = new LinkedHashMap<>();
        for (Iterator<String> it=request.keys();it.hasNext();) {
            String key=it.next(), value=clean(request.optString(key));
            if (value.isEmpty()) value=clean(catalog.optString(key));
            if (!value.isEmpty()) aliases.computeIfAbsent(value,k->new ArrayList<>()).add(key);
        }
        if (id!=generation || closed) return;
        prune(cache);
        ExecutorService workers=Executors.newFixedThreadPool(4);
        CompletionService<String[]> done=new ExecutorCompletionService<>(workers);
        try {
            Iterator<String> iter=aliases.keySet().iterator();
            int active=0, processed=0; long lastPost=android.os.SystemClock.elapsedRealtime();
            JSONObject batch=new JSONObject();
            while ((iter.hasNext() || active>0) && generation==id && !closed) {
                while (active<4 && iter.hasNext()) {
                    String url=iter.next();
                    done.submit(()->new String[]{url,obtain(url,online,id)}); active++;
                }
                Future<String[]> f=done.poll(180,TimeUnit.MILLISECONDS);
                if (f==null) continue;
                active--; String[] item=f.get(); processed++;
                if (!item[1].isEmpty()) for (String key:aliases.get(item[0])) batch.put(key,item[1]);
                long now=android.os.SystemClock.elapsedRealtime();
                if (processed%12==0 || now-lastPost>360) {send(id,batch,false);batch=new JSONObject();lastPost=now;}
            }
            send(id,batch,true);
        } finally { workers.shutdownNow(); }
    }
    private String obtain(String url,boolean online,int id) {
        try {
            String digest=hash(url); File target=new File(cache,digest+".png");
            if (target.length()>0) {target.setLastModified(System.currentTimeMillis());return digest;}
            if (!online) return "";
            List<String> choices=new ArrayList<>(); Uri u=Uri.parse(url);
            if (u.getQuery()==null && !u.getPath().contains("@")) {
                String small=url+"@80h.webp"; choices.add(small);
                if (u.getHost().matches("i[012]\\.hdslb\\.com"))
                    choices.add(small.replace("://"+u.getHost()+"/","://"+("i0.hdslb.com".equals(u.getHost())?"i1":"i0")+".hdslb.com/"));
            }
            choices.add(url);
            for (String address:choices) {
                if (id!=generation || closed || Thread.currentThread().isInterrupted()) return "";
                try {
                    byte[] raw=fetch(address,2*1024*1024);
                    BitmapFactory.Options probe=new BitmapFactory.Options(); probe.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(raw,0,raw.length,probe);
                    if (probe.outWidth<=0 || probe.outHeight<=0 || (long)probe.outWidth*probe.outHeight>16777216) continue;
                    int w=probe.outWidth, h=probe.outHeight;
                    double scale=Math.min(1,Math.min((double)CACHE_HEIGHT/h,
                            Math.min((double)CACHE_SIDE/Math.max(w,h),Math.sqrt((double)CACHE_PIXELS/((long)w*h)))));
                    BitmapFactory.Options opts=new BitmapFactory.Options(); opts.inSampleSize=1;
                    while (opts.inSampleSize*2*scale<=1) opts.inSampleSize*=2;
                    Bitmap bmp=BitmapFactory.decodeByteArray(raw,0,raw.length,opts); if(bmp==null)continue;
                    Bitmap mini=Bitmap.createScaledBitmap(bmp,Math.max(1,(int)Math.round(w*scale)),
                            Math.max(1,(int)Math.round(h*scale)),true);
                    File temp=File.createTempFile("image-",".tmp",cache);
                    try {
                        try (OutputStream out=new FileOutputStream(temp)) {if (!mini.compress(Bitmap.CompressFormat.PNG,100,out)) continue;}
                        if (temp.renameTo(target) || target.length()>0) return digest;
                    } finally {temp.delete(); if(mini!=bmp)mini.recycle();bmp.recycle();}
                } catch (IOException ignored) {}
            }
        } catch (Exception ignored) {}
        return "";
    }
    private static void prune(File dir) {
        File[] files=dir.listFiles((d,n)->n.endsWith(".png")); if(files==null)return;
        long bytes=0; for(File f:files) bytes+=f.length();
        if(bytes<=96L*1024*1024)return;
        Arrays.sort(files,Comparator.comparingLong(File::lastModified));
        for(File f:files){long n=f.length();if(f.delete())bytes-=n;if(bytes<=80L*1024*1024)break;}
    }
    private void send(int id, JSONObject aliases, boolean finished) {
        if (id!=generation || closed)return;
        String json=JSONObject.quote(aliases.toString()).replace("\u2028","\\u2028").replace("\u2029","\\u2029");
        view.post(()->{if(!closed && id==generation)view.evaluateJavascript("window.replayEmoteBatch && replayEmoteBatch("+id+","+json+","+finished+")",null);});
    }
    WebResourceResponse imageResponse(Uri uri) {
        if (!"replay-assets.invalid".equals(uri.getHost())) return null;
        String name=uri.getLastPathSegment();
        if (name!=null && name.matches("[0-9a-f]{64}\\.png"))
            try {return new WebResourceResponse("image/png",null,new FileInputStream(new File(cache,name)));} catch(IOException ignored){}
        return new WebResourceResponse("text/plain","utf-8",new ByteArrayInputStream(new byte[0]));
    }
    @Override public void close(){closed=true;coordinator.shutdownNow();}

    static byte[] snapshot(Context app,File job,String payload) throws Exception {
        JSONObject root=new JSONObject(payload), opts=root.optJSONObject("options");
        if(opts!=null){
            opts.remove("_emoteDir");
            JSONObject files=opts.optJSONObject("emoteFiles");
            if(files!=null && files.length()>0){
                File folder=new File(job,"emotes"), source=new File(app.getFilesDir(),"emote-cache");
                if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("无法为压制任务保存表情");
                Set<String> copied=new HashSet<>();
                for(Iterator<String> it=files.keys();it.hasNext();){
                    String key=it.next(), hash=files.optString(key);
                    if(!HASH.matcher(hash).matches()){it.remove();continue;}
                    if(!copied.add(hash))continue;
                    File input=new File(source,hash+".png");
                    if(!input.isFile())throw new IOException("部分表情缓存已过期，请重新载入弹幕或使用文字压制");
                    byte[] bytes=read(new FileInputStream(input),384*1024);
                    try(OutputStream out=new FileOutputStream(new File(folder,hash+".png"))){out.write(bytes);}
                }
                opts.put("_emoteDir",folder.getCanonicalPath());
            }
        }
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }
    static void collectKeys(JSONObject files, JSONObject event, Set<String> required) {
        if (files == null || event == null) return;
        String text=event.optString("text"), url=event.optString("emoteUrl");
        if (!url.isEmpty() && files.has("@"+url)) required.add("@"+url);
        if (files.has(text)) required.add(text);
        if (text.indexOf('[')<0) return;
        Matcher token=TOKEN.matcher(text);
        while (token.find()) if (files.has(token.group())) required.add(token.group());
    }

    static Map<String,Bitmap> load(JSONObject opts,Set<String> required) {
        Map<String,Bitmap> result=new HashMap<>(), decoded=new HashMap<>();
        if(opts==null || required.isEmpty())return result;
        JSONObject files=opts.optJSONObject("emoteFiles"); String path=opts.optString("_emoteDir","");
        if(files==null || path.isEmpty())return result;
        BitmapFactory.Options scale=new BitmapFactory.Options(); scale.inSampleSize=1;
        Set<String> unique=new HashSet<>();
        for(String key:required) {
            String digest=files.optString(key);
            if(HASH.matcher(digest).matches()) unique.add(digest);
        }
        BitmapFactory.Options bounds=new BitmapFactory.Options(); bounds.inJustDecodeBounds=true;
        long pixels=0;
        for(String digest:unique) {
            BitmapFactory.decodeFile(new File(path,digest+".png").getPath(),bounds);
            if(bounds.outWidth>0 && bounds.outHeight>0) pixels+=(long)bounds.outWidth*bounds.outHeight;
        }
        long budget=Math.max(1024*1024,Runtime.getRuntime().maxMemory()/9);
        while (pixels*4/((long)scale.inSampleSize*scale.inSampleSize)>budget) scale.inSampleSize*=2;
        for(String k:required){
            String h=files.optString(k); if(!HASH.matcher(h).matches())continue;
            if(!decoded.containsKey(h)) decoded.put(h,BitmapFactory.decodeFile(new File(path,h+".png").getPath(),scale));
            if(decoded.get(h)!=null) result.put(k,decoded.get(h));
        }
        return result;
    }
    static List<Object> runs(String text,JSONObject event,Map<String,Bitmap> images) {
        String url=event.optString("emoteUrl");
        Bitmap whole=url.isEmpty() ? null : images.get("@"+url);
        if(whole==null) whole=images.get(text);
        if(whole!=null)return Collections.<Object>singletonList(whole);
        if(text.indexOf('[')<0)return Collections.emptyList();
        List<Object> parts=new ArrayList<>();
        Matcher match=TOKEN.matcher(text);int start=0;
        while(match.find()){
            Bitmap image=images.get(match.group()); if(image==null)continue;
            if(start<match.start())parts.add(text.substring(start,match.start()));
            parts.add(image);start=match.end();
        }
        if(start<text.length())parts.add(text.substring(start));
        return parts;
    }
}
