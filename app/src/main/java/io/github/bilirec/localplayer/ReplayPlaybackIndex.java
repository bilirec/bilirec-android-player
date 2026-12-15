package io.github.bilirec.localplayer;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Convert continuous MP4 byte ranges into times. Sniff the movie box from the
 * existing transfer only. Fall back to the player for fragmented or unusual files.
 */
final class ReplayPlaybackIndex {
    private static final int MAX_MOVIE=12*1024*1024;
    private long next;
    private byte[] data=new byte[16];
    private int used;
    private boolean movie,done;
    volatile Times times;

    synchronized void accept(long pos,byte[] bytes,int count,long total){
        if(done)return;
        try{
            int i=0;
            while(i<count){
                long needed=next+used;
                if(needed<pos || needed>=pos+count)return;
                i=(int)(needed-pos);
                int n=Math.min(data.length-used,count-i);
                System.arraycopy(bytes,i,data,used,n);used+=n;i+=n;
                if(used<data.length)return;
                ByteBuffer b=ByteBuffer.wrap(data);
                if(movie){
                    times=parse(b,next,total);
                    done=true;data=null;return;
                }
                long size=u(b,0);if(size==1)size=b.getLong(8);
                require(size>=8 && size<=total-next);
                if(b.getInt(4)==0x6d6f6f76){
                    require(size>=24 && size<=MAX_MOVIE);
                    data=Arrays.copyOf(data,(int)size);movie=true;
                }else{
                    // Eight-byte boxes can straddle a read.
                    next+=size;
                    used=(int)Math.max(0,16-size);
                    if(used>0)System.arraycopy(data,16-used,data,0,used);
                }
            }
        }catch(RuntimeException unsupported){data=null;done=true;}
    }
    private static void require(boolean ok){if(!ok)throw new IllegalArgumentException();}
    private static long u(ByteBuffer b,int p){return b.getInt(p)&0xffffffffL;}
    private static final class Box{
        final ByteBuffer b;
        final int type,start,end;
        Box(ByteBuffer b,int p,int limit){
            this.b=b;require(p>=0 && p<=limit-8);type=b.getInt(p+4);
            long n=u(b,p);start=p+(n==1?16:8);
            if(n==1)n=b.getLong(p+8);
            require(n>=start-p && n<=limit-p);
            end=p+(int)n;
        }
        Box find(int type){
            for(int p=start;p<end;){
                Box box=new Box(b,p,end);
                if(box.type==type)return box;
                p=box.end;
            }
            return null;
        }
        Box get(int type){Box box=find(type);require(box!=null);return box;}
        long read(int pos){require(pos>=0 && pos<=end-start-4);return u(b,start+pos);}
        int count(int stride){
            long n=read(4);require(n>0 && n<=(end-start-8)/stride);return (int)n;
        }
    }

    static final class Times{
        final Track video,audio;
        Times(Track v,Track a){video=v;audio=a;}
        // Read from the previous sync sample, including AAC preroll and
        // allowance for composition offsets / alignment of platform reads.
        long seekStart(double time){
            long pos=video.keyAt(time-.12);
            if(audio!=null)pos=Math.min(pos,audio.before(time-.75));
            return Math.max(0,pos-65536);
        }
        long seekEnd(double time){
            return Math.max(video.before(time+1),audio==null?0:audio.before(time+1));
        }
        boolean av1(){return video.av1;}
        String codec(){return video.codec;}
        double start(long pos){
            if(pos==0)return 0;
            return Math.max(video.after(pos),audio==null?0:audio.after(pos));
        }
        double end(long pos){
            return Math.min(video.through(pos),audio==null?Double.MAX_VALUE:audio.through(pos));
        }
    }
    private static Times parse(ByteBuffer b,long position,long size){
        Box moov=new Box(b,0,b.capacity());
        require(moov.find(0x6d766578)==null);
        Box mvhd=moov.get(0x6d766864);
        long movieScale=mvhd.read(b.get(mvhd.start)==1?20:12);require(movieScale>0);
        Track video=null,audio=null;
        for(int p=moov.start;p<moov.end;){
            Box trak=new Box(b,p,moov.end);p=trak.end;
            if(trak.type!=0x7472616b)continue;
            Box mdia=trak.get(0x6d646961);
            long type=mdia.get(0x68646c72).read(8);
            if(type!=0x76696465 && type!=0x736f756e)continue;
            Box mdhd=mdia.get(0x6d646864);
            long scale=mdhd.read(b.get(mdhd.start)==1?20:12);require(scale>0);
            double shift=0;
            Box edits=trak.find(0x65647473);
            if(edits!=null){
                Box elst=edits.get(0x656c7374);
                boolean wide=b.get(elst.start)==1;
                int stride=wide?20:12,entries=elst.count(stride);
                require(entries<=2);
                for(int j=0;j<entries;j++){
                    int at=elst.start+8+j*stride;
                    long media=wide?b.getLong(at+8):b.getInt(at+4);
                    require(b.getInt(at+stride-4)==65536);
                    if(media==-1 && j==0 && entries==2)
                        shift+=(wide?b.getLong(at):u(b,at))/(double)movieScale;
                    else{require(media>=0 && j==entries-1);shift-=media/(double)scale;}
                }
            }
            Box table=mdia.get(0x6d696e66).get(0x7374626c);
            Track t=new Track(table,scale,shift,size,position);
            if(type==0x76696465){require(video==null);video=t;}
            else{require(audio==null);audio=t;}
        }
        require(video!=null);
        return new Times(video,audio);
    }

