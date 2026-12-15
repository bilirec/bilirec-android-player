package io.github.bilirec.localplayer;

import java.io.*;
import java.util.Arrays;

/** Non-seekable FLV input to a seekable local MP4, without decoding or changing media packets. */
final class ReplayFlvRemux {
    interface Progress { void update(long inputBytes) throws IOException; }
    /** The source has stream headers handled by the bundled FLV demuxer. */
    static final class RequiresNativeDemux extends IOException {}
    private static final long WRAP=1L<<32;
    private static final int BUFFER=65536;

    static void convert(InputStream input,File output,Progress progress) throws IOException {
        Counted source=new Counted(input,progress);
        source.report();
        try (Track video=new Track(output,"video"); Track audio=new Track(output,"audio");
             ReplayFlvMp4 mp4=new ReplayFlvMp4(output)) {
            new ReplayFlvRemux(source,mp4,video,audio).read();
            try {
                video.finish();
                audio.finish();
                if (video.count==0) throw new IOException("FLV 中没有可用的视频帧，录像可能尚未录制完整");
                if (video.keys==0) throw new IOException("FLV 中没有可定位的关键帧，请使用完整原片");
                mp4.finish(video,audio,source::report);
                source.report();
            } catch (EOFException indexError) {
                throw new IOException("本地转封装索引未写入完整，请检查剩余存储空间",indexError);
            }
        } catch (EOFException truncated) {
            throw new IOException("FLV 在标签或数据包中途结束，录制文件不完整，请重新获取原片",truncated);
        }
    }

    private final DataInputStream in;
    private final ReplayFlvMp4 out;
    private final Track video,audio;
    private final byte[] buffer=new byte[BUFFER];
    private int left;
    private long clock=-1;

    private ReplayFlvRemux(Counted source,ReplayFlvMp4 out,Track video,Track audio) {
        this.in=new DataInputStream(new BufferedInputStream(source,BUFFER));
        this.out=out; this.video=video; this.audio=audio;
    }

    private int raw24() throws IOException {
        return (in.readUnsignedByte()<<16)|(in.readUnsignedByte()<<8)|in.readUnsignedByte();
    }

    private void read() throws IOException {
        if (raw24()!=0x464c56 || in.readUnsignedByte()!=1) throw new IOException("文件不是受支持的 FLV 录像（缺少 FLV 1 头）");
        in.readUnsignedByte();
        long header=in.readInt()&0xffffffffL;
        if (header<9) throw new IOException("FLV 文件头长度无效");
        for (long n=header-9;n>0;) {
            int part=(int)Math.min(n,buffer.length);
            in.readFully(buffer,0,part); n-=part;
        }
        if (in.readInt()!=0) throw new IOException("FLV 文件头的首标签位置错误");
        int tag;
        while ((tag=in.read())!=-1) {
            int size=raw24();
            long time=raw24()|((long)in.readUnsignedByte()<<24);
            if (raw24()!=0 || (tag&0xe0)!=0) throw new IOException("暂不支持加密或扩展标签的 FLV");
            left=size;
            if (tag==9) videoTag(time);
            else if (tag==8) audioTag(time);
            drain(false);
            if (in.readInt()!=size+11) throw new IOException("FLV 标签长度不一致，录像可能损坏或被截断");
        }
    }

    private int next() throws IOException {
        if (left<=0) throw new IOException("FLV 媒体标签不完整");
        left--; return in.readUnsignedByte();
    }

    private int signed24() throws IOException {
        int value=(next()<<16)|(next()<<8)|next();
        return (value<<8)>>8;
    }

    private String fourcc() throws IOException {
        return ""+(char)next()+(char)next()+(char)next()+(char)next();
    }

