package io.github.bilirec.localplayer;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keeps a single player request alive across a transient upstream disconnect. */
final class ReplayHttpStream {
    interface Connection { HttpURLConnection open(String range,String validator) throws IOException; }
    private static final Pattern SPAN = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final Pattern REQUEST = Pattern.compile("bytes=(\\d*)-(\\d*)");

    static ReplayMediaGateway.Reply open(Connection source,String range,boolean head) throws IOException {
        return open(source,range,head,true);
    }

    static ReplayMediaGateway.Reply openExact(Connection source,String range) throws IOException {
        if (range==null || !range.matches("bytes=[0-9]+-[0-9]+")) throw new IOException("音轨必须按精确范围读取");
        return open(source,range,false,false);
    }

    private static ReplayMediaGateway.Reply open(Connection source,String range,boolean head,boolean recover) throws IOException {
        String requested = head && range == null ? "bytes=0-0" : range;
        HttpURLConnection channel = recover ? connect(source,requested,null) : source.open(requested,null);
        boolean handedOff = false;
        try {
            int status = channel.getResponseCode();
            String span = channel.getHeaderField("Content-Range");
            if (status == 416) return new ReplayMediaGateway.Reply(416,0,
                    span != null && span.matches("bytes \\*/\\d+") ? span : null,null);
            if (status != 200 && status != 206 || !videoResponse(channel))
                throw new IOException("站源未返回 MP4");
            long first = 0, length = channel.getContentLengthLong(), total = length;
            if (status == 206) {
                Matcher m = SPAN.matcher(span == null ? "" : span);
                if (!m.matches()) throw new IOException("站源返回的字节范围无效");
                first = number(m.group(1));
                long last = number(m.group(2));
                total = number(m.group(3));
                if (first > last || last >= total || (length >= 0 && length != last-first+1)
                        || !matches(requested,first,last,total))
                    throw new IOException("站源返回的字节范围与请求不符");
                length = last-first+1;
            } else {
                span = null;
                if (requested != null && !requested.equals("bytes=0-") && !(head && range == null))
                    throw new IOException("录播站不支持所请求的跳播位置");
            }
            if (head) return new ReplayMediaGateway.Reply(range == null ? 200 : status,
                    range == null ? total : length,range == null ? null : span,null);
            Body body = new Body(source,channel,first,length,total,recover);
            handedOff = true;
            return new ReplayMediaGateway.Reply(status,length,span,body,body.validator);
        } finally {
            if (!handedOff) channel.disconnect();
        }
    }

    static boolean videoResponse(HttpURLConnection channel) {
        String mime = channel.getContentType();
        if (mime == null) return true;
        mime = mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        return mime.startsWith("video/") || mime.equals("application/mp4") || mime.equals("application/octet-stream");
    }

    private static HttpURLConnection connect(Connection source,String range,String validator) throws IOException {
        for (int attempt=0;;attempt++) {
            HttpURLConnection channel = null;
            try {
                channel = source.open(range,validator);
                int status = channel.getResponseCode();
                if (attempt == 0 && (status == 408 || status == 500 || status == 502 || status == 503 || status == 504)) {
                    channel.disconnect();
                    continue;
                }
                return channel;
            } catch (IOException e) {
                if (channel != null) channel.disconnect();
                if (attempt > 0 || !(e instanceof SocketException || e instanceof SocketTimeoutException
                        || e instanceof EOFException)) throw e;
            }
        }
    }

    private static long number(String value) throws IOException {
        try { return Long.parseLong(value); }
        catch (NumberFormatException invalid) { throw new IOException("录像字节范围过大",invalid); }
    }

    private static boolean matches(String range,long first,long last,long total) throws IOException {
        if (range == null) return first == 0 && last == total-1;
        Matcher m = REQUEST.matcher(range);
        if (!m.matches()) return false;
        if (m.group(1).isEmpty()) return !m.group(2).isEmpty() &&
                first == Math.max(0,total-number(m.group(2))) && last == total-1;
        return first == number(m.group(1)) &&
                last == (m.group(2).isEmpty() ? total-1 : Math.min(total-1,number(m.group(2))));
    }

    private static String validator(HttpURLConnection channel) {
        String tag = channel.getHeaderField("ETag");
        if (tag != null && tag.startsWith("\"")) return tag;
        return channel.getHeaderField("Last-Modified");
    }

    private static final class Body extends InputStream {
        final Connection source;
        final long end,total;
        final String validator;
        final boolean recover;
        long position;
        long lastRecovery;
        int retries;
        HttpURLConnection channel;
        InputStream input;
        boolean closed;
        Body(Connection source,HttpURLConnection channel,long first,long length,long total,boolean recover) throws IOException {
            this.source=source; this.channel=channel; this.position=first; this.total=total; this.recover=recover;
            this.end=length < 0 ? -1 : first+length; this.validator=recover ? validator(channel) : null;
            lastRecovery=first;
            input=channel.getInputStream();
        }
        @Override public int read() throws IOException {
            byte[] b=new byte[1];
            return read(b,0,1) < 0 ? -1 : b[0]&255;
        }
        @Override public int read(byte[] b,int off,int len) throws IOException {
            if (len==0) return 0;
            if (position==end) return -1;
            for (;;) {
                if (closed) throw new IOException("读取已结束");
                try {
                    int n=input.read(b,off,end < 0 ? len : (int)Math.min(len,end-position));
                    if (n >= 0) { position+=n; return n; }
                    if (end < 0) return -1;
                    throw new EOFException("录像传输提前中断");
                } catch (IOException e) {
                    if (position-lastRecovery >= 1024*1024) retries=0;
                    if (end < 0 || validator == null || validator.isEmpty() || retries++ >= 3 || closed) throw e;
                    lastRecovery=position;
                    release();
                    String range="bytes="+position+"-"+(end-1);
                    channel=connect(source,range,validator);
                    String expected="bytes "+position+"-"+(end-1)+"/"+total;
                    if (channel.getResponseCode()!=206 || !expected.equals(channel.getHeaderField("Content-Range"))
                            || !validator.equals(validator(channel)) || !videoResponse(channel)) {
                        channel.disconnect();
                        throw new IOException("录像在重连时发生变化，请重新打开");
                    }
                    input=channel.getInputStream();
                }
            }
        }
        private void release() {
            channel.disconnect();
            try { input.close(); } catch (IOException ignored) { }
        }
        @Override public void close() {
            if (closed) return;
            closed=true;
            if (recover || position!=end) release();
            else {
                // A completed exact range can return its connection to the HTTP pool.
                try { input.close(); } catch (IOException ignored) {}
            }
        }
    }
}
