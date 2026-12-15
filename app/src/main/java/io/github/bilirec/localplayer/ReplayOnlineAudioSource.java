package io.github.bilirec.localplayer;

import android.media.MediaDataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Presents an audio-only M4A assembled from exact ranges of the original MP4. */
final class ReplayOnlineAudioSource extends MediaDataSource {
    private static final int BLOCK_BYTES = 32 * 1024;
    private static final long MIN_AHEAD_MS = 300_000;
    private static final long MAX_AHEAD_MS = 480_000;
    private static final int MAX_RANGES_PER_BATCH = 256;
    // Leave room for the WebView and the MP4 index on small Android heaps.
    private final int maxAheadBlocks=(int)(Math.min(24L*1024*1024,
            Math.max(4L*1024*1024,Runtime.getRuntime().maxMemory()/8))/BLOCK_BYTES);
    private final ReplayMediaGateway.Source source;
    private final ReplayExactAudioRanges ranges;
    private final Object bufferLock = new Object();
    private final Map<Long,byte[]> cache = new LinkedHashMap<>(32,.75f,true);
    private final Map<Long,Demand> demands = new LinkedHashMap<>();
    private ReplayMp4AudioIndex index;
    private ReplayAudioM4a audio;
    private long sourceSize;
    private Thread loader;
    private long aheadStart=-1, aheadEnd=-1, lastRead=-1;
    private long urgentEnd, deepEnd;
    private long retryBlock=-1, retryAfter;
    private double downloadMsPerByte, neededBytesPerMs;
    private int parallelism=ReplayExactAudioRanges.BASE_WORKERS;
    private int speculativeLimit=ReplayExactAudioRanges.MAX_WORKERS;
    private long clockSampleAt,clockSampleMedia;
    private int underruns;
    private volatile boolean closed;

    private static final class Demand {
        int readers;
        byte[] bytes;
        IOException failure;
    }

    ReplayOnlineAudioSource(ReplayMediaGateway.Source source) {
        this.source=source;
        ranges=new ReplayExactAudioRanges(source);
    }

    synchronized void prepare() throws IOException {
        checkOpen();
        if (audio!=null) return;
        sourceSize=source.knownSize();
        if (sourceSize<=0) {
            try (ReplayMediaGateway.Reply reply=source.openAudioRange("bytes=0-0")) {
                sourceSize=reply.representationSize();
                if (sourceSize<=0 || reply.status!=206 || reply.length!=1 ||
                        !("bytes 0-0/"+sourceSize).equals(reply.contentRange)) {
                    throw new IOException("录播站未返回精确的字节范围");
                }
            }
        }
        ReplayMp4AudioIndex parsed=ReplayMp4AudioIndex.parse(new ReplayMp4AudioIndex.Reader() {
            @Override public long size() { return sourceSize; }
            @Override public byte[] read(long position,int length) throws IOException {
                checkOpen();
                return ranges.read(position,length,sourceSize,() -> closed);
            }
        });
        checkOpen();
        ReplayAudioM4a file=ReplayAudioM4a.create(parsed.mvhd,parsed.audioTrak,parsed.chunkLengths);
        checkOpen();
        index=parsed;
        audio=file;
    }

    @Override public synchronized long getSize() throws IOException {
        prepare();
        return audio.fileSize;
    }

    @Override public int readAt(long position,byte[] output,int offset,int size) throws IOException {
        if (size==0) return 0;
        if (position<0 || size<0 || offset<0 || size>output.length-offset) throw new IndexOutOfBoundsException();
        long total=getSize();
        if (position>=total) return -1;
        int count=(int)Math.min(size,total-position);
        int copied=0;
        if (position<audio.header.length) {
            copied=Math.min(count,audio.header.length-(int)position);
            System.arraycopy(audio.header,(int)position,output,offset,copied);
            position+=copied;
        }
        while (copied<count) {
            checkOpen();
            long payloadOffset=position-audio.header.length;
            long blockStart=position-payloadOffset%BLOCK_BYTES;
            byte[] bytes=block(blockStart);
            int within=(int)(position-blockStart);
            int taking=Math.min(bytes.length-within,count-copied);
            System.arraycopy(bytes,within,output,offset+copied,taking);
            position+=taking;
            copied+=taking;
            synchronized (bufferLock) { lastRead=blockStart; }
        }
        return count;
    }