    private void videoTag(long timestamp) throws IOException {
        int flags=next(), frame=(flags>>4)&7, kind;
        boolean enhanced=(flags&128)!=0;
        if (frame==5 && !enhanced) return;  // FLV video command, no sample.
        String codec;
        if (enhanced) {
            kind=flags&15;
            if (kind==4) return; // Video metadata.
            if (kind==6 || kind==7) throw new RequiresNativeDemux(); // Multitrack or ModEx.
            if (kind>3) throw new IOException("暂不支持此 FLV 多轨或扩展视频标签");
            codec=fourcc();
            if ("av01".equals(codec) || "vp09".equals(codec)) throw new RequiresNativeDemux();
        } else {
            int id=flags&15;
            codec=id==7 ? "avc1" : id==12 ? "hvc1" : "";
            if (codec.isEmpty()) throw new IOException("暂不支持此 FLV 视频编码（编号 "+id+"）");
            kind=next();
        }
        if (!"avc1".equals(codec) && !"hvc1".equals(codec) && !"hev1".equals(codec))
            throw new IOException("暂不支持 FLV 视频编码 "+codec);
        if (kind==2) return;
        int cts=!enhanced || kind==1 ? signed24() : 0;
        if (kind==0) { configure(video,codec); return; }
        if (kind!=1 && !(enhanced && kind==3)) throw new IOException("未知的 FLV 视频数据包类型 "+kind);
        requireConfig(video,codec);
        int size=left;
        long position=out.appendPosition;
        boolean sync=frame==1;
        while (left>0) {
            int prefix=video.config.nalLength;
            long unit=0;
            for (int j=0;j<prefix;j++) {
                int b=next(); out.bytes.writeByte(b); unit=(unit<<8)|b;
            }
            if (unit<("avc1".equals(codec)?1:2) || unit>left)
                throw new IOException("FLV 视频帧的 NAL 长度无效，数据可能损坏");
            int head=next(); out.bytes.writeByte(head);
            int nal="avc1".equals(codec) ? head&31 : (head>>1)&63;
            sync|="avc1".equals(codec) ? nal==5 : nal>=16 && nal<=21;
            if (!"avc1".equals(codec) && nal>=32 && nal<=34) video.inBandHevcConfig=true;
            copy((int)unit-1,true);
        }
        if (size==0) throw new IOException("FLV 中存在空视频帧");
        out.appendPosition+=size;
        video.record(unwrap(timestamp),cts,position,size,sync);
    }

    private void audioTag(long timestamp) throws IOException {
        int flags=next(), id=flags>>4, kind;
        if (id==2 || id==14) throw new RequiresNativeDemux(); // FLV MP3.
        if (id==10) kind=next();
        else if (id==9) {
            kind=flags&15;
            if (kind==4 || kind==5 || kind==7) throw new RequiresNativeDemux();
            String codec=fourcc();
            if ("Opus".equals(codec) || ".mp3".equals(codec) || "ac-3".equals(codec) ||
                    "ec-3".equals(codec) || "fLaC".equals(codec)) throw new RequiresNativeDemux();
            if (!"mp4a".equals(codec)) throw new IOException("无法识别这段 FLV 的音频编码");
        } else throw new IOException("暂不支持此 FLV 音频编码（编号 "+id+"）");
        if (kind==0) { configure(audio,"mp4a"); return; }
        if (id==9 && kind==2) return;
        if (kind!=1) throw new IOException("未知的 FLV AAC 数据包类型 "+kind);
        requireConfig(audio,"mp4a");
        if (left==0) throw new IOException("FLV 中存在空音频帧");
        int size=left;
        audio.record(unwrap(timestamp),0,out.appendPosition,size,true);
        drain(true); out.appendPosition+=size;
    }

    private long unwrap(long raw) {
        long t=raw;
        if (clock>=0) {
            t+=(clock/WRAP)*WRAP;
            if (t<clock-WRAP/2) t+=WRAP;
            else if (t>clock+WRAP/2) t-=WRAP;
        }
        clock=Math.max(t,clock);
        return t;
    }

