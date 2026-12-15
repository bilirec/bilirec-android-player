package io.github.bilirec.localplayer;

import java.io.*;
import io.github.bilirec.localplayer.ReplayFlvRemux.Track;

/** Ordinary MP4 sample tables with optional 64-bit offsets, durations and edit lists. */
final class ReplayFlvMp4 implements Closeable {
    interface Check { void run() throws IOException; }
    private static final long UINT=0xffffffffL;
    private final RandomAccessFile file;
    final DataOutputStream bytes;
    private final long mdat;
    long appendPosition;
    private Check check;

    ReplayFlvMp4(File destination) throws IOException {
        file=new RandomAccessFile(destination,"rw");
        bytes=new DataOutputStream(new BufferedOutputStream(new OutputStream() {
            @Override public void write(int b) throws IOException { file.write(b); }
            @Override public void write(byte[] b,int off,int len) throws IOException { file.write(b,off,len); }
        },65536));
        try {
            file.setLength(0);
            long ftyp=begin("ftyp");
            bytes.writeBytes("isom");bytes.writeInt(512);bytes.writeBytes("isomiso2mp41");end(ftyp);
            mdat=position();bytes.writeInt(1);bytes.writeBytes("mdat");bytes.writeLong(0);
            appendPosition=mdat+16;
        } catch (IOException error) { file.close();throw error; }
    }
    private long position() throws IOException { bytes.flush();return file.getFilePointer(); }
    private long begin(String type) throws IOException {
        long at=position();bytes.writeInt(0);bytes.writeBytes(type);return at;
    }
    private void patch(long offset,long value) throws IOException {
        if (value<0 || value>UINT) throw new IOException("MP4 的单个索引表过大，请缩短录像分段");
        long after=position();file.seek(offset);file.writeInt((int)value);file.seek(after);
    }
    private void end(long start) throws IOException { patch(start,position()-start); }
    private long full(String type,int version,int flags) throws IOException {
        long at=begin(type);bytes.writeInt((version<<24)|flags);return at;
    }
    private void zero(int count) throws IOException {
        for(int i=0;i<count;i++)bytes.writeByte(0);
    }
    private void matrix() throws IOException {
        for (int i=0;i<9;i++) bytes.writeInt(i==0 || i==4 ? 65536 : i==8 ? 1<<30 : 0);
    }
    private void wideInt(long value,boolean wide) throws IOException {
        if (wide) bytes.writeLong(value); else bytes.writeInt((int)value);
    }
    void finish(Track video,Track audio,Check check) throws IOException {
        this.check=check;
        long endMedia=position();
        if (endMedia!=appendPosition) throw new IOException("转封装视频数据长度异常");
        file.seek(mdat+8);file.writeLong(endMedia-mdat);file.seek(endMedia);
        long first=Math.min(video.minPts,audio.minPts);
        long duration=Math.max(video.maxEnd,audio.maxEnd)-first;
        long moov=begin("moov");
        boolean wide=duration>UINT;
        long mvhd=full("mvhd",wide?1:0,0);
        zero(wide?16:8);bytes.writeInt(1000);wideInt(duration,wide);
        bytes.writeInt(65536);bytes.writeShort(256);zero(10);matrix();zero(24);bytes.writeInt(3);
        end(mvhd);
        track(video,1,first);
        if (audio.count>0)track(audio,2,first);
        end(moov);
    }
    private void track(Track t,int id,long origin) throws IOException {
        long trak=begin("trak"), trackDuration=t.maxEnd-origin;
        boolean wide=trackDuration>UINT;
        long box=full("tkhd",wide?1:0,7);
        zero(wide?16:8);bytes.writeInt(id);bytes.writeInt(0);wideInt(trackDuration,wide);
        zero(12);bytes.writeShort(t.video?0:256);zero(2);matrix();
        bytes.writeInt(t.config.width<<16);bytes.writeInt(t.config.height<<16);end(box);
        long delay=t.minPts-origin;
        long start=t.mediaStart();
        if (delay!=0 || start!=0) {
            long edts=begin("edts");
            boolean longEdit=t.length()>UINT || delay>UINT || start>Integer.MAX_VALUE;
            box=full("elst",longEdit?1:0,0);bytes.writeInt(delay==0?1:2);
            if (delay!=0) {wideInt(delay,longEdit);wideInt(-1,longEdit);bytes.writeInt(65536);}
            wideInt(t.length(),longEdit);wideInt(start,longEdit);bytes.writeInt(65536);
            end(box);end(edts);
        }
        long mdia=begin("mdia");
        long fullMedia=Math.max(t.decodeDuration,t.maxEnd-t.firstDts-t.minCts);
        wide=fullMedia>UINT;
        box=full("mdhd",wide?1:0,0);zero(wide?16:8);bytes.writeInt(1000);wideInt(fullMedia,wide);
        bytes.writeShort(0x55c4);bytes.writeShort(0);end(box);
        box=full("hdlr",0,0);bytes.writeInt(0);bytes.writeBytes(t.video?"vide":"soun");
        zero(12);bytes.writeBytes(t.video?"Video":"Audio");bytes.writeByte(0);end(box);
        long minf=begin("minf");
        if (t.video) {box=full("vmhd",0,1);zero(8);}
        else {box=full("smhd",0,0);zero(4);}
        end(box);
        long dinf=begin("dinf"),dref=full("dref",0,0);bytes.writeInt(1);
        box=full("url ",0,1);end(box);end(dref);end(dinf);
        long stbl=begin("stbl");
        box=full("stsd",0,0);bytes.writeInt(1);entry(t,id);end(box);
        table(t,"stts");
        if (t.sawCts) table(t,"ctts");
        box=full("stsc",0,0);bytes.writeInt(1);bytes.writeInt(1);bytes.writeInt(1);bytes.writeInt(1);end(box);
        table(t,"stsz");
        table(t,appendPosition>UINT?"co64":"stco");
        if (t.video && t.keys<t.count) table(t,"stss");
        end(stbl);end(minf);end(mdia);end(trak);
    }
    private void entry(Track t,int id) throws IOException {
        ReplayFlvConfig config=t.config;
        long sample=begin(t.inBandHevcConfig ? "hev1" : config.type);
        zero(6);bytes.writeShort(1);
        if (t.video) {
            zero(16);bytes.writeShort(config.width);bytes.writeShort(config.height);
            bytes.writeInt(72<<16);bytes.writeInt(72<<16);bytes.writeInt(0);bytes.writeShort(1);
            zero(32);bytes.writeShort(24);bytes.writeShort(-1);
            long specific=begin("avc1".equals(config.type)?"avcC":"hvcC");
            bytes.write(config.data);end(specific);
        } else {
            zero(8);bytes.writeShort(config.channels);bytes.writeShort(16);zero(4);
            int rate=config.sampleRate;
            while (rate>65535) rate>>=1;
            bytes.writeInt(rate<<16);
            long esds=full("esds",0,0);
            int specificLength=descriptorSize(config.data.length);
            int decoderLength=13+specificLength;
            descriptor(3,3+descriptorSize(decoderLength)+3);
            bytes.writeShort(id);bytes.writeByte(0);
            descriptor(4,decoderLength);bytes.writeByte(0x40);bytes.writeByte(0x15);
            int buffer=Math.min(0xffffff,t.maximumSize);
            bytes.writeByte(buffer>>16);bytes.writeShort(buffer);
            int bitrate=(int)Math.min(UINT,Math.round(t.totalBytes*8000d/Math.max(1,t.length())));
            bytes.writeInt(0);bytes.writeInt(bitrate);
            descriptor(5,config.data.length);bytes.write(config.data);
            descriptor(6,1);bytes.writeByte(2);end(esds);
        }
        end(sample);
    }
    private static int descriptorSize(int length) {
        int bytes=2;
        for (int n=length;n>=128;n>>>=7) bytes++;
        return bytes+length;
    }
    private void descriptor(int tag,int length) throws IOException {
        bytes.writeByte(tag);
        int shift=0;
        while ((length>>>(shift+7))!=0) shift+=7;
        for (;shift>0;shift-=7)bytes.writeByte(128|((length>>>shift)&127));
        bytes.writeByte(length&127);
    }
    private void table(Track t,String type) throws IOException {
        boolean duration="stts".equals(type), timing=duration || "ctts".equals(type);
        boolean size="stsz".equals(type), sync="stss".equals(type), wide="co64".equals(type);
        long box=full(type,0,0);
        if (size)bytes.writeInt(0);
        long countOffset=position();
        bytes.writeInt(timing?0:sync?t.keys:t.count);
        int value=0,run=0,entries=0;
        try(DataInputStream rows=new DataInputStream(new BufferedInputStream(new FileInputStream(t.index),65536))) {
            for(int i=0;i<t.count;i++) {
                if ((i&16383)==0) check.run();
                long offset=rows.readLong();int n=rows.readInt(),delta=rows.readInt(),cts=rows.readInt();boolean key=rows.readBoolean();
                if (timing) {
                    int current=duration?delta:cts-t.minCts;
                    if (run>0 && value!=current) {bytes.writeInt(run);bytes.writeInt(value);entries++;run=0;}
                    value=current;run++;
                } else if (size) bytes.writeInt(n);
                else if (sync) {if (key) bytes.writeInt(i+1);}
                else wideInt(offset,wide);
            }
        }
        if (timing) {
            bytes.writeInt(run);bytes.writeInt(value);patch(countOffset,entries+1L);
        }
        end(box);
    }
    @Override public void close() throws IOException { try { bytes.flush(); } finally { file.close(); } }
}