    ReplayMediaGateway.LocalSource asLocalSource() throws IOException {
        long length = getSize();
        return new ReplayMediaGateway.LocalSource() {
            @Override long size() { return length; }
            @Override public String contentType() { return "audio/mp4"; }

            @Override InputStream openAt(long offset) {
                return new InputStream() {
                    private long position = offset;
                    private final byte[] oneByte = new byte[1];

                    @Override public int read() throws IOException {
                        return read(oneByte, 0, 1) == -1 ? -1 : oneByte[0] & 255;
                    }

                    @Override public int read(byte[] buffer, int start, int count) throws IOException {
                        int bytes = readAt(position, buffer, start, count);
                        if (bytes > 0) position += bytes;
                        return bytes;
                    }
                };
            }
        };
    }

    /** Keep a rolling buffer positioned by the original playback clock. */
    void follow(long timeMs,float speed) {
        synchronized (bufferLock) {
            if (closed) return;
            long from=windowStart(timeMs);
            neededBytesPerMs=playbackBytesPerMs(timeMs)*speed;
            double pressure=bufferPressure();
            long aheadMs=MIN_AHEAD_MS+(long)((MAX_AHEAD_MS-MIN_AHEAD_MS)*pressure);
            long to=windowEnd(timeMs,scaled(aheadMs,Math.max(1f,speed)),from);
            urgentEnd=windowEnd(timeMs,scaled(8_000,speed),from);
            deepEnd=windowEnd(timeMs,scaled(24_000,speed),from);
            if (from==aheadStart && to==aheadEnd) return;
            aheadStart=from;
            aheadEnd=to;
            startLoader();
            bufferLock.notifyAll();
        }
    }

    private double playbackBytesPerMs(long timeMs) {
        int first=index.chunkAtPlaybackTime(timeMs);
        int last=index.chunkAtPlaybackTime(timeMs+15_000);
        if (first>=0 && last>first) return (audio.chunkOffsets[last]-audio.chunkOffsets[first])/15_000d;
        return (audio.fileSize-audio.header.length)/(double)Math.max(1,index.durationMillis);
    }

    // One means the connection just keeps up. Include headroom for request jitter.
    private double bufferPressure() {
        if (downloadMsPerByte<=0) return .5;
        return Math.max(0,Math.min(1,(neededBytesPerMs*downloadMsPerByte-.45)/.65 + .12*underruns));
    }

    void noteUnderrun() {
        synchronized (bufferLock) { underruns=Math.min(4,underruns+1); }
    }

    boolean readyForOutput(long timeMs,float speed,boolean recovering) {
        synchronized (bufferLock) {
            long cushionMs=6_000+(long)(14_000*bufferPressure());
            if (recovering) cushionMs+=Math.min(18_000,underruns*6_000);
            return buffered(timeMs,cushionMs,speed);
        }
    }

    long bufferedBytesAhead(long timeMs) {
        synchronized (bufferLock) {
            long start=windowStart(timeMs), offset=start;
            while (offset<audio.fileSize && cache.containsKey(offset)) offset+=BLOCK_BYTES;
            return Math.min(offset,audio.fileSize)-start;
        }
    }

    void pausePrefetch() {
        synchronized (bufferLock) {
            aheadStart=aheadEnd=-1;
            clockSampleAt=0;
        }
    }

    // A slow decoder can miss audio deadlines even with a full buffer. Leave CPU time
    // for playback while continuing to fetch; urgent decoder reads retain full priority.
    void observePlayback(long positionMs,float rate) {
        synchronized (bufferLock) {
            long now=System.nanoTime();
            long elapsed=TimeUnit.NANOSECONDS.toMillis(now-clockSampleAt);
            if (clockSampleAt!=0 && elapsed<2200) return;
            long advanced=positionMs-clockSampleMedia;
            if (clockSampleAt!=0 && elapsed<5000 && advanced>=0) {
                double achieved=advanced/(elapsed*(double)rate);
                if (achieved<.82 && buffered(positionMs,6500,rate)) {
                    speculativeLimit=Math.max(4,speculativeLimit/2);
                } else if (achieved>.95) {
                    speculativeLimit=Math.min(ReplayExactAudioRanges.MAX_WORKERS,speculativeLimit+1);
                }
            }
            clockSampleAt=now;
            clockSampleMedia=positionMs;
        }
    }

