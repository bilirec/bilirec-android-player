package io.github.bilirec.localplayer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ranged MP4 transport for both the WebView and Android's legacy native media stack. */
final class ReplayMediaGateway implements AutoCloseable {
    private static final String ONLINE_ROUTE = "/replay-stream/";
    private static final String LOCAL_ROUTE = "/replay-local/";
    private static final Pattern RANGE = Pattern.compile("bytes=([0-9]*)-([0-9]*)");
    private static final int MAX_LINE = 8192;
    private static final int MAX_ROUTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ServerSocket listener;
    private final String authority;
    private final Set<Socket> active = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final ConcurrentHashMap<Socket,String> activeRoutes = new ConcurrentHashMap<>();
    private final LinkedHashMap<String, Source> sources = new LinkedHashMap<>();
    private final ThreadPoolExecutor readers = new ThreadPoolExecutor(3, 4, 20, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(6), task -> {
                Thread thread = new Thread(task, "Replay Media Reader");
                thread.setDaemon(true);
                return thread;
            });

    interface Source {
        Reply open(String range, boolean head) throws IOException;
        default Reply openAudioRange(String range) throws IOException { return open(range,false); }
        default Reply openPlayer(String range,boolean head) throws IOException {return open(range,head);}
        default void retired() {}
        default ReplayPlaybackBuffer playbackBuffer(){return null;}
        default Source resident(){return null;}
        default String bufferState(double time){return "";}
        default String contentType() { return "video/mp4"; }
        default long knownSize() { return -1; }
        default void recordReceivedBytes(int count) {}
        default long receivedBytes() { return -1; }
    }

    abstract static class Metered extends InputStream {}

    static final class Reply implements AutoCloseable {
        final int status;
        final long length;
        final String contentRange;
        final InputStream body;
        final String validator;
        Reply(int status,long length,String contentRange,InputStream body) {
            this(status,length,contentRange,body,null);
        }
        Reply(int status,long length,String contentRange,InputStream body,String validator) {
            this.validator=validator;
            this.status = status;
            this.length = length;
            this.contentRange = contentRange;
            this.body = body;
        }
        long representationSize() {
            if (status==200) return length;
            if (contentRange==null) return -1;
            int slash=contentRange.lastIndexOf('/');
            if (slash<0) return -1;
            try { return Long.parseLong(contentRange.substring(slash+1)); }
            catch (NumberFormatException invalid) { return -1; }
        }
        @Override public void close() throws IOException {
            if (body != null) body.close();
        }
    }

    ReplayMediaGateway() throws IOException {
        listener = new ServerSocket(0, 8, InetAddress.getByAddress(new byte[]{127,0,0,1}));
        authority = "127.0.0.1:" + listener.getLocalPort();
        readers.allowCoreThreadTimeOut(true);
        Thread accept = new Thread(this::accept, "Replay Media Gateway");
        accept.setDaemon(true);
        accept.start();
    }

    synchronized String share(Source source) throws IOException {
        if (listener.isClosed()) throw new IOException("在线播放通道已关闭");
        byte[] random = new byte[18];
        RANDOM.nextBytes(random);
        StringBuilder token = new StringBuilder(36);
        for (byte b : random) {
            token.append(Character.forDigit((b >> 4) & 15, 16));
            token.append(Character.forDigit(b & 15, 16));
        }
        String suffix;
        switch (source.contentType()) {
            case "audio/wav": suffix=".wav"; break;
            case "audio/mpeg": suffix=".mp3"; break;
            case "audio/mp4": suffix=".m4a"; break;
            default: suffix=".mp4"; break;
        }
        String route = (source instanceof LocalSource ? LOCAL_ROUTE : ONLINE_ROUTE) + token + suffix;
        sources.put(route, source);
        while (sources.size() > MAX_ROUTES) sources.remove(sources.keySet().iterator().next()).retired();
        return "http://" + authority + route;
    }

    synchronized boolean ownsVideoUrl(String url) {
        return videoSource(url) != null;
    }

    synchronized Source videoSource(String url) {
        if (url == null || listener.isClosed()) return null;
        String prefix = "http://" + authority + "/";
        if (!url.startsWith(prefix) || !url.endsWith(".mp4")) return null;
        Source source = sources.get(url.substring(prefix.length() - 1));
        return source != null && "video/mp4".equals(source.contentType()) ? source : null;
    }

