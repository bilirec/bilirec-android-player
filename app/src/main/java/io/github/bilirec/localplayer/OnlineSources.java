package io.github.bilirec.localplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class OnlineSources {
    private static final String KEY_ALIAS = "replay_station_login_v1";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int PAGE = 200;
    private static final int MAX_DOC = 2 * 1024 * 1024;
    private static final int MAX_SIDECAR = 32 * 1024 * 1024;
    private static final Pattern STAMP = Pattern.compile("([0-9]{8}_[0-9]{6})(?:-([0-9]{1,9}))?\\.[a-z0-9]+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern COOKIE = Pattern.compile("^[A-Za-z0-9._-]+$");
    private static final Pattern PRIVATE_IP = Pattern.compile(
            "(?:127|10)\\.(?:[0-9]{1,3}\\.){2}[0-9]{1,3}|"
                    + "192\\.168\\.[0-9]{1,3}\\.[0-9]{1,3}|"
                    + "172\\.(?:1[6-9]|2[0-9]|3[01])\\.[0-9]{1,3}\\.[0-9]{1,3}");
    private static final String DEFAULT_STATION_PORT = ":8080";
    private static final Pattern ADDRESS_SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*://");
    private static final Pattern LOCAL_AUTHORITY = Pattern.compile(
            "(?:localhost|(?:[0-9]{1,3}\\.){3}[0-9]{1,3}|\\[[0-9a-f:.]+\\])(:[0-9]{1,5})?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern UNBRACKETED_IPV6 = Pattern.compile("[0-9a-fA-F:.]*:[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");
    private final File playbackCache;
    private final WebView web;
    private final SharedPreferences preferences;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService sidecarWorker = Executors.newFixedThreadPool(2);
    private final ExecutorService durationWorker = Executors.newSingleThreadExecutor();
    private volatile boolean closed;
    private volatile Server session;
    private ReplayMediaGateway gateway;
    private volatile String onlineUrl;

    OnlineSources(Context context, WebView web) {
        playbackCache=context.getCacheDir();
        this.web = web;
        preferences = context.getSharedPreferences("stations", Context.MODE_PRIVATE);
    }

    @JavascriptInterface public void request(final int id, final String action, final String payload) {
        if (closed || id < 1 || action == null || payload == null || payload.length() > 24000) return;
        try {
            ExecutorService queue = worker;
            if ("duration".equals(action)) queue = durationWorker;
            else if ("events".equals(action) || "subs".equals(action) || "details".equals(action)
                    || "sidecarPresence".equals(action)) queue = sidecarWorker;
            queue.submit(() -> {
                JSONObject response = new JSONObject();
                try {
                    JSONObject args = new JSONObject(payload);
                    JSONObject result;
                    switch (action) {
                        case "settings":
                            result = publicConfig(config());
                            break;
                        case "connect":
                            result = loadStation(config());
                            break;
                        case "save":
                            Config saved = saveConfig(args);
                            response.put("savedConfig", publicConfig(saved));
                            result = loadStation(saved);
                            break;
                        case "browse":
                            Server listing = requireSession();
                            if (!listing.sourceId.equals(args.optString("sourceId"))) {
                                throw new StationError("站源已更换，请刷新录像列表");
                            }
                            result = browse(listing, args.optString("folder"), args.optString("month"));
                            break;
                        case "play":
                            Server selected = requireSession();
                            if (!selected.sourceId.equals(args.optString("sourceId"))) {
                                throw new StationError("站源已更换，请重新选择录像");
                            }
                            result = media(selected, args.optString("path"));
                            break;
                        case "details":
                            result = details(requireSession(), args.optString("path"), args.optString("sourceId"));
                            break;
                        case "events":
                        case "subs":
                        case "duration":
                        case "sidecarPresence":
                            Server current = requireSession();
                            String name = path(args.optString("path"));
                            boolean attachment = "sidecarPresence".equals(action);
                            if (!current.sourceId.equals(args.optString("sourceId")) || !(isMp4(name) || attachment && ReplayRecordingFormat.of(name) != null))
                                throw new StationError("请重新选择录像");
                            result = new JSONObject();
                            if ("duration".equals(action)) {
                                MediaTicket ticket = new MediaTicket(current,name,"playback");
                                double seconds = new ReplayMovieDuration(ticket,args.optLong("size")).seconds();
                                result.put("seconds",seconds);
                            } else if ("sidecarPresence".equals(action)) {
                                String slot = args.optString("slot");
                                if (!"events".equals(slot) && !"subs".equals(slot)) throw new StationError("配套文件类型无效");
                                String route = "events".equals(slot) ? "/files/danmaku/" : "/files/subtitle/";
                                result.put("state",sidecarPresence(current,route+encodedPath(name)));
                            } else {
                                String route = "events".equals(action) ? "/files/danmaku/" : "/files/subtitle/";
                                readSidecar(current,result,action,route+encodedPath(name));
                            }
                            break;
                        default:
                            throw new StationError("未识别的站源操作");
                    }
                    response.put("ok", true).put("data", result);
                } catch (Exception e) {
                    try {
                        response.put("ok", false).put("error", message(e))
                                .put("temporary",e instanceof IOException || e instanceof TransientStationError)
                                .put("connectionFailure",e instanceof TransientStationError ||
                                        (e instanceof IOException && !(e instanceof javax.net.ssl.SSLException)));
                    } catch (JSONException ignored) {}
                }
                answer(id,response);
            });
        } catch (RejectedExecutionException ignored) {
            // A destroyed activity drops its pending bridge callbacks.
        }
    }

    private void answer(int id,JSONObject response) {
        if (closed) return;
        final String value = JSONObject.quote(response.toString())
                .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        web.post(() -> {
            if (!closed) web.evaluateJavascript("window.stationNativeResult(" + id + "," + value + ")", null);
        });
    }

    synchronized void close() {
        closed = true;
        worker.shutdownNow();
        sidecarWorker.shutdownNow();
        durationWorker.shutdownNow();
        if (gateway != null) gateway.close();
    }

    synchronized ReplayMediaGateway.Source onlineAudioSource(String url) {
        return gateway==null ? null : gateway.onlineSource(url);
    }
    synchronized void closeOnlineVideoRequests(String url) {
        if (gateway!=null) gateway.closeOnlineRequests(url);
    }
    synchronized String onlineBufferState(String url,double time) {
        ReplayMediaGateway.Source source=onlineAudioSource(url);
        return source==null?"":source.bufferState(time);
    }
    synchronized long onlineReceivedBytes(String url) { return gateway==null ? -1 : gateway.onlineReceivedBytes(url); }

    private synchronized ReplayMediaGateway gateway() throws IOException {
        if (closed) throw new IOException("播放通道已关闭");
        if (gateway == null) gateway = new ReplayMediaGateway();
        return gateway;
    }

    synchronized String loopbackFile(File file) throws IOException {
        if (file == null || !file.isFile() || file.length() <= 0) throw new IOException("下载的录像不可用");
        return gateway().share(new ReplayMediaGateway.FileSource(file));
    }
    synchronized ReplayMediaGateway.Source videoSource(String url) {
        return gateway != null ? gateway.videoSource(url) : null;
    }

    synchronized void releaseLocalFile(String url) {
        if (gateway!=null) gateway.revokeLocal(url);
    }

    synchronized String shareLocalMedia(ReplayMediaGateway.LocalSource source) throws IOException {
        return gateway().share(source);
    }

    private static final class Config {
        final String address, room, user;
        Config(String address, String room, String user) {
            this.address = address;
            this.room = room;
            this.user = user;
        }
    }

    private Config config() {
        return config(preferences);
    }

    private static Config config(SharedPreferences preferences) {
        return new Config(preferences.getString("address", ""),
                preferences.getString("room", ""), preferences.getString("username", ""));
    }

    private static String sourceId(Config config) throws Exception {
        byte[] value = (config.address + "\n" + config.user)
                .getBytes(StandardCharsets.UTF_8);
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(value),
                Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING);
    }

    private JSONObject publicConfig(Config config) throws JSONException {
        String key;
        try { key = sourceId(config); } catch (Exception e) { throw new JSONException("无法识别站源"); }
        return new JSONObject().put("sourceId", key).put("address", config.address).put("room", config.room)
                .put("user", config.user)
                .put("hasPassword", preferences.contains("secret"));
    }

    private Config saveConfig(JSONObject args) throws Exception {
        String rawAddress = args.optString("address").trim();
        String address = rawAddress.isEmpty() ? "" : validateAddress(rawAddress);
        String room = args.optString("room").trim();
        boolean publicArchive = PublicArchive.isAddress(address);
        String user = publicArchive || address.isEmpty() ? "" : args.optString("user").trim();
        String password = publicArchive || address.isEmpty() ? "" : args.optString("password");
        Config previous = config();
        boolean sameAccount = previous.address.equals(address) && previous.user.equals(user);
        if (room.length() > 180) throw new StationError("主播名称或文件夹名太长");
        if (user.length() > 256 || password.length() > 2048) throw new StationError("登录信息太长");
        if (user.isEmpty() && !password.isEmpty()) throw new StationError("请填写录播站账号");
        if (!user.isEmpty() && password.isEmpty() && !(sameAccount && preferences.contains("secret"))) {
            throw new StationError("请填写录播站密码");
        }
        SharedPreferences.Editor edit = preferences.edit().putString("address", address).putString("room", room)
                .putString("username", user);
        if (user.isEmpty() || !sameAccount) edit.remove("secret");
        if (!password.isEmpty()) {
            try {
                edit.putString("secret", seal(password, address, user));
            } catch (Exception e) {
                throw new StationError("设备无法安全保存密码。请检查 Android 密钥库后重试");
            }
        }
        if (!edit.commit()) throw new StationError("无法保存站源设置");
        session = null;
        synchronized (this) { if (gateway != null) gateway.revokeOnlineSources(); }
        return new Config(address, room, user);
    }

    private JSONObject loadStation(Config config) throws Exception {
        if (config.address.isEmpty()) {
            return new JSONObject().put("config", publicConfig(config)).put("folders", new JSONArray());
        }
        Server server = session;
        if (server == null || !server.sourceId.equals(sourceId(config))) server = stationServer(preferences,config);
        JSONArray folders = matchFolders(server, config.room);
        if (folders.length() == 0 && !config.room.isEmpty())
            throw new StationError("站源没有找到「" + config.room + "」对应的主播文件夹");
        session = server;
        return new JSONObject().put("config", publicConfig(config)).put("folders", folders);
    }

    private static Server stationServer(SharedPreferences preferences,Config config) throws Exception {
        if (config.address.isEmpty()) throw new StationError("请先填写录播站地址");
        Server server;
        if (PublicArchive.isAddress(config.address)) {
            PublicArchive.Connection guest = PublicArchive.resolve();
            server = new Server(guest.address, guest.user, guest.password, sourceId(config));
        } else {
            String password;
            try { password = unseal(preferences, config); }
            catch (Exception failure) { throw new StationError("保存的密码无法解密。请重新输入并保存"); }
            server = new Server(config.address, config.user, password, sourceId(config));
        }
        if (!server.user.isEmpty()) server.login();
        return server;
    }

    private JSONArray matchFolders(Server server, String room) throws Exception {
        if (room.indexOf('/') >= 0) {
            // A full folder path also supports self-hosted sites with nested libraries.
            String folder = path(room);
            list(server, folder, 0, null);
            return new JSONArray().put(new JSONObject().put("name", folder).put("path", folder));
        }
        String route = "/files/browse?limit=200";
        if (!room.isEmpty()) route += "&search=" + encode(room);
        JSONArray items = listResponse(server, route);
        JSONArray folders = new JSONArray();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null || !item.optBoolean("is_dir")) continue;
            String name = item.optString("name");
            if (!name.toLowerCase(Locale.ROOT).contains(room.toLowerCase(Locale.ROOT))) continue;
            JSONObject folder = new JSONObject().put("name", name).put("path", path(item.optString("path", name)));
            folders.put(folder);
        }
        return folders;
    }

    private static JSONObject browse(Server server, String folder, String month) throws Exception {
        folder = path(folder);
        String monthEnd = null;
        if (!month.isEmpty()) {
            if (!month.matches("[1-9][0-9]{3}(0[1-9]|1[0-2])")) throw new StationError("请选择有效的月份");
            Calendar last = new GregorianCalendar(Integer.parseInt(month.substring(0,4)),
                    Integer.parseInt(month.substring(4)) - 1,1);
            monthEnd = month + String.valueOf(last.getActualMaximum(Calendar.DAY_OF_MONTH));
        }
        // The upstream API returns descending recording timestamps and segment numbers.
        // Reuse the first page for "latest month" and stop once older files are reached.
        String selectedMonth = month;
        LinkedHashMap<String,JSONObject> parts = new LinkedHashMap<>();
        for (int offset = 0; ; offset += PAGE) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("读取录像列表已中止");
            JSONArray items = list(server,folder,offset,monthEnd);
            boolean older = false;
            for (int i = 0; i < items.length(); i++) {
                JSONObject raw = items.optJSONObject(i);
                String target = recordingPath(raw,folder);
                if (target == null) continue;
                String name = raw.getString("name");
                Matcher stamp = STAMP.matcher(name);
                String time = stamp.find() ? stamp.group(1) : "";
                if (!time.isEmpty() && selectedMonth.isEmpty()) selectedMonth = time.substring(0,6);
                if (!selectedMonth.isEmpty() && !time.startsWith(selectedMonth)) {
                    if (!time.isEmpty() && time.substring(0,6).compareTo(selectedMonth) < 0) older = true;
                    continue;
                }
                String stem = target.substring(0,target.lastIndexOf('.'));
                boolean rawFile = !isMp4(name), recording = raw.optBoolean("is_recording") || raw.optBoolean("recording");
                JSONObject item = new JSONObject().put("name",name).put("path",target)
                        .put("timestamp",time).put("segment",!time.isEmpty() && stamp.group(2) != null
                                ? Integer.parseInt(stamp.group(2)) : 0)
                        .put("waiting",rawFile || recording).put("recording",recording)
                        .put("size",raw.optLong("size")).put("sourceId",server.sourceId);
                addCalendarFile(parts,stem,item);
            }
            if (items.length() < PAGE || older) break;
            if (offset >= 100000) throw new StationError("当前目录条目太多，请按月份读取");
        }
        List<JSONObject> rows = new ArrayList<>(parts.values());
        rows.sort((a,b) -> {
            int time = a.optString("timestamp").compareTo(b.optString("timestamp"));
            if (time != 0) return time;
            int segment = Integer.compare(a.optInt("segment"),b.optInt("segment"));
            return segment != 0 ? segment : a.optString("name").compareTo(b.optString("name"));
        });
        return new JSONObject().put("month",selectedMonth).put("items",new JSONArray(rows));
    }

    static void addCalendarFile(Map<String,JSONObject> parts,String stem,JSONObject item) throws JSONException {
        JSONObject previous = parts.get(stem);
        JSONArray originals = previous == null ? null : previous.optJSONArray("rawFiles");
        if (originals == null) originals = new JSONArray();
        JSONObject primary = previous;
        if (isMp4(item.optString("name"))) {
            primary = item;
        } else {
            for (int i = 0; i < originals.length(); i++) {
                if (item.optString("path").equals(originals.getJSONObject(i).optString("path"))) return;
            }
            originals.put(item);
            if (previous == null || !isMp4(previous.optString("name")) &&
                    previous.optBoolean("recording") && !item.optBoolean("recording")) {
                // Keep the row and its raw-file descriptors separate, so JSON has no cycle.
                primary = new JSONObject(item.toString());
            }
        }
        primary.put("rawFiles",originals);
        for (int i = 0; i < originals.length(); i++) {
            JSONObject raw = originals.getJSONObject(i);
            if (isFlv(raw.optString("name"))) primary.put("hasFlv",true).put("flv",raw);
        }
        parts.put(stem,primary);
    }

    static String recordingPath(JSONObject item,String folder) {
        if (item == null || item.optBoolean("is_dir")) return null;
        String name = item.optString("name");
        ReplayRecordingFormat format = ReplayRecordingFormat.of(name);
        if (format == null) return null;
        String mime = item.optString("mime_type",item.optString("mime",item.optString("content_type","")))
                .split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        String kind = item.optString("type","").toLowerCase(Locale.ROOT);
        if (!format.allowsMime(mime) || kind.equals("danmaku") || kind.equals("subtitle") || kind.equals("directory")) return null;
        try {
            String target = path(item.optString("path",folder + "/" + name));
            if (target.equals(name)) target = folder + "/" + name;
            return target.startsWith(folder + "/") && name.equals(title(target)) ? target : null;
        } catch (StationError invalid) { return null; }
    }

    static boolean isMp4(String name) {
        return ReplayRecordingFormat.of(name) == ReplayRecordingFormat.MP4;
    }

    static boolean isFlv(String name) {
        return ReplayRecordingFormat.of(name) == ReplayRecordingFormat.FLV;
    }

    private static JSONArray list(Server server, String folder, int offset, String monthEnd) throws Exception {
        String route = "/files/browse/" + encodedPath(folder) + "?only_media=true&limit=" + PAGE + "&offset=" + offset;
        if (monthEnd != null) route += "&start=" + monthEnd.substring(0,6) + "01_000000&end=" + monthEnd + "_235959";
        return listResponse(server, route);
    }

    private static JSONArray listResponse(Server server, String route) throws Exception {
        Reply reply = server.fetch("GET", route, null, MAX_DOC, "application/json", true);
        check(reply);
        JSONObject body = json(reply);
        JSONArray items = body.optJSONArray("items");
        if (items == null && body.has("items") && body.isNull("items")) return new JSONArray();
        if (items == null) throw new StationError("此地址未返回 Bilirec 文件列表，请填写后端 API 地址");
        return items;
    }

    private JSONObject media(Server server, String name) throws Exception {
        MediaTicket ticket = new MediaTicket(server,name,"playback");
        ReplayMediaGateway media = gateway();
        ticket.buffer.cacheDirectory=playbackCache;
        String url = media.share(ticket);
        media.revoke(onlineUrl);
        onlineUrl = url;
        return new JSONObject().put("url", url).put("title",title(name)).put("sourceId",server.sourceId);
    }

    private static JSONObject details(Server server,String name,String expectedSource) throws Exception {
        if (!server.sourceId.equals(expectedSource)) throw new StationError("站源已更换，请重新选择录像");
        if (ReplayRecordingFormat.of(name) == null) throw new StationError("请选择录像");
        String encoded = encodedPath(path(name));
        JSONObject result = new JSONObject();
        readSidecar(server,result,"events","/files/danmaku/" + encoded);
        readSidecar(server,result,"subs","/files/subtitle/" + encoded);
        return result;
    }

    static final class DownloadSpec {
        final String title, path;
        private final Server server;
        private final MediaTicket ticket;
        DownloadSpec(MediaTicket ticket,Server server,String path) {
            this.ticket = ticket;
            this.server = server;
            this.path = path;
            this.title = title(path);
        }
        HttpURLConnection open(long offset,String validator) throws IOException {
            return ticket.connection(offset > 0 ? "bytes=" + offset + "-" : null,validator);
        }
        JSONObject sidecars() throws Exception { return details(server,path,server.sourceId); }
    }

    static DownloadSpec prepareDownload(Context context,String selectedSource,String name,boolean probeVideo) throws Exception {
        SharedPreferences preferences = context.getSharedPreferences("stations",Context.MODE_PRIVATE);
        Config config = config(preferences);
        if (!sourceId(config).equals(selectedSource)) throw new StationError("站源已更换，请重新选择要下载的录像");
        Server server = stationServer(preferences,config);
        MediaTicket ticket = new MediaTicket(server,name,"download");
        if (probeVideo) ticket.probe();
        return new DownloadSpec(ticket,server,name);
    }

    private static String title(String name) { return name.substring(name.lastIndexOf('/') + 1); }

    private static void readSidecar(Server server, JSONObject media, String slot, String route) throws JSONException {
        try {
            Reply reply = server.fetch("GET", route, null, MAX_SIDECAR, "*/*", true);
            if (reply.code == 404) return;
            check(reply);
            media.put(slot, reply.text);
        } catch (Exception e) {
            media.put(slot + "Error", message(e));
        }
    }

    /** Inspect the same authenticated endpoint used to download the attachment, without reading its body. */
    private static String sidecarPresence(Server server,String route) throws Exception {
        Reply reply = server.fetch("HEAD",route,null,0,"*/*",true);
        if (reply.code == 404 || reply.code == 405 || reply.code == 501) {
            // Older deployments and proxies can allow GET but reject HEAD even for an existing file.
            reply = server.fetch("GET",route,null,0,"*/*",true);
        }
        if (reply.code == 404) return "absent";
        if (reply.code != 200 && reply.code != 206) return "unknown";
        for (Map.Entry<String,List<String>> h : reply.headers.entrySet()) {
            if ("Content-Type".equalsIgnoreCase(h.getKey())) {
                for (String value : h.getValue())
                    if (value.toLowerCase(Locale.ROOT).contains("text/html")) return "unknown";
            }
        }
        return "present";
    }

    private Server requireSession() throws StationError {
        if (session == null) throw new StationError("请先连接录播站");
        return session;
    }

    @JavascriptInterface public String normalizeAddress(String text) {
        if (text == null || text.length() > 1000) return "";
        try { return validateAddress(text); }
        catch (StationError invalid) { return ""; }
    }

    private static String validateAddress(String text) throws StationError {
        String value = text.trim().replaceAll("/+$", "");
        if (value.length() > 1000 || value.isEmpty()) throw new StationError("请输入录播站地址");
        if (!ADDRESS_SCHEME.matcher(value).find()) {
            int slash = value.indexOf('/');
            String authority = slash < 0 ? value : value.substring(0, slash);
            String basePath = slash < 0 ? "" : value.substring(slash);
            Matcher local = LOCAL_AUTHORITY.matcher(authority);
            if (local.matches()) {
                value = "http://" + authority + (local.group(1) == null ? DEFAULT_STATION_PORT : "") + basePath;
            } else if (UNBRACKETED_IPV6.matcher(authority).matches()) {
                value = "http://[" + authority + "]" + DEFAULT_STATION_PORT + basePath;
            } else {
                value = "https://" + value;
            }
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (Exception e) {
            throw new StationError("请输入有效的 https:// 站源地址");
        }
        validateTransport(uri);
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new StationError("站源只需后端地址，去掉问号和井号后面的内容");
        }
        return uri.toASCIIString();
    }

    private static void validateTransport(URI uri) throws StationError {
        String host = uri.getHost();
        String scheme = uri.getScheme();
        if (host == null || !"https".equals(scheme) && !"http".equals(scheme)
                || uri.getRawUserInfo() != null || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new StationError("请输入有效的录播站地址");
        }
        host = host.toLowerCase(Locale.ROOT);
        if ("http".equals(scheme) && !(host.equals("localhost") || host.equals("[::1]")
                || host.endsWith(".local") || PRIVATE_IP.matcher(host).matches()
                || uri.getPort() > 0 && (host.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}") || host.startsWith("[")))) {
            throw new StationError("公网域名请使用 HTTPS。数字 IP 加端口可使用 HTTP");
        }
    }

    static String path(String value) throws StationError {
        String clean = value.replaceAll("^/+|/+$", "");
        if (clean.isEmpty() || clean.length() > 8192) throw new StationError("录播文件路径无效");
        for (String part : clean.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf('\\') >= 0
                    || part.indexOf('\u0000') >= 0) throw new StationError("录播文件路径无效");
        }
        return clean;
    }

    private static String encodedPath(String raw) throws Exception {
        StringBuilder result = new StringBuilder();
        for (String part : raw.split("/")) {
            if (result.length() > 0) result.append('/');
            result.append(encode(part));
        }
        return result.toString();
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
    }

    private static JSONObject json(Reply reply) throws StationError {
        try {
            return new JSONObject(reply.text);
        } catch (JSONException e) {
            throw new StationError("站源返回了网页或无效数据，请填写 Bilirec 后端 API 地址");
        }
    }

    private static void check(Reply reply) throws StationError {
        if (successful(reply.code)) return;
        switch (reply.code) {
            case 401: throw new StationError("站源需要登录，或账号密码已经失效");
            case 403: throw new StationError("该账号没有读取此录播的权限");
            case 404: throw new StationError("此站找不到指定目录或录像");
            case 301: case 302: case 307: case 308:
                throw new StationError("站源要求重定向，请填写跳转后的正式 API 地址");
            case 408: case 429: case 502: case 503: case 504:
                throw new TransientStationError("录播站暂时繁忙（HTTP " + reply.code + "）");
            default: throw new StationError("录播站返回 HTTP " + reply.code);
        }
    }

    private static boolean successful(int status) { return status >= 200 && status < 300; }

    private static String message(Exception e) {
        if (e instanceof StationError) return e.getMessage();
        if (e instanceof java.net.SocketTimeoutException) return "连接录播站超时";
        if (e instanceof javax.net.ssl.SSLException) return "无法建立录播站的 HTTPS 连接，请检查端口和证书";
        if (e instanceof java.net.UnknownHostException) return "无法解析录播站地址，请检查网络或 DNS";
        if (e instanceof IOException) return "无法连接录播站，请检查地址和网络";
        return "录播站响应无法处理，请检查站源设置";
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (key != null || !create) return key;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return generator.generateKey();
    }

    private static byte[] aad(String address, String user) {
        return (address + "\n" + user).getBytes(StandardCharsets.UTF_8);
    }

    private static String seal(String plaintext, String address, String user) throws Exception {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(aad(address, user));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String unseal(SharedPreferences preferences,Config config) throws Exception {
        if (config.user.isEmpty()) return "";
        String secret = preferences.getString("secret", "");
        String[] parts = secret.split(":", -1);
        if (parts.length != 2) throw new StationError("请重新输入站源密码");
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.DEFAULT)));
        cipher.updateAAD(aad(config.address, config.user));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.DEFAULT)), StandardCharsets.UTF_8);
    }

    private static class StationError extends Exception {
        StationError(String message) { super(message); }
    }

    private static final class TransientStationError extends StationError {
        TransientStationError(String message) { super(message); }
    }

    private static final class Reply {
        final int code;
        final String text;
        final Map<String, List<String>> headers;
        Reply(int code, String text, Map<String, List<String>> headers) {
            this.code = code;
            this.text = text;
            this.headers = headers;
        }
    }

    /** An authenticated path stays in Java; the WebView sees only a short-lived loopback URL. */
    private static final class MediaTicket implements ReplayMediaGateway.Source {
        private final java.util.concurrent.atomic.AtomicLong received = new java.util.concurrent.atomic.AtomicLong();
        private final Server server;
        private final String encoded;
        private final String purpose;
        private final ReplayRecordingFormat format;
        private final String route;
        private URI target;
        private boolean signed;
        private long validUntil;
        private volatile long knownSize=-1;

        MediaTicket(Server server,String file,String purpose) throws Exception {
            this.server = server;
            this.purpose = purpose;
            route = "/files/" + purpose + "/";
            format = ReplayRecordingFormat.of(file);
            if (format == null || format != ReplayRecordingFormat.MP4 && !"download".equals(purpose)) throw new StationError("请选择可回放的 MP4");
            encoded = encodedPath(path(file));
        }

        private synchronized URI signedTarget(boolean renew) throws Exception {
            if (!renew && target != null && validUntil > android.os.SystemClock.elapsedRealtime()) return target;
            Reply request = server.fetch("POST","/files/presigned/" + encoded + "?ttl=1200&purpose=" + purpose,
                    "{}",MAX_DOC,"application/json",true);
            URI next = null;
            if (successful(request.code)) {
                String supplied = json(request).optString("url");
                if (!supplied.isEmpty()) {
                    URI base = new URI(server.base + "/");
                    URI candidate = supplied.startsWith("/files/") && !"/".equals(base.getRawPath())
                            ? new URI(server.base + supplied) : base.resolve(supplied);
                    String candidatePath = candidate.getRawPath();
                    if (candidatePath != null && candidatePath.contains(route) && candidate.getRawQuery() != null) {
                        validateTransport(candidate);
                        if (!sameOrigin(candidate,base) && !"https".equals(candidate.getScheme())) {
                            throw new StationError("站源提供的录像地址缺少安全连接");
                        }
                        next = candidate;
                    }
                }
            } else if (request.code != 404 && request.code != 405 && request.code != 403) {
                check(request);
            }
            signed = next != null;
            target = signed ? next : new URI(server.base + route + encoded);
            validUntil = android.os.SystemClock.elapsedRealtime() + 1_050_000;
            return target;
        }

        private static boolean sameOrigin(URI left,URI right) {
            int a = left.getPort() == -1 ? ("https".equals(left.getScheme()) ? 443 : 80) : left.getPort();
            int b = right.getPort() == -1 ? ("https".equals(right.getScheme()) ? 443 : 80) : right.getPort();
            return left.getScheme().equals(right.getScheme()) && left.getHost().equalsIgnoreCase(right.getHost()) && a == b;
        }

        private HttpURLConnection connect(URI uri,String range,String validator,boolean authenticate) throws Exception {
            URI origin = new URI(server.base);
            for (int attempt = 0; attempt < 4; attempt++) {
                validateTransport(uri);
                HttpURLConnection channel = (HttpURLConnection) uri.toURL().openConnection();
                try {
                    ReplayUserAgent.applyTo(channel);
                    channel.setInstanceFollowRedirects(false);
                    // Recover a stalled playback range while the player still has buffered frames.
                    boolean playback = "playback".equals(purpose);
                    channel.setConnectTimeout(playback ? 9000 : 14000);
                    channel.setReadTimeout(playback ? 12000 : 30000);
                    channel.setRequestProperty("Accept",format.mime + ",video/*;q=0.9,*/*;q=0.1");
                    channel.setRequestProperty("Accept-Encoding","identity");
                    if (range != null) channel.setRequestProperty("Range",range);
                    if (validator != null && validator.length() <= 400 && !validator.isEmpty() &&
                            validator.indexOf('\r') < 0 && validator.indexOf('\n') < 0) {
                        channel.setRequestProperty("If-Range",validator);
                    }
                    String token = server.token;
                    if (authenticate && sameOrigin(origin,uri) && !token.isEmpty()) {
                        channel.setRequestProperty("Cookie","jwtToken=" + token);
                    }
                    int code = channel.getResponseCode();
                    if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308) return channel;
                    String location = channel.getHeaderField("Location");
                    if (location == null) throw new StationError("站源返回了不完整的录像跳转地址");
                    URI next = uri.resolve(location);
                    validateTransport(next);
                    if (!sameOrigin(uri,next) && !"https".equals(next.getScheme())) {
                        throw new StationError("录像跳转地址缺少安全连接");
                    }
                    channel.disconnect();
                    uri = next;
                } catch (Exception error) {
                    channel.disconnect();
                    throw error;
                }
            }
            throw new StationError("录播站的录像地址跳转次数过多");
        }

        HttpURLConnection connection(String range,String validator) throws IOException {
            try {
                URI url;
                boolean useSignature;
                synchronized (this) { url = signedTarget(false); useSignature = signed; }
                HttpURLConnection channel = connect(url,range,validator,!useSignature);
                int status = channel.getResponseCode();
                if (useSignature && (status == 401 || status == 403 || status == 404)) {
                    channel.disconnect();
                    synchronized (this) { url = signedTarget(true); useSignature = signed; }
                    return connect(url,range,validator,!useSignature);
                }
                if (!useSignature && status == 401 && !server.user.isEmpty()) {
                    channel.disconnect();
                    server.login();
                    return connect(url,range,validator,true);
                }
                return channel;
            } catch (IOException error) {
                throw error;
            } catch (Exception error) {
                throw new IOException(message(error),error);
            }
        }

        void probe() throws Exception {
            HttpURLConnection channel = connection("bytes=0-" + (format.probeLength()-1),null);
            try {
                int status = channel.getResponseCode();
                if (status != 200 && status != 206) check(new Reply(status,"",channel.getHeaderFields()));
                if (!format.allowsMime(channel.getContentType())) throw new StationError("这个文件链接返回的内容不是视频");
                try (InputStream input = channel.getInputStream()) {
                    format.verifyHeader(input);
                }
            } finally { channel.disconnect(); }
        }

        @Override public ReplayMediaGateway.Reply open(String range,boolean head) throws IOException {
            ReplayMediaGateway.Reply reply=ReplayHttpStream.open(this::connection,range,head);
            long length=reply.representationSize();
            if (length>0) knownSize=length;
            return reply;
        }

        @Override public long knownSize() { return knownSize; }
        @Override public ReplayMediaGateway.Reply openAudioRange(String range) throws IOException {
            return ReplayHttpStream.openExact(this::connection,range);
        }
        // Only loopback playback opts into prefetch. Metadata, downloads, merged
        // streams and background audio keep their existing exact-range contracts.
        private final ReplayPlaybackBuffer buffer=new ReplayPlaybackBuffer(this);
        @Override public ReplayMediaGateway.Reply openPlayer(String range,boolean head)throws IOException{
            return buffer.open(range,head);
        }
        @Override public ReplayPlaybackBuffer playbackBuffer(){return buffer;}
        @Override public ReplayMediaGateway.Source resident(){return buffer.resident();}
        @Override public String bufferState(double time){return buffer.state(time);}
        @Override public void retired(){buffer.stop();}
        @Override public void recordReceivedBytes(int count) { received.addAndGet(count); }
        @Override public long receivedBytes() { return received.get(); }
    }

    private static final class Server {
        final String base, user, password, sourceId;
        volatile String token = "";

        Server(String base, String user, String password,String sourceId) {
            this.base = base;
            this.user = user;
            this.password = password;
            this.sourceId = sourceId;
        }

        synchronized void login() throws Exception {
            JSONObject data = new JSONObject().put("user", user).put("pass", password);
            Reply reply = fetch("POST", "/login", data.toString(), MAX_DOC, "application/json", false);
            if (reply.code == 401 || reply.code == 403) throw new StationError("录播站拒绝了账号或密码");
            check(reply);
            String received = "";
            for (Map.Entry<String, List<String>> h : reply.headers.entrySet()) {
                if (!"Set-Cookie".equalsIgnoreCase(h.getKey())) continue;
                for (String line : h.getValue()) {
                    String pair = line.split(";", 2)[0].trim();
                    if (pair.startsWith("jwtToken=")) received = pair.substring("jwtToken=".length());
                }
            }
            if (!COOKIE.matcher(received).matches()) throw new StationError("登录响应没有提供 Bilirec 会话");
            token = received;
        }

        Reply fetch(String method, String route, String body, int limit, String accept, boolean renew) throws Exception {
            // Retry once after a transient connection failure.
            boolean safe = "GET".equals(method) || "/login".equals(route) || route.startsWith("/files/presigned/");
            Reply reply;
            try {
                reply = exchange(method, route, body, limit, accept);
            } catch (java.net.SocketTimeoutException | java.net.SocketException e) {
                if (!safe) throw e;
                Thread.sleep(650);
                reply = exchange(method, route, body, limit, accept);
                safe = false;
            }
            if (safe && (reply.code == 502 || reply.code == 503 || reply.code == 504)) {
                Thread.sleep(650);
                reply = exchange(method, route, body, limit, accept);
            }
            if (renew && reply.code == 401 && !user.isEmpty()) {
                login();
                reply = exchange(method, route, body, limit, accept);
            }
            return reply;
        }

        private Reply exchange(String method, String route, String body, int limit, String accept) throws Exception {
            HttpURLConnection connection = (HttpURLConnection) new URI(base + route).toURL().openConnection();
            try {
                ReplayUserAgent.applyTo(connection);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod(method);
                connection.setConnectTimeout(14000);
                connection.setReadTimeout(24000);
                connection.setRequestProperty("Accept", accept);
                if (!token.isEmpty()) connection.setRequestProperty("Cookie", "jwtToken=" + token);
                if (body != null) {
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    connection.setFixedLengthStreamingMode(bytes.length);
                    try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
                }
                int status = connection.getResponseCode();
                String text = "";
                if ("application/json".equals(accept) && successful(status)) {
                    String contentType = connection.getContentType();
                    if (contentType != null && contentType.toLowerCase(Locale.ROOT).contains("text/html")) {
                        throw new StationError("此地址是网页入口，请填写 Bilirec 后端 API 地址");
                    }
                }
                if (limit > 0 && !"HEAD".equals(method) && successful(status) && status != 204) {
                    try (InputStream in = connection.getInputStream();
                         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[16384];
                        int n;
                        while ((n = in.read(buffer)) != -1) {
                            if (out.size() > limit - n) throw new StationError("文件太大，无法在手机上一次读取");
                            out.write(buffer, 0, n);
                        }
                        text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                    }
                }
                return new Reply(status, text, connection.getHeaderFields());
            } finally {
                connection.disconnect();
            }
        }
    }
}