    boolean buffered(long timeMs,long secondsMs,float speed) {
        synchronized (bufferLock) {
            if (closed) return false;
            long from=windowStart(timeMs);
            long to=windowEnd(timeMs,scaled(secondsMs,speed),from);
            for (long block=from; block<to; block+=BLOCK_BYTES) {
                if (!cache.containsKey(block)) return false;
            }
            return true;
        }
    }

    boolean runningLow(long timeMs,float speed) {
        // An unusual edit list can still play on demand; only pause on a known timeline.
        if (index.chunkAtPlaybackTime(timeMs+scaled(650,speed))<0) return false;
        return !buffered(timeMs,650,speed);
    }

    private static long scaled(long timeMs,float speed) {
        return (long)(timeMs*Math.max(.25f,speed));
    }

    private long windowStart(long timeMs) {
        int chunk=index.chunkAtPlaybackTime(timeMs);
        if (chunk<0) return lastRead>=0 ? lastRead : audio.header.length;
        long relative=audio.chunkOffsets[chunk]-audio.header.length;
        return audio.header.length+relative-relative%BLOCK_BYTES;
    }

    private long windowEnd(long timeMs,long durationMs,long from) {
        int chunk=index.chunkAtPlaybackTime(timeMs+durationMs);
        long end;
        if (timeMs+durationMs>=index.durationMillis && index.durationMillis>0) end=audio.fileSize;
        else if (chunk<0) {
            double bytesPerMs=(audio.fileSize-audio.header.length)/(double)Math.max(1,index.durationMillis);
            end=from+BLOCK_BYTES+Math.min((long)(durationMs*bytesPerMs),maxAheadBlocks*(long)BLOCK_BYTES);
        } else end=audio.chunkOffsets[chunk]+index.chunkLengths[chunk];
        return Math.min(audio.fileSize,Math.min(from+maxAheadBlocks*(long)BLOCK_BYTES,
                Math.max(from+1,end)));
    }

    private byte[] block(long start) throws IOException {
        synchronized (bufferLock) {
            checkOpen();
            byte[] stored=cache.get(start);
            if (stored!=null) return stored;
            Demand request=demands.get(start);
            if (request==null) {
                request=new Demand();
                demands.put(start,request);
            }
            request.readers++;
            startLoader();
            bufferLock.notifyAll();
            try {
                while (!closed && request.bytes==null && request.failure==null) bufferLock.wait();
                checkOpen();
                if (request.failure!=null) throw request.failure;
                return request.bytes;
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("后台音轨读取已取消");
            } finally {
                if (--request.readers==0) demands.remove(start);
            }
        }
    }

    private void startLoader() {
        if (loader!=null) return;
        loader=new Thread(this::loadAhead,"Replay audio buffer");
        loader.setDaemon(true);
        loader.setPriority(Thread.NORM_PRIORITY-1);
        loader.start();
    }

    private void loadAhead() {
        while (!closed) {
            long start;
            int length,workers;
            synchronized (bufferLock) {
                try {
                    start=waitForBlock();
                } catch (InterruptedException interrupted) { return; }
                if (start<0) return;
                int blocks=1;
                // Keep immediate decoder reads short. Batch the deeper read-ahead so
                // workers can request the following audio ranges while slower ones finish.
                if (demands.isEmpty() && retryBlock!=start && start>=aheadStart+3L*BLOCK_BYTES) {
                    while (blocks<4 && start+blocks*(long)BLOCK_BYTES<aheadEnd &&
                            !cache.containsKey(start+blocks*(long)BLOCK_BYTES)) blocks++;
                }
                length=(int)Math.min(blocks*(long)BLOCK_BYTES,audio.fileSize-start);
                workers=parallelism;
                if (demands.isEmpty() && start>=urgentEnd) {
                    int limit=start<deepEnd ? Math.max(ReplayExactAudioRanges.BASE_WORKERS,speculativeLimit) :
                            speculativeLimit;
                    workers=Math.min(workers,limit);
                }
            }
            long began=System.nanoTime();
            byte[] bytes=null;
            IOException failure=null;
            try { bytes=fetch(start,length,workers); }
            catch (IOException failed) { failure=failed; }
            catch (RuntimeException failed) { failure=new IOException("无法缓存后台音频",failed); }
            synchronized (bufferLock) {
                if (closed) return;
                if (bytes!=null) {
                    double sample=(System.nanoTime()-began)/1_000_000d/bytes.length;
                    downloadMsPerByte=downloadMsPerByte==0 ? sample : .75*downloadMsPerByte+.25*sample;
                    if (neededBytesPerMs>0) {
                        double load=neededBytesPerMs*downloadMsPerByte;
                        if (load>.5) parallelism=Math.min(ReplayExactAudioRanges.MAX_WORKERS,parallelism+2);
                        else if (load<.24) parallelism=Math.max(ReplayExactAudioRanges.BASE_WORKERS,parallelism-1);
                    }
                    for (int offset=0;offset<bytes.length;offset+=BLOCK_BYTES) {
                        byte[] part=bytes.length<=BLOCK_BYTES ? bytes :
                                Arrays.copyOfRange(bytes,offset,Math.min(bytes.length,offset+BLOCK_BYTES));
                        long key=start+offset;
                        cache.put(key,part);
                        if (cache.size()>maxAheadBlocks+5) evictBlock();
                        Demand request=demands.get(key);
                        if (request!=null) request.bytes=part;
                    }
                    if (retryBlock==start) { retryBlock=-1; retryAfter=0; }
                } else {
                    parallelism=Math.max(ReplayExactAudioRanges.BASE_WORKERS,parallelism/2);
                    retryBlock=start;
                    retryAfter=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(750);
                    Demand request=demands.get(start);
                    if (request!=null) request.failure=failure;
                }
                bufferLock.notifyAll();
            }
        }
    }