    synchronized void revoke(String url) {
        revoke(url,ONLINE_ROUTE);
    }
    synchronized void revokeLocal(String url) {
        revoke(url,LOCAL_ROUTE);
    }
    private void revoke(String url,String routeType) {
        String prefix = "http://" + authority;
        if (url == null || !url.startsWith(prefix + routeType)) return;
        String route = url.substring(prefix.length());
        Source old=sources.remove(route);
        if(old!=null)old.retired();
        closeRoute(route);
    }

    synchronized void revokeOnlineSources() {
        sources.values().removeIf(source -> {
            if(source instanceof LocalSource)return false;
            source.retired();
            return true;
        });
        for (String route : activeRoutes.values()) {
            if (route.startsWith(ONLINE_ROUTE)) closeRoute(route);
        }
    }

    private synchronized Source find(String route) { return sources.get(route); }

    synchronized boolean ownsOnlineUrl(String url) {
        return ownsUrl(url, ONLINE_ROUTE);
    }

    synchronized Source onlineSource(String url) {
        String origin="http://"+authority;
        return ownsOnlineUrl(url) ? sources.get(url.substring(origin.length())) : null;
    }

    synchronized void closeOnlineRequests(String url) {
        if (ownsOnlineUrl(url)) closeRoute(url.substring(("http://"+authority).length()));
    }

    synchronized boolean ownsLocalUrl(String url) {
        return ownsUrl(url, LOCAL_ROUTE);
    }

    synchronized long onlineReceivedBytes(String url) {
        if (!ownsUrl(url, ONLINE_ROUTE)) return -1;
        Source source = sources.get(url.substring(("http://"+authority).length()));
        return source.receivedBytes();
    }

    private boolean ownsUrl(String url, String routeType) {
        String origin="http://"+authority;
        return url!=null && url.startsWith(origin+routeType) && sources.containsKey(url.substring(origin.length()));
    }