    private void configure(Track track,String codec) throws IOException {
        if (left==0 || left>1024*1024) throw new IOException("FLV 编码参数大小异常");
        byte[] data=new byte[left]; in.readFully(data); left=0;
        if (track.config!=null && codec.equals(track.config.type) && Arrays.equals(data,track.config.data)) return;
        if (track.count!=0) throw new IOException("FLV 中途更换了编码参数，请将不同配置的录像分段导入");
        track.config=new ReplayFlvConfig(codec,data);
    }

    private static void requireConfig(Track track,String codec) throws IOException {
        if (track.config==null || !codec.equals(track.config.type))
            throw new IOException("FLV 缺少对应的音视频编码头，可能从录像中途截取");
    }

    private void drain(boolean write) throws IOException { copy(left,write); }

    private void copy(int length,boolean write) throws IOException {
        while (length>0) {
            int n=Math.min(length,buffer.length);
            in.readFully(buffer,0,n);
            if (write) out.bytes.write(buffer,0,n);
            length-=n; left-=n;
        }
    }

    private static final class Counted extends FilterInputStream {
        final Progress progress;
        long bytes,nextReport;
        Counted(InputStream input,Progress progress) { super(input); this.progress=progress; }
        void report() throws IOException {
            if (progress!=null) progress.update(bytes);
            nextReport=bytes+512*1024;
        }
        @Override public int read(byte[] b,int offset,int len) throws IOException {
            int n=in.read(b,offset,len);
            if (n>0) {bytes+=n;if (bytes>=nextReport) report();}
            return n;
        }
        @Override public int read() throws IOException {
            int value=in.read();
            if (value!=-1) {bytes++;if (bytes>=nextReport) report();}
            return value;
        }
    }

    /** One fixed-length disk row per sample. Even very long inputs need only a few buffers in RAM. */
    static final class Track implements Closeable {
        final File index;
        final boolean video;
        private final DataOutputStream rows;
        ReplayFlvConfig config;
        int count,keys,minCts,maximumSize;
        long firstDts,lastDts,minPts=Long.MAX_VALUE,maxEnd=Long.MIN_VALUE,decodeDuration,totalBytes;
        long previousOffset,previousDuration;
        int previousSize,previousCts;
        boolean previousKey,sawCts,closed,inBandHevcConfig;

        Track(File base,String name) throws IOException {
            video="video".equals(name);
            index=new File(base.getPath()+"."+name+".idx");
            rows=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(index),BUFFER));
        }
        void record(long dts,int cts,long offset,int size,boolean key) throws IOException {
            if (count==Integer.MAX_VALUE) throw new IOException("此录像的帧数超出单文件索引容量");
            if (count==0) firstDts=dts;
            else {
                long delta=dts-lastDts;
                if (delta<0 || delta>=WRAP) throw new IOException("FLV 的解码时间戳发生跳变，请分段导入");
                appendPrevious(delta);
                if (delta>0) previousDuration=delta;
            }
            count++;if (key) keys++;
            minPts=Math.min(minPts,dts+cts);
            minCts=Math.min(minCts,cts); sawCts|=cts!=0;
            previousOffset=offset;previousSize=size;previousKey=key;previousCts=cts;lastDts=dts;
            maximumSize=Math.max(maximumSize,size);
            totalBytes+=size;
        }
        private void appendPrevious(long delta) throws IOException {
            rows.writeLong(previousOffset);rows.writeInt(previousSize);rows.writeInt((int)delta);
            rows.writeInt(previousCts);rows.writeBoolean(previousKey);
            maxEnd=Math.max(maxEnd,lastDts+previousCts+delta);
            decodeDuration+=delta;
        }
        void finish() throws IOException {
            if (count>0) {
                long tail=video ? (previousDuration>0?previousDuration:33) : config.aacFrameMs;
                appendPrevious(tail);
            }
            rows.close();closed=true;
        }
        long mediaStart() { return minPts-firstDts-minCts; }
        long length() { return maxEnd-minPts; }
        @Override public void close() throws IOException {
            try { if (!closed) rows.close(); } finally { index.delete(); }
        }
    }
}
