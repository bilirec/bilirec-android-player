package io.github.bilirec.localplayer;

import java.io.IOException;
import java.util.Arrays;

/** Reads the dimensions/channel configuration required by MP4 sample entries. */
final class ReplayFlvConfig {
    final String type;
    final byte[] data;
    int width, height, channels, sampleRate, aacFrameMs, nalLength;

    ReplayFlvConfig(String type,byte[] data) throws IOException {
        this.type=type;
        this.data=data;
        if ("mp4a".equals(type)) readAac();
        else if ("avc1".equals(type)) readAvc();
        else readHevc();
    }

    private static IOException invalid() { return new IOException("FLV 的音视频编码参数无效或不完整"); }

    private void readAac() throws IOException {
        Bits bits=new Bits(data);
        int object=bits.get(5), rate=aacRate(bits), config=bits.get(4);
        sampleRate=rate;
        if (object==5 || object==29) {
            sampleRate=aacRate(bits);
            object=bits.get(5);
            if (config==1 && (data[0]&0xf8)==(29<<3)) config=2;
        }
        if (object<1 || object>4 || config<1 || config>7) throw new IOException("暂不支持此 AAC 音轨配置（类型 "+object+"、声道配置 "+config+"）");
        channels=config==7 ? 8 : config;
        aacFrameMs=Math.max(1,Math.round((bits.get(1)==1 ? 960 : 1024)*1000f/rate));
    }

    private static int aacRate(Bits bits) throws IOException {
        int[] rates={96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
        int index=bits.get(4);
        int hz=index==15 ? bits.get(24) : index<rates.length ? rates[index] : 0;
        if (hz<1000 || hz>768000) throw invalid();
        return hz;
    }

    private int u16(int pos) throws IOException {
        if (pos<0 || pos>data.length-2) throw invalid();
        return ((data[pos]&255)<<8)|(data[pos+1]&255);
    }

    private Bits rbsp(int pos,int length,int header) throws IOException {
        if (length<=header || pos>data.length-length) throw invalid();
        int end=pos+length, count=0, zeroes=0;
        byte[] bytes=new byte[length-header];
        for (int i=pos+header;i<end;i++) {
            int b=data[i]&255;
            if (zeroes==2 && b==3) { zeroes=0; continue; }
            bytes[count++]=(byte)b;
            zeroes=b==0 ? Math.min(2,zeroes+1) : 0;
        }
        return new Bits(Arrays.copyOf(bytes,count));
    }

    private void readAvc() throws IOException {
        if (data.length<7 || data[0]!=1) throw invalid();
        nalLength=(data[4]&3)+1;
        int pos=6, count=data[5]&31;
        if (count==0) throw invalid();
        for (int i=0;i<count;i++) {
            int length=u16(pos); pos+=2;
            if (length<2 || pos>data.length-length || (data[pos]&31)!=7) throw invalid();
            if (i==0) avcDimensions(rbsp(pos,length,1));
            pos+=length;
        }
        if (pos>=data.length || data[pos]==0) throw invalid();
        count=data[pos++]&255;
        for (int i=0;i<count;i++) {
            int length=u16(pos); pos+=2;
            if (length<2 || pos>data.length-length || (data[pos]&31)!=8) throw invalid();
            pos+=length;
        }
    }

    private void avcDimensions(Bits b) throws IOException {
        int profile=b.get(8), chroma=1;
        b.skip(16); b.ue();
        switch (profile) {
            case 44: case 83: case 86: case 100: case 110: case 118: case 122:
            case 128: case 134: case 135: case 138: case 139: case 144: case 244:
                chroma=b.ue();
                if (chroma>3) throw invalid();
                boolean separate=chroma==3 && b.get(1)==1;
                b.ue(); b.ue(); b.skip(1);
                if (b.get(1)==1) for (int i=0;i<(chroma==3?12:8);i++) {
                    if (b.get(1)==1) {
                        int last=8, next=8;
                        for (int j=0;j<(i<6?16:64);j++) {
                            if (next!=0) next=(last+b.se())&255;
                            if (next!=0) last=next;
                        }
                    }
                }
                if (separate) chroma=0;
                break;
            default: break;
        }
        b.ue();
        int order=b.ue();
        if (order==0) b.ue();
        else if (order==1) {
            b.skip(1); b.se(); b.se(); int cycle=b.ue();
            if (cycle>255) throw invalid();
            for (int i=0;i<cycle;i++) b.se();
        } else if (order!=2) throw invalid();
        b.ue(); b.skip(1);
        long w=16L*(b.ue()+1L), mapHeight=16L*(b.ue()+1L);
        int frameOnly=b.get(1), field=2-frameOnly;
        if (frameOnly==0) b.skip(1);
        b.skip(1);
        long h=mapHeight*field;
        if (b.get(1)==1) {
            w-=(b.ue()+(long)b.ue())*(chroma==1 || chroma==2 ? 2 : 1);
            h-=(b.ue()+(long)b.ue())*(chroma==1 ? 2 : 1)*field;
        }
        dimensions(w,h);
    }

    private void readHevc() throws IOException {
        if (data.length<23 || data[0]!=1) throw invalid();
        nalLength=(data[21]&3)+1;
        int count=data[22]&255,pos=23;
        boolean pps=false;
        for (int i=0;i<count;i++) {
            if (pos>=data.length) throw invalid();
            int type=data[pos++]&63, units=u16(pos); pos+=2;
            for (int j=0;j<units;j++) {
                int length=u16(pos); pos+=2;
                if (length<3 || pos>data.length-length || ((data[pos]>>1)&63)!=type) throw invalid();
                if (type==33 && width==0) {
                    Bits b=rbsp(pos,length,2);
                    b.skip(4);
                    int layers=b.get(3);
                    b.skip(1+96);
                    int[] flags=new int[layers];
                    for (int k=0;k<layers;k++) flags[k]=b.get(2);
                    if (layers>0) b.skip((8-layers)*2);
                    for (int flag:flags) {
                        if ((flag&2)!=0) b.skip(88);
                        if ((flag&1)!=0) b.skip(8);
                    }
                    b.ue();
                    int chroma=b.ue(); if (chroma>3) throw invalid();
                    if (chroma==3 && b.get(1)==1) chroma=0;
                    long w=b.ue(),h=b.ue();
                    if (b.get(1)==1) {
                        w-=(b.ue()+(long)b.ue())*(chroma==1 || chroma==2 ? 2 : 1);
                        h-=(b.ue()+(long)b.ue())*(chroma==1 ? 2 : 1);
                    }
                    dimensions(w,h);
                } else if (type==34) pps=true;
                pos+=length;
            }
        }
        if (width==0 || !pps) throw invalid();
    }

    private void dimensions(long w,long h) throws IOException {
        if (w<=0 || h<=0 || w>65535 || h>65535) throw invalid();
        width=(int)w; height=(int)h;
    }

    private static final class Bits {
        final byte[] bytes;
        int pos;
        Bits(byte[] data) { bytes=data; }
        void skip(int count) throws IOException {
            if (count>8*bytes.length-pos) throw invalid();
            pos+=count;
        }
        int get(int count) throws IOException {
            int start=pos; skip(count);
            int result=0;
            for (int i=start;i<pos;i++) result=(result<<1)|((bytes[i>>3]>>(7-(i&7)))&1);
            return result;
        }
        int ue() throws IOException {
            int zeroes=0;
            while (get(1)==0) if (++zeroes>29) throw invalid();
            return (1<<zeroes)-1+get(zeroes);
        }
        int se() throws IOException {
            int code=ue();
            return (code&1)==0 ? -(code/2) : (code+1)/2;
        }
    }
}
