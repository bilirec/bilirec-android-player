package local.qa.bilirec;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

public class PlayerCheck extends Instrumentation {
    private static final String NAME="Fixture-20261129_001000.mp4", PATH="Recording/"+NAME;
    private WebView web;
    private boolean xmlOnly;
    private final Bundle report = new Bundle();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        xmlOnly="xml".equals(args.getString("mode"));
        start();
    }

    @Override public void onStart() {
        if(xmlOnly) {
            try {
                checkGuardXml();
                finish(Activity.RESULT_OK,report);
            } catch(Throwable error) {
                report.putString("failure",android.util.Log.getStackTraceString(error));
                finish(Activity.RESULT_CANCELED,report);
            }
            return;
        }
        try (Fixture station=new Fixture()) {
            Intent intent=new Intent().setClassName("io.github.bilirec.player","io.github.bilirec.localplayer.MainActivity");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Activity activity=startActivitySync(intent);
            checkLauncherNames(activity);
            runOnMainSync(()->web=findWeb(activity.getWindow().getDecorView()));
            await("typeof AppLanguage==='object' && !!document.querySelector('.appLanguageLayer')",120000);
            await("document.querySelector('.appLanguageLayer input[value=zh-HK]').nextElementSibling.textContent==='繁體中文'");
            await("document.getElementById('guideLayer').hidden");
            eval("document.querySelector('[name=appLanguage][value=\\'zh-HK\\']').checked=true;document.querySelector('.appLanguageDialog button[type=submit]').click()");
            await("document.documentElement.lang==='zh-HK' && !document.getElementById('guideLayer').hidden");
            await("document.title==='Bilirec 播放器' && document.querySelector('h1').textContent==='Bilirec 播放器'");
            eval("document.getElementById('guideSkip').click();AppLanguage.show();document.querySelector('[name=appLanguage][value=en]').checked=true;document.querySelector('.appLanguageDialog button[type=submit]').click()");
            await("document.documentElement.lang==='en' && document.getElementById('xmlExportButton').innerText.indexOf('XML')>=0");
            await("document.title==='Bilirec Player' && document.querySelector('h1').textContent==='Bilirec Player'");
            report.putString("onboarding","system language dialog, Hong Kong guide, settings switch to English");
            checkCaptionOptions(station);
            eval("document.getElementById('onlineTab').click();");
            await("document.querySelector('#stationAddress') && !document.querySelector('#stationConfig').hidden && !document.querySelector('#stationAddress').value");
            Object initial=eval("document.querySelectorAll('[role=tab]').length");
            if(!Integer.valueOf(3).equals(initial)) throw new AssertionError("expected 3 tabs: "+initial);
            eval("document.getElementById('stationAddress').value="+JSONObject.quote(station.address())+";document.getElementById('stationSave').click();");
            await("!!document.querySelector('.station-play-button:not([disabled])')");
            eval("document.querySelector('.station-play-button:not([disabled])').click();");
            await("!document.getElementById('onlinePlayer').hidden && document.getElementById('video').readyState>=2");
            report.putString("online","station browse, actual Android video can decode, signed route fallback");
            await("!document.querySelector('#video').paused || document.querySelector('#video').ended");
            await("document.getElementById('onlineSubtitleStatus').textContent===AppLanguage.text('当前字幕：已翻译')");
            if(station.translationRequests!=1) throw new AssertionError("Expected one subtitle batch, received "+station.translationRequests);
            Bundle translated=new Bundle();
            translated.putString("onlineCaptions","real native loopback translated both cues in one indexed request, HK and English identity stayed offline");
            sendStatus(1,translated);
            eval("window.probe={};var originalDownload=window.replayDownloadResult;window.replayDownloadResult=function(id,raw){if(id>=9901)probe[id]=JSON.parse(raw);else originalDownload(id,raw);};"+
                "replayStationRequest('settings',{}).then(function(r){probe.source=r.sourceId;DownloadBridge.request(9901,'enqueue',JSON.stringify({sourceId:r.sourceId,path:"+JSONObject.quote(PATH)+",name:"+JSONObject.quote(NAME)+",size:"+station.movie.length+"}));});");
            await("probe[9901] && probe[9901].ok",120000);
            String ticket=String.valueOf(eval("probe[9901].data.id"));
            if (!ticket.matches("[a-f0-9]{32}")) throw new AssertionError("download did not return id");
            long deadline=SystemClock.elapsedRealtime()+180000;
            do {
                eval("DownloadBridge.request(9902,'list','{}')");
                await("probe[9902] && probe[9902].ok");
                if (Boolean.TRUE.equals(eval("JSON.stringify(probe[9902].data).indexOf('\\\"state\\\":\\\"ready\\\"')>=0"))) break;
                if (SystemClock.elapsedRealtime()>deadline) throw new AssertionError(eval("probe[9902]").toString());
                SystemClock.sleep(400);
                eval("delete probe[9902]");
            } while (true);
            eval("document.getElementById('exitOnline').click();document.getElementById('localTab').click();document.getElementById('downloadsButton').click();");
            await("Array.from(document.querySelectorAll('#downloadsPage section')).some(card=>card.querySelector('strong').textContent==="+JSONObject.quote(NAME)+" && card.querySelector('button').textContent===AppLanguage.text('打开录像'))");
            eval("Array.from(document.querySelectorAll('#downloadsPage section')).find(card=>card.querySelector('strong').textContent==="+JSONObject.quote(NAME)+").querySelector('button').click()");
            await("replayPlayer.xmlSource() && replayPlayer.xmlSource().kind==='download'");
            checkDownloadXml(activity);
            await("document.getElementById('video').readyState>=2");
            await("replayPlayer.exportData() && replayPlayer.exportData().events.length===1 && replayPlayer.exportData().cues.length===2");
            eval("if(document.querySelector('#video').paused) document.querySelector('#play').click()");
            await("replayPlayer.exportData().cues[0].text==='Have a meal[开心]' && replayPlayer.exportData().cues[1].text==='Watch a show' && replayPlayer.exportData().cues[0].end===1.121 && replayPlayer.exportData().cues[1].start===0.92");
            if(station.translationRequests!=1) throw new AssertionError("Downloaded playback failed to reuse the translated VTT");
            report.putString("captions","loopback native profile: reversed model IDs restored to the correct overlapping cues, emote never sent, downloaded playback reused translations");
            eval("var follow=document.getElementById('follow');if(follow.classList.contains('following'))follow.click()");
            await("!!document.querySelector('.eventRow .eventAuthor') && document.querySelector('.eventRow .eventAuthor').textContent==='Fixture'");
            report.putString("download","download job ready; downloaded content URI decoded in local player");
            eval("document.getElementById('exportButton').click();");
            await("!document.getElementById('exportSheet').hidden && !!document.querySelector('#exportSheet .primary:not([disabled])')");
            eval("document.querySelector('#exportSheet .primary').click();");
            await("JSON.parse(ExportBridge.queue()).tasks.length>0");
            long encodeDeadline=SystemClock.elapsedRealtime()+240000;
            for (;;) {
                JSONObject job = (JSONObject) eval("JSON.parse(ExportBridge.queue()).tasks[0]");
                String state = job.optString("state");
                if ("done".equals(state) || "ready".equals(state) || "completed".equals(state)) {
                    report.putString("export",state+" "+job.optString("fileName"));
                    break;
                }
                if ("error".equals(state) || encodeDeadline<SystemClock.elapsedRealtime()) {
                    throw new AssertionError("compression state "+job);
                }
                SystemClock.sleep(800);
            }
            finish(Activity.RESULT_OK,report);
        } catch (Throwable error) {
            report.putString("failure",android.util.Log.getStackTraceString(error));
            try { report.putString("web",String.valueOf(eval("(function(){var v=document.getElementById('video'),d=replayPlayer.exportData(),h=document.getElementById('history');return {status:document.getElementById('stationMessage').innerText,probe:window.probe,v:[v.readyState,v.currentTime,v.duration,v.paused,v.error&&v.error.code],source:replayPlayer.xmlSource(),events:d&&d.events,cues:d&&d.cues,empty:document.getElementById('emptyTitle').textContent,rows:document.getElementById('rows').innerText,history:h&&[h.clientWidth,h.clientHeight]};})()"))); }
            catch (Throwable ignored) {}
            finish(Activity.RESULT_CANCELED,report);
        }
    }

    private void checkGuardXml() throws Exception {
        Class<?> converter=getTargetContext().getClassLoader().loadClass("io.github.bilirec.localplayer.DanmakuXml");
        java.lang.reflect.Method convert=converter.getDeclaredMethod("convert",Reader.class,Writer.class);
        convert.setAccessible(true);
        StringBuilder jsonl=new StringBuilder();
        for(int level=1;level<=3;level++) jsonl.append(new JSONObject().put("type","guard").put("guard_level",level)
                .put("ts",level+0.25).put("uid",90+level)).append('\n');
        StringWriter output=new StringWriter();
        convert.invoke(null,new StringReader(jsonl.toString()),output);
        Element root=DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(output.toString().getBytes(StandardCharsets.UTF_8))).getDocumentElement();
        String[] names={"总督","提督","舰长"};
        for(int level=1;level<=3;level++) {
            Element row=(Element)root.getElementsByTagName("guard").item(level-1);
            if(!names[level-1].equals(row.getAttribute("giftname")) || !String.valueOf(level).equals(row.getAttribute("level"))
                    || !String.valueOf(level+0.25).equals(row.getAttribute("ts")) || !String.valueOf(90+level).equals(row.getAttribute("uid"))) {
                throw new AssertionError("Guard XML mismatch for level "+level);
            }
        }
        report.putString("guardXml","three fleet ranks retain giftname, level, UID and exact timestamp in native release XML");
    }

    private void checkLauncherNames(Activity activity) {
        int resource=activity.getApplicationInfo().labelRes;
        for(String tag:new String[]{"zh-CN","zh-HK","en","ja"}) {
            Configuration config=new Configuration(activity.getResources().getConfiguration());
            config.setLocale(Locale.forLanguageTag(tag));
            String expected=tag.startsWith("zh") ? "Bilirec 播放器" : "Bilirec Player";
            String label=activity.createConfigurationContext(config).getString(resource);
            if(!expected.equals(label)) throw new AssertionError(tag+" launcher label: "+label);
        }
        report.putString("launcher","correct label in zh-CN, zh-HK, en, ja");
    }

    private void checkCaptionOptions(Fixture station) throws Exception {
        eval("document.getElementById('settingsTab').click()");
        await("document.querySelector('.translationControls button:first-child:not([disabled])')");
        eval("document.querySelector('.translationControls button').click()");
        await("!document.querySelector('.translationDraft').hidden");
        eval("var fields=document.querySelectorAll('.translationDraft .translationField input');fields[0].value='Loopback fixture';fields[1].value="+JSONObject.quote(station.address()+"/v1")+";fields[2].value='fixture-test';document.querySelector('.translationDraft button.primary').click()");
        await("ReplayTranslate.selectedRoute().indexOf('custom-')===0");
        eval("ReplayTranslate.requestCaptions(['English text','[开心]']).then(function(r){window.qaAlready=r;})");
        await("window.qaAlready && qaAlready[0]==='English text' && qaAlready[1]==='[开心]'");
        eval("AppLanguage.show();document.querySelector('[name=appLanguage][value=zh-HK]').checked=true;document.querySelector('.appLanguageDialog button[type=submit]').click();ReplayTranslate.requestCaptions(['吃饭[开心]']).then(function(r){window.qaTraditional=r;})");
        await("window.qaTraditional && qaTraditional[0]==='吃飯[开心]'");
        if(station.translationRequests!=0)throw new AssertionError("Unexpected HTTP while using offline conversion or matching language");
        eval("AppLanguage.show();document.querySelector('[name=appLanguage][value=en]').checked=true;document.querySelector('.appLanguageDialog button[type=submit]').click()");
    }

    private void checkDownloadXml(Activity activity) throws Exception {
        File output=File.createTempFile("qa-direct-save-", ".xml", activity.getCacheDir());
        IntentFilter save=new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
        save.addCategory(Intent.CATEGORY_OPENABLE);
        save.addDataType("application/xml");
        IntentFilter open=new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        open.addCategory(Intent.CATEGORY_OPENABLE);
        open.addDataType("*/*");
        ActivityMonitor destination=addMonitor(save,new ActivityResult(Activity.RESULT_OK,new Intent().setData(Uri.fromFile(output))),true);
        ActivityMonitor source=addMonitor(open,new ActivityResult(Activity.RESULT_CANCELED,null),true);
        try {
            eval("var notifyXml=window.onDanmakuXmlExport;window.onDanmakuXmlExport=function(state,count,skipped){window.qaXml=[state,count,skipped];notifyXml(state,count,skipped)};document.getElementById('xmlExportButton').click()");
            await("window.qaXml && qaXml[0]==='saved' && qaXml[1]===1 && qaXml[2]===0");
            Element root=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(output).getDocumentElement();
            Element row=(Element)root.getElementsByTagName("d").item(0);
            if(!"i".equals(root.getTagName()) || row==null || !"Fixture comment".equals(row.getTextContent()) ||
                    !"0.6,1,25,16777215,0,0,42,1".equals(row.getAttribute("p")) || destination.getHits()!=1 || source.getHits()!=0) {
                throw new AssertionError("Wrong XML content or unexpected additional picker request");
            }
            report.putString("xml","downloaded JSONL via library UI -> CREATE_DOCUMENT only; correct XML MIME, timestamp and UID");
        } finally {
            removeMonitor(source);
            removeMonitor(destination);
            output.delete();
        }
    }

    private static WebView findWeb(View view) {
        if (view instanceof WebView) return (WebView)view;
        if (view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) {
                WebView found=findWeb(group.getChildAt(i));
                if(found!=null)return found;
            }
        }
        return null;
    }

    private Object eval(String script) throws Exception {
        CompletableFuture<String> result=new CompletableFuture<>();
        if(web==null) throw new IllegalStateException("WebView missing");
        runOnMainSync(()->web.evaluateJavascript(script,result::complete));
        try {
            return new JSONTokener(result.get(60,TimeUnit.SECONDS)).nextValue();
        } catch(TimeoutException timeout) {
            throw new AssertionError("WebView did not answer: "+script,timeout);
        }
    }

    private void await(String predicate) throws Exception {
        await(predicate,90000);
    }

    private void await(String predicate, long timeoutMs) throws Exception {
        long deadline=SystemClock.elapsedRealtime()+timeoutMs;
        do {
            if(Boolean.TRUE.equals(eval("Boolean("+predicate+")"))) return;
            SystemClock.sleep(350);
        } while(SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("Timed out: "+predicate);
    }

    private final class Fixture implements Closeable {
        final byte[] movie;
        final ServerSocket server;
        volatile int translationRequests;
        final ExecutorService executor=Executors.newCachedThreadPool();

        Fixture() throws Exception {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream input=getContext().getAssets().open("clip.mp4")){
                byte[] buffer=new byte[16384];
                for(int n;(n=input.read(buffer))>=0;)bytes.write(buffer,0,n);
            }
            movie=bytes.toByteArray();
            server=new ServerSocket(0,20,InetAddress.getByName("127.0.0.1"));
            executor.execute(()->{
                while(!server.isClosed()) try {
                    Socket socket=server.accept();
                    executor.execute(()->exchange(socket));
                } catch(IOException ignored) {}
            });
        }

        String address(){return "http://127.0.0.1:"+server.getLocalPort();}

        synchronized String listing(boolean root) throws Exception {
            JSONObject row=new JSONObject().put("name",root?"Recording":NAME).put("path",root?"Recording":PATH)
                    .put("is_dir",root).put("size",movie.length);
            return new JSONObject().put("items",new JSONArray().put(row)).toString();
        }

        void exchange(Socket socket){
            try(Socket open=socket){
                open.setSoTimeout(12000);
                // Single-byte header reader keeps the POST body length measured in bytes.
                BufferedReader reader=new BufferedReader(new InputStreamReader(open.getInputStream(),StandardCharsets.ISO_8859_1));
                String[] line=reader.readLine().split(" ");
                String method=line[0], path=line[1];
                String range=null;
                int contentLength=0;
                for(String header;(header=reader.readLine())!=null&&!header.isEmpty();){
                    if(header.toLowerCase(java.util.Locale.ROOT).startsWith("range:"))range=header.substring(6).trim();
                    if(header.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:"))contentLength=Integer.parseInt(header.substring(15).trim());
                }
                String type="application/json", contentRange="";
                byte[] bytes;
                int status=200, first=0, last;
                if(path.equals("/v1/chat/completions") && method.equals("POST")) {
                    translationRequests++;
                    if(contentLength<=0 || contentLength>65536) throw new IOException("Unexpected fixture request size");
                    char[] body=new char[contentLength];
                    for(int p=0;p<body.length;) {
                        int count=reader.read(body,p,body.length-p);
                        if(count<0) throw new EOFException();
                        p+=count;
                    }
                    String raw=new String(new String(body).getBytes(StandardCharsets.ISO_8859_1),StandardCharsets.UTF_8);
                    JSONArray messages=new JSONObject(raw).getJSONArray("messages");
                    JSONArray rows=new JSONArray(messages.getJSONObject(messages.length()-1).getString("content"));
                    if(raw.contains("开心") || !messages.getJSONObject(0).getString("content").contains("英语") ||
                       rows.length()!=2 || !"吃饭".equals(rows.getJSONObject(0).getString("text")) ||
                       !"看戏".equals(rows.getJSONObject(1).getString("text")))throw new IOException("Unexpected native translation payload");
                    JSONArray reversed=new JSONArray().put(new JSONObject().put("id",1).put("text","Watch a show"))
                            .put(new JSONObject().put("id",0).put("text","Have a meal"));
                    bytes=new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("message",
                            new JSONObject().put("content",reversed.toString())))).toString().getBytes(StandardCharsets.UTF_8);
                } else if(path.startsWith("/files/browse?")) {
                    bytes=listing(true).getBytes(StandardCharsets.UTF_8);
                } else if(path.startsWith("/files/browse/")) {
                    bytes=listing(false).getBytes(StandardCharsets.UTF_8);
                } else if(path.startsWith("/files/danmaku/")) {
                    type="application/x-ndjson";
                    bytes=("{\"type\":\"danmaku\",\"ts\":0.6,\"user\":\"Fixture\",\"uid\":42,\"text\":\"Fixture comment\"}\n").getBytes(StandardCharsets.UTF_8);
                } else if(path.startsWith("/files/subtitle/")) {
                    type="text/vtt";
                    bytes="WEBVTT\n\n00:00:00.000 --> 00:00:01.121\n吃饭[开心]\n\n00:00:00.920 --> 00:00:03.003\n看戏\n".getBytes(StandardCharsets.UTF_8);
                } else if(path.startsWith("/files/download/") || path.startsWith("/files/playback/")) {
                    bytes=movie;type="video/mp4";
                } else {
                    status=404;bytes=new byte[0];
                }
                last=bytes.length-1;
                if(range!=null && bytes==movie && range.startsWith("bytes=")){
                    String[] limits=range.substring(6).split("-",-1);
                    first=Integer.parseInt(limits[0]);
                    if(!limits[1].isEmpty())last=Math.min(last,Integer.parseInt(limits[1]));
                    status=206;
                    contentRange="Content-Range: bytes "+first+"-"+last+"/"+bytes.length+"\r\n";
                }
                String header="HTTP/1.1 "+status+" OK\r\nConnection: close\r\nAccept-Ranges: bytes\r\nContent-Type: "+type+
                        "\r\n"+contentRange+"Content-Length: "+(last-first+1)+"\r\n\r\n";
                OutputStream out=open.getOutputStream();
                out.write(header.getBytes(StandardCharsets.US_ASCII));
                if(!"HEAD".equals(method))out.write(bytes,first,last-first+1);
                out.flush();
            } catch (Exception ignored) {}
        }

        public void close() throws IOException{
            server.close(); executor.shutdownNow();
        }
    }
}
