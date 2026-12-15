package io.github.bilirec.localplayer;

import org.json.JSONException;
import org.json.JSONObject;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ReplayTranslationProfile {
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "authorization","host","content-type","content-length","user-agent","accept","accept-encoding",
            "connection","proxy-connection","proxy-authorization","transfer-encoding","upgrade","expect","te","trailer",
            "cookie","content-encoding","keep-alive"));
    final String id, revision, name, endpoint, model, apiKey;
    final Map<String,String> headers;

    private ReplayTranslationProfile(String id, String revision, String name, String endpoint, String model,
                                     String apiKey, Map<String,String> headers) {
        this.id=id;
        this.revision=revision;
        this.name=text(name,40,"配置名称");
        this.endpoint=normalizeEndpoint(endpoint);
        this.model=text(model,256,"模型 ID");
        this.apiKey=headerValue(apiKey,8192,"API Key");
        this.headers=Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    }

    static ReplayTranslationProfile edit(JSONObject input,ReplayTranslationProfile old) {
        String endpoint=normalizeEndpoint(input.optString("address"));
        String model=text(input.optString("model"),256,"模型 ID");
        boolean sameEndpoint=old!=null && endpoint.equals(old.endpoint);
        String key=input.optString("key").trim(), rawHeaders=input.optString("headers");
        if (sameEndpoint && key.isEmpty() && !input.optBoolean("clearKey")) key=old.apiKey;
        Map<String,String> headers=sameEndpoint && rawHeaders.trim().isEmpty() && !input.optBoolean("clearHeaders")
                ? old.headers : parseHeaders(rawHeaders);
        boolean sameRoute=sameEndpoint && model.equals(old.model) && key.equals(old.apiKey) &&
                headers.equals(old.headers);
        return new ReplayTranslationProfile(old==null ? uuid() : old.id,sameRoute ? old.revision : uuid(),
                input.optString("name"),endpoint,model,key,headers);
    }

    static ReplayTranslationProfile restore(JSONObject saved) throws JSONException {
        String id=saved.getString("id"), revision=saved.getString("revision");
        if (!id.matches("[a-f0-9]{32}") || !revision.matches("[a-f0-9]{32}")) throw new JSONException("Invalid profile ID");
        JSONObject headerObject=saved.getJSONObject("headers");
        Map<String,String> headers=new LinkedHashMap<>();
        Iterator<String> names=headerObject.keys();
        while (names.hasNext()) {
            String name=names.next();
            headers.put(name,headerObject.getString(name));
        }
        return new ReplayTranslationProfile(id,revision,saved.getString("name"),saved.getString("endpoint"),
                saved.getString("model"),saved.getString("key"),headers);
    }

    String route() {return "custom-"+id+"-"+revision;}

    JSONObject describe() throws JSONException {
        return new JSONObject().put("id",id).put("route",route()).put("name",name).put("address",endpoint)
                .put("model",model).put("hasKey",!apiKey.isEmpty())
                .put("hasHeaders",!headers.isEmpty()).put("cleartext",endpoint.startsWith("http://"));
    }

    JSONObject serialize() throws JSONException {
        return new JSONObject().put("id",id).put("revision",revision).put("name",name).put("endpoint",endpoint)
                .put("model",model).put("key",apiKey).put("headers",new JSONObject(headers));
    }

    private static String uuid() {return UUID.randomUUID().toString().replace("-","");}

    static String normalizeEndpoint(String address) {
        address=address.trim();
        if (address.isEmpty() || address.length()>2048) throw new IllegalArgumentException("请填写有效的翻译服务地址。");
        URI uri;
        try {uri=new URI(address);}
        catch (URISyntaxException invalid) {throw new IllegalArgumentException("翻译服务地址格式不正确。");}
        String rawHost=uri.getHost();
        if (uri.getScheme()==null || rawHost==null || uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null
                || uri.getPort()==0 || uri.getPort()>65535 || uri.getRawAuthority().endsWith(":")) {
            throw new IllegalArgumentException("地址需包含主机名，且不能含账号、查询参数或锚点。");
        }
        String scheme=uri.getScheme().toLowerCase(Locale.ROOT), host=rawHost.toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !(scheme.equals("http") && privateHost(host))) {
            throw new IllegalArgumentException("公网翻译服务需使用 HTTPS。HTTP 支持本机和数字局域网地址。");
        }
        String path=uri.getRawPath();
        if (!uri.normalize().getRawPath().equals(path)) throw new IllegalArgumentException("请填写服务的最终请求路径。");
        for (String segment:uri.getPath().split("/")) {
            if (".".equals(segment) || "..".equals(segment)) throw new IllegalArgumentException("请填写服务的最终请求路径。");
        }
        while (path.endsWith("/")) path=path.substring(0,path.length()-1);
        if (!path.endsWith("/chat/completions")) {
            if (!path.endsWith("/v1")) path+="/v1";
            path+="/chat/completions";
        }
        int port=uri.getPort();
        return scheme+"://"+host+(port<0 || (scheme.equals("https") && port==443) ||
                (scheme.equals("http") && port==80) ? "" : ":"+port)+path;
    }

    private static boolean privateHost(String host) {
        if (host.equals("localhost")) return true;
        if (host.startsWith("[") && host.endsWith("]")) {
            String literal=host.substring(1,host.length()-1);
            if (!literal.contains(":") || !literal.matches("[a-f0-9:.]+")) return false;
            try {
                byte[] ip=InetAddress.getByName(literal).getAddress();
                if (ip.length==16) return literal.equals("::1") || InetAddress.getByAddress(ip).isLoopbackAddress()
                        || (ip[0]&254)==252 || ((ip[0]&255)==254 && (ip[1]&192)==128);
                if (ip.length==4) return privateV4(ip[0]&255,ip[1]&255);
            } catch (Exception invalid) {return false;}
            return false;
        }
        String[] parts=host.split("\\.",-1);
        if (parts.length!=4) return false;
        int[] ip=new int[4];
        for (int i=0;i<parts.length;i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) return false;
            ip[i]=Integer.parseInt(parts[i]);
            if (ip[i]>255) return false;
        }
        return privateV4(ip[0],ip[1]);
    }

    private static boolean privateV4(int first,int second) {
        return first==127 || first==10 || first==172 && second>=16 && second<=31
                || first==192 && second==168 || first==169 && second==254;
    }

    private static Map<String,String> parseHeaders(String raw) {
        Map<String,String> result=new LinkedHashMap<>();
        Set<String> names=new HashSet<>();
        for (String line:raw.split("\\r?\\n")) {
            if (line.trim().isEmpty()) continue;
            int colon=line.indexOf(':');
            if (colon<=0) throw new IllegalArgumentException("自定义请求头请按「名称: 值」填写。");
            String name=line.substring(0,colon).trim(), lower=name.toLowerCase(Locale.ROOT);
            if (!name.matches("[-!#$%&'*+.^_\\x60|~A-Za-z0-9]{1,100}") || RESERVED.contains(lower)) {
                throw new IllegalArgumentException("自定义请求头名称无效或属于连接保留字段。");
            }
            if (!names.add(lower)) throw new IllegalArgumentException("自定义请求头名称不能重复。");
            if (names.size()>20) throw new IllegalArgumentException("最多可添加 20 个自定义请求头。");
            result.put(name,headerValue(line.substring(colon+1).trim(),8192,"自定义请求头"));
        }
        return result;
    }

    private static String text(String value,int max,String label) {
        value=value.trim();
        if (value.isEmpty() || value.length()>max) throw new IllegalArgumentException("请填写有效的"+label+"。");
        for (int i=0;i<value.length();i++) {
            if (Character.isISOControl(value.charAt(i))) throw new IllegalArgumentException("请填写有效的"+label+"。");
        }
        return value;
    }

    private static String headerValue(String value,int max,String label) {
        if (value.length()>max) throw new IllegalArgumentException(label+"过长。");
        for (int i=0;i<value.length();i++) {
            if (value.charAt(i)<32 || value.charAt(i)>126) throw new IllegalArgumentException(label+"请使用单行 ASCII 字符。");
        }
        return value;
    }
}