    private long waitForBlock() throws InterruptedException {
        while (!closed) {
            long next=nextBlock();
            if (next>=0) return next;
            long delay=retryAfter-System.nanoTime();
            if (aheadStart>=0 && retryBlock>=0 && delay>0) TimeUnit.NANOSECONDS.timedWait(bufferLock,delay);
            else bufferLock.wait();
        }
        return -1;
    }

    private long nextBlock() {
        for (Map.Entry<Long,Demand> entry : demands.entrySet()) {
            Demand demand=entry.getValue();
            if (demand.bytes==null && demand.failure==null) return entry.getKey();
        }
        for (long block=aheadStart; block>=0 && block<aheadEnd; block+=BLOCK_BYTES) {
            if (cache.containsKey(block)) continue;
            if (block==retryBlock && System.nanoTime()<retryAfter) return -1;
            return block;
        }
        return -1;
    }

    private void evictBlock() {
        Long oldest=null;
        for (Long block : cache.keySet()) {
            if (oldest==null) oldest=block;
            if (block<aheadStart-2L*BLOCK_BYTES || block>=aheadEnd) {
                oldest=block;
                break;
            }
        }
        if (oldest!=null) cache.remove(oldest);
    }

    private byte[] fetch(long start,int length,int workers) throws IOException {
        byte[] block=new byte[length];
        long[] positions=new long[MAX_RANGES_PER_BATCH];
        int[] lengths=new int[MAX_RANGES_PER_BATCH];
        int first=Arrays.binarySearch(audio.chunkOffsets,start);
        int chunk=first>=0 ? first : -first-2;
        int written=0;
        while (written<length) {
            int count=0, batchLength=0;
            while (count<MAX_RANGES_PER_BATCH && written+batchLength<length) {
                long position=start+written+batchLength;
                long virtualOffset=position-audio.chunkOffsets[chunk];
                int taking=(int)Math.min(index.chunkLengths[chunk]-virtualOffset,length-written-batchLength);
                long physicalOffset=index.chunkOffsets[chunk]+virtualOffset;
                // Only merge ranges when they touch; even a one-byte gap may be video.
                if (count>0 && positions[count-1]+lengths[count-1]==physicalOffset) lengths[count-1]+=taking;
                else {
                    positions[count]=physicalOffset;
                    lengths[count++]=taking;
                }
                batchLength+=taking;
                if (virtualOffset+taking==index.chunkLengths[chunk]) chunk++;
            }
            byte[] batch=batchLength==length ? block : new byte[batchLength];
            ranges.read(positions,lengths,count,sourceSize,batch,workers,() -> closed);
            if (batch!=block) System.arraycopy(batch,0,block,written,batchLength);
            written+=batchLength;
        }
        checkOpen();
        return block;
    }

    private void checkOpen() throws IOException {
        if (closed) throw new IOException("后台音轨读取已取消");
    }

    @Override public void close() {
        // This callback can run through JNI. Each range reader owns its response.
        closed=true;
        synchronized (bufferLock) { bufferLock.notifyAll(); }
    }
}