    // Maintain at most one checkpoint per quarter second. Use decode time
    // so a future picture is not counted until its reference frames are present.
    private static final class Track {
        long[] offsets=new long[256];
        double[] ends=new double[256];
        int length,keyCount;
        long[] keys;
        double[] keyTimes;
        long before(double t){
            int i=Arrays.binarySearch(ends,0,length,t);
            return offsets[Math.max(0,i>=0?i:-i-2)];
        }
        long keyAt(double t){
            if(keyCount==0)return before(t-4);
            int i=Arrays.binarySearch(keyTimes,0,keyCount,t);
            return keys[Math.max(0,i>=0?i:-i-2)];
        }
        void add(long pos,double time){
            if(length==offsets.length){
                require(length<524288);
                offsets=Arrays.copyOf(offsets,length*2);ends=Arrays.copyOf(ends,length*2);
            }
            offsets[length]=pos;ends[length++]=time;
        }
        final boolean av1;
        final String codec;
        Track(Box table,long scale,double shift,long fileSize,long moov){
            Box descriptions=table.find(0x73747364); // stsd: only a single av01 entry
            long entry=descriptions!=null && descriptions.end-descriptions.start>=16 &&
                    descriptions.read(4)==1 ? descriptions.read(12) : 0;
            av1=entry==0x61763031L;
            codec=av1?"AV1":entry==0x61766331L || entry==0x61766333L?"H.264":
                    entry==0x68766331L || entry==0x68657631L?"HEVC":entry==0x76703039L?"VP9":"";
            ByteBuffer b=table.b;
            Box sizes=table.get(0x7374737a),stsc=table.get(0x73747363),stts=table.get(0x73747473);
            Box offsets=table.find(0x7374636f);
            boolean wide=offsets==null;
            if(wide)offsets=table.get(0x636f3634);
            int chunks=offsets.count(wide?8:4),runs=stsc.count(12),clocks=stts.count(8);
            long samples=sizes.read(8),fixed=sizes.read(4);
            require(samples>0 && samples<=4000000 && (fixed!=0 || samples<=(sizes.end-sizes.start-12)/4));
            Box stss=table.find(0x73747373);
            if(stss!=null && stss.read(4)>0 && stss.read(4)<=131072){
                int n=stss.count(4);
                keys=new long[n];keyTimes=new double[n];
            }
            int run=0,clock=0,sample=0;
            long count=0,step=0,ticks=0,prev=0,per=0,next=stsc.read(8);
            require(next==1);
            double time=0;
            for(int chunk=1;chunk<=chunks;chunk++){
                if(chunk==next){
                    per=stsc.read(12+run*12);
                    next=++run<runs?stsc.read(8+run*12):chunks+1L;
                    require(next>chunk && per>0 && per<=samples-sample);
                }
                long off=wide?b.getLong(offsets.start+8+(chunk-1)*8):offsets.read(8+(chunk-1)*4);
                require(off>=prev && off<fileSize && (off<moov || off>=moov+b.capacity()));
                for(int k=0;k<per;k++){
                    if(count==0){
                        require(clock<clocks);
                        count=stts.read(8+clock*8);step=stts.read(12+clock*8);clock++;
                        require(count>0 && step>0);
                    }
                    require(sample<samples);
                    if(keys!=null && keyCount<keys.length && stss.read(8+keyCount*4)==sample+1L){
                        keys[keyCount]=off;
                        keyTimes[keyCount++]=ticks/(double)scale+shift;
                    }
                    long bytes=fixed!=0?fixed:sizes.read(12+sample*4);
                    require(bytes<=fileSize-off);off+=bytes;
                    sample++;count--;ticks+=step;
                    time=ticks/(double)scale+shift;
                    if(time>0 && (length==0 || time-ends[length-1]>=.25))add(off,time);
                }
                prev=off;
            }
            require(sample==samples && count==0 && clock==clocks && time>0);
            if(length==0 || prev!=this.offsets[length-1])add(prev,time);
        }
        int upper(long pos){
            int a=0,z=length;
            while(a<z){int m=(a+z)>>>1;if(offsets[m]<=pos)a=m+1;else z=m;}
            return a;
        }
        double through(long pos){int i=upper(pos);return i==0?0:ends[i-1];}
        double after(long pos){return ends[Math.min(upper(pos),length-1)];}
    }
}