    private void closeRoute(String route) {
        activeRoutes.forEach((client,used) -> {
            if (used.equals(route)) {
                try { client.close(); } catch (IOException ignored) {}
            }
        });
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket client = listener.accept();
                client.setSoTimeout(7000);
                active.add(client);
                try { readers.execute(() -> serve(client)); }
                catch (RejectedExecutionException overflow) {
                    active.remove(client);
                    client.close();
                }
            } catch (IOException stopped) {
                if (!listener.isClosed()) close();
            }
        }
    }

    private void serve(Socket socket) {
        try (Socket client = socket;
             InputStream input = new BufferedInputStream(client.getInputStream());
             OutputStream output = new BufferedOutputStream(client.getOutputStream(),32768)) {
            String first = line(input);
            if (first == null) return;
            String[] request = first.split(" ",3);
            if (request.length != 3 || !(request[0].equals("GET") || request[0].equals("HEAD")) ||
                    !(request[2].equals("HTTP/1.1") || request[2].equals("HTTP/1.0"))) {
                head(output,405,0,null);
                return;
            }
            String range = null, host = null;
            int characters = first.length();
            for (String header; (header = line(input)) != null && !header.isEmpty();) {
                characters += header.length();
                if (characters > MAX_LINE) throw new IOException("Media request headers exceed limit");
                int delimiter = header.indexOf(':');
                if (delimiter < 0) continue;
                String key = header.substring(0,delimiter).trim().toLowerCase(Locale.ROOT);
                if (key.equals("range")) range = header.substring(delimiter + 1).trim();
                if (key.equals("host")) host = header.substring(delimiter + 1).trim();
            }
            Source source = null;
            if (authority.equals(host)) {
                activeRoutes.put(client,request[1]);
                source = find(request[1]);
            }
            if (source == null) {
                head(output,404,0,null);
                return;
            }
            if (range != null && !validRange(range)) {
                head(output,416,0,null);
                return;
            }
            boolean onlyHeaders = request[0].equals("HEAD");
            Reply reply;
            try { reply = source.openPlayer(range,onlyHeaders); }
            catch (IOException failure) {
                head(output,502,0,null);
                return;
            }
            try (Reply data = reply) {
                head(output,data.status,data.length,data.contentRange,source.contentType());
                if (!onlyHeaders && data.body != null) {
                    byte[] buffer = new byte[65536];
                    long remaining = data.length;
                    while (remaining != 0 && !client.isClosed()) {
                        int limit = remaining < 0 ? buffer.length : (int)Math.min(remaining, buffer.length);
                        int n = data.body.read(buffer,0,limit);
                        if (n < 0) break;
                        if (n == 0) continue;
                        if(!(data.body instanceof Metered))source.recordReceivedBytes(n);
                        output.write(buffer,0,n);
                        // A pending upstream read must not hold the last partial block.
                        if(data.body instanceof Metered && n<32768)output.flush();
                        if (remaining > 0) remaining -= n;
                    }
                    output.flush();
                }
            }
        } catch (IOException stopped) {
            // A seek or tab change can close the old request during a read.
        } finally {
            active.remove(socket);
            activeRoutes.remove(socket);
        }
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(96);
        for (;;) {
            int next = input.read();
            if (next < 0) return null;
            if (next == '\n') return new String(bytes.toByteArray(),StandardCharsets.US_ASCII);
            if (bytes.size() >= MAX_LINE || (next < 32 && next != '\r' && next != '\t') || next >= 127) {
                throw new IOException("Invalid media request header");
            }
            if (next != '\r') bytes.write(next);
        }
    }

    private static boolean validRange(String value) {
        Matcher m = RANGE.matcher(value);
        return value.length() <= 55 && m.matches() && !(m.group(1).isEmpty() && m.group(2).isEmpty());
    }

    private static void head(OutputStream output, int status, long length, String range) throws IOException {
        head(output,status,length,range,"video/mp4");
    }

    private static void head(OutputStream output, int status, long length, String range, String type) throws IOException {
        String reason;
        switch (status) {
            case 200: reason = "OK"; break;
            case 206: reason = "Partial Content"; break;
            case 405: reason = "Method Not Allowed"; break;
            case 416: reason = "Range Not Satisfiable"; break;
            case 502: reason = "Bad Gateway"; break;
            default: status = 404; reason = "Not Found"; break;
        }
        String headers = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Connection: close\r\nCache-Control: no-store\r\nAccept-Ranges: bytes\r\n"
                + "Content-Type: " + type + "\r\nX-Content-Type-Options: nosniff\r\n"
                + (length >= 0 ? "Content-Length: " + length + "\r\n" : "")
                + (range != null ? "Content-Range: " + range + "\r\n" : "") + "\r\n";
        output.write(headers.getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    static abstract class LocalSource implements Source {
        abstract long size();
        abstract InputStream openAt(long offset) throws IOException;

        @Override public Reply open(String range,boolean head) throws IOException {
            long size = size();
            if (size <= 0) return new Reply(404,0,null,null);
            long from = 0, end = size - 1;
            if (range != null) {
                Matcher m = RANGE.matcher(range);
                if (!m.matches()) return unsatisfiable(size);
                try {
                    if (m.group(1).isEmpty()) {
                        long suffix = Long.parseLong(m.group(2));
                        if (suffix == 0) return unsatisfiable(size);
                        from = Math.max(0,size - suffix);
                    } else {
                        from = Long.parseLong(m.group(1));
                        if (!m.group(2).isEmpty()) end = Math.min(end,Long.parseLong(m.group(2)));
                    }
                } catch (NumberFormatException invalid) { return unsatisfiable(size); }
                if (from > end) return unsatisfiable(size);
            }
            String contentRange = range == null ? null : "bytes " + from + "-" + end + "/" + size;
            return new Reply(range == null ? 200 : 206,end - from + 1,contentRange,
                    head ? null : openAt(from));
        }

        private static Reply unsatisfiable(long length) {
            return new Reply(416,0,"bytes */" + length,null);
        }
    }

    static class FileSource extends LocalSource {
        private final File file;
        FileSource(File file) { this.file = file; }
        File file() { return file; }
        @Override long size() { return file.isFile() ? file.length() : 0; }
        @Override InputStream openAt(long from) throws IOException {
            RandomAccessFile data = new RandomAccessFile(file,"r");
            try { data.seek(from); }
            catch (IOException failed) { data.close(); throw failed; }
            return new InputStream() {
                @Override public int read() throws IOException { return data.read(); }
                @Override public int read(byte[] bytes,int off,int length) throws IOException {
                    return data.read(bytes,off,length);
                }
                @Override public void close() throws IOException { data.close(); }
            };
        }
    }

    @Override public void close() {
        try { listener.close(); } catch (IOException ignored) {}
        readers.shutdownNow();
        for (Socket client : active) {
            try { client.close(); } catch (IOException ignored) {}
        }
        active.clear();
        activeRoutes.clear();
        synchronized (this) { for(Source source:sources.values())source.retired(); sources.clear(); }
    }
}
