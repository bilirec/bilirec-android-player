package io.github.bilirec.localplayer;

import java.io.*;
import java.util.HashSet;
import java.util.concurrent.*;
import io.github.bilirec.localplayer.ReplayMediaGateway.Reply;

/** Bounded shared playback cache with an optional seek window. Short clips stay in RAM. Large recordings may use a private unlinked file. */
final class ReplayPlaybackBuffer {
    private static final int BLOCK=65536, CAPACITY=8*1024*1024, KEEP=1024*1024;
    private static final long RESCUE_MS=900;
    private static final ThreadPoolExecutor IO=new ThreadPoolExecutor(0,6,10,TimeUnit.SECONDS,
            new SynchronousQueue<>(),r->{Thread t=new Thread(r,"Replay Prefetch");t.setDaemon(true);return t;});
    private static long now(){return System.nanoTime()/1000000;}
    private final ReplayMediaGateway.Source source;
    private final ReplayPlaybackIndex index=new ReplayPlaybackIndex();
    File cacheDirectory;
    private volatile Window current;
    private static final int DISK_LIMIT=96*1024*1024;
    private RandomAccessFile scratch(long length){
        if(cacheDirectory==null || length<=CAPACITY)return null;
        File f=null;
        try{
            if(cacheDirectory.getUsableSpace()<DISK_LIMIT*3L)return null;
            f=File.createTempFile("replay-", ".tmp", cacheDirectory);
            RandomAccessFile file=new RandomAccessFile(f,"rw");
            // Unlink immediately. Closing the last handle releases the space even after a crash.
            if(f.delete())return file;
            file.close();
        }catch(IOException | SecurityException unavailable){}
        return null;
    }
    private volatile boolean closed;
    private int recoveries;

    ReplayPlaybackBuffer(ReplayMediaGateway.Source source){this.source=source;}
    // Software A/V readers move independently. A still-open old request
    // must not force the other reader onto an uncached origin connection.
    // Only I/O threads acquire a plan lock. Never block the UI on HTTP.
    private volatile SeekPlan plan;
    private final class SeekPlan {
        final long begin,limit;
        volatile Window window;
        SeekPlan(long begin,long limit){this.begin=begin;this.limit=limit;}
    }
    synchronized void prioritize(long positionMs){
        ReplayPlaybackIndex.Times t=index.times;
        Window w=current;
        if(closed || t==null || w==null)return;
        double time=positionMs/1000.0;
        long at=t.seekStart(time),last=t.seekEnd(time);
        SeekPlan old=plan;
        if(old!=null && old.window!=null && old.window.covers(at,last))return;
        if(w.covers(at,last)){
            plan=null;
        }else{
            // Do not read through a huge gap in non-interleaved tracks.
            if(last<at || last-at>4L*1024*1024 || at>=w.total)return;
            if(old!=null && old.begin==at && old.window==null)return;
            plan=new SeekPlan(at,Math.min(w.total-1,last+4L*BLOCK));
        }
        if(old!=null && old.window!=null)old.window.stop();
    }
    // Wake only a decoder blocked on its old read. Other consumers, including
    // the browser, must still be able to drain their cached bytes.
    synchronized void wakeDecoder(Thread decoder){
        Window w=current;
        if(w!=null)w.cancelWait(decoder);
        if(plan!=null && plan.window!=null)plan.window.cancelWait(decoder);
    }
    synchronized void handoff(){
        // Never make WebView queue behind a pending origin connection.
        // A populated window, on the other hand, is reusable.
        if(plan!=null && plan.window==null)plan=null;
    }
    private Reply seekRange(String range,long at)throws IOException{
        SeekPlan target=plan;
        if(target==null || at<target.begin)return null;
        Window existing=target.window;
        if(existing!=null)return existing.attach(range,at,false,target.limit);
        if(at>target.limit)return null;
        synchronized(target){
            if(closed || target!=plan)throw new InterruptedIOException("video_cancelled");
            if(target.window!=null)return target.window.attach(range,at,false,target.limit);
            Window old=current;
            long start=target.begin;
            Reply reply=source.open("bytes="+start+"-",false);
            boolean installed=false;
            try{
                if(old==null || reply.body==null || reply.length!=old.total-start ||
                        !(reply.status==200 && start==0 || reply.status==206 &&
                        ("bytes "+start+"-"+(old.total-1)+"/"+old.total).equals(reply.contentRange)) ||
                        (old.tagged() && !old.validator.equals(reply.validator)))throw new IOException("video_range");
                synchronized(this){
                    if(closed || target!=plan)throw new InterruptedIOException("video_cancelled");
                    Window next=new Window(start,old.total,reply);
                    Reply first=next.attach(range,at,false,target.limit);
                    if(first==null){next.stop();return null;}
                    try{IO.execute(()->next.pump(reply));}
                    catch(RejectedExecutionException busy){next.stop();throw new IOException("video_busy",busy);}
                    installed=true;
                    target.window=next;
                    return first;
                }
            }finally{if(!installed)reply.close();}
        }
    }
    synchronized void stop(){
        closed=true;
        SeekPlan old=plan;plan=null;
        if(old!=null && old.window!=null)old.window.stop();
        Window w=current;
        if(w!=null)w.stop();
    }
    ReplayMediaGateway.Source resident(){
        Window w=current;
        return w==null || closed?null:w.resident();
    }
    String state(double time){
        Window w=current;
        SeekPlan p=plan;
        if(p!=null){
            Window next=p.window;
            ReplayPlaybackIndex.Times t=index.times;
            if(next!=null && (w==null || !w.contains(t,time) || next.contains(t,time)))w=next;
            else if(next==null && w!=null && !w.contains(t,time))return "";
        }
        return w==null || closed?"":w.snapshot(time);
    }
    private static long start(String range){
        if(range==null)return 0;
        if(!range.startsWith("bytes="))return -1;
        int sep=range.indexOf('-',6);
        if(sep<=6)return -1;
        try{return Long.parseLong(range.substring(6,sep));}catch(NumberFormatException e){return -1;}
    }
    Reply openDecoder(long at)throws IOException{
        if(closed)throw new IOException("video_cancelled");
        String range="bytes="+at+"-";
        Reply target=seekRange(range,at);
        if(target!=null)return target;
        Window w=current;
        if(w!=null){
            Reply hit=w.attach(range,at,false);
            if(hit!=null)return hit;
            // FFmpeg may visit a trailing moov before reading the first frame.
            // Do not replace the sequential window with that metadata probe.
            if(index.times==null && w.tailProbe(at))return source.open(range,false);
        }
        return open(range,false);
    }
    void noteDecoderRead(long pos,byte[] page,int n,long size){
        source.recordReceivedBytes(n);
        index.accept(pos,page,n,size);
    }
    Reply open(String range,boolean head)throws IOException{
        if(closed)throw new IOException("播放已结束");
        long from=start(range);
        if(from<0)return source.open(range,head);
        if(!head && plan!=null){
            Reply target=seekRange(range,from);
            if(target!=null)return target;
        }
        Window w=current;
        if(w!=null){
            Reply hit=w.attach(range,from,head);
            if(hit!=null)return hit;
        }
        if(head)return source.open(range,true);
        // Neither station I/O nor MP4 parsing may hold a UI/bridge lock.
        Reply upstream=source.open(range,false);
        if(closed){upstream.close();throw new IOException("播放已结束");}
        long total=upstream.representationSize();
        if(total<=0 || upstream.body==null || total-from!=upstream.length ||
                (upstream.status!=206 && !(upstream.status==200 && from==0)))return upstream;
        synchronized(this){
            w=current;
            if(w!=null && (w.busy() || plan!=null))return upstream;
            if(w!=null)w.stop();
            Window next=new Window(from,total,upstream);
            current=next;
            Reply first=next.attach(range,from,false);
            if(first==null || closed){next.stop();current=null;return upstream;}
            try{IO.execute(()->next.pump(upstream));}
            catch(RejectedExecutionException busy){next.stop();current=null;return upstream;}
            return first;
        }
    }

    private final class Window {
        final long total;
        final RandomAccessFile disk;
        final int capacity,keep;
        long retryAt,retryDelay=1000,failedAt,lastAppend,protectedUntil;
        boolean invalid;
        final byte[][] pages=new byte[CAPACITY/BLOCK][];
        final HashSet<Cursor> readers=new HashSet<>();
        final String validator;
        Reply active;
        long first,end,readAt,idleAt;
        boolean stopped,probing;
        IOException failure;
        Window(long start,long size,Reply upstream){
            disk=scratch(size);
            capacity=disk==null?CAPACITY:DISK_LIMIT;
            keep=disk==null?KEEP:DISK_LIMIT/2;
            first=end=start;total=size;active=upstream;validator=upstream.validator;
        }
        synchronized void cancelWait(Thread decoder){
            for(Cursor c:readers){
                if(c.waiting==decoder){c.cancelled=true;notifyAll();}
            }
        }
        synchronized boolean covers(long start,long last){
            return !stopped && first<=start && (end==total || last<=end);
        }
        synchronized boolean contains(ReplayPlaybackIndex.Times t,double time){
            return !stopped && t!=null && t.start(first)<=time && time<=t.end(end);
        }
        synchronized boolean tailProbe(long at){
            return !stopped && first==0 && at>end+4L*BLOCK && at>=total-12L*1024*1024;
        }
        synchronized boolean busy(){return !stopped && !readers.isEmpty();}
        synchronized void stop(){
            stopped=true;notifyAll();
            if(disk!=null)try{disk.close();}catch(IOException ignored){}
        }
        Reply attach(String range,long at,boolean head){
            return attach(range,at,head,0);
        }
        synchronized Reply attach(String range,long at,boolean head,long joinThrough){
            if(stopped || at>=total || (!head && (at<first || at>Math.max(joinThrough,end+BLOCK*4L) ||
                    (at>=end && (invalid || failure!=null && !canResume())))))return null;
            long limit=total;
            if(range!=null && !range.endsWith("-")){
                try{limit=Math.min(total,Math.addExact(1,Long.parseLong(range.substring(range.indexOf('-')+1))));}
                catch(RuntimeException invalid){return null;}
            }
            if(limit<=at)return null;
            if(head)return new Reply(range==null?200:206,limit-at,range==null?null:"bytes "+at+"-"+(limit-1)+"/"+total,null);
            Cursor c=new Cursor(at,limit);
            readers.add(c);idleAt=0;notifyAll();
            if(failure!=null)considerRescue();
            return new Reply(range==null?200:206,limit-at,range==null?null:"bytes "+at+"-"+(limit-1)+"/"+total,c);
        }
        // Once the entire file fits, the producer cannot overwrite any more pages.
        // New audio and video readers share those pages without holding the UI lock.
        synchronized ReplayMediaGateway.Source resident(){
            if(stopped || first!=0 || end!=total || total>CAPACITY)return null;
            final byte[][] blocks=pages;
            final long length=total;
            return new ReplayMediaGateway.LocalSource(){
                long size(){return length;}
                public long knownSize(){return length;}
                InputStream openAt(long offset){
                    return new InputStream(){
                        long pos=offset;
                        public int read(){
                            if(pos>=length)return -1;
                            int index=(int)pos++;
                            return blocks[index/BLOCK][index%BLOCK]&255;
                        }
                        public int read(byte[] out,int off,int count){
                            if(count==0)return 0;
                            if(pos>=length)return -1;
                            int in=(int)(pos%BLOCK);
                            int n=(int)Math.min(length-pos,Math.min(BLOCK-in,count));
                            System.arraycopy(blocks[(int)(pos/BLOCK)],in,out,off,n);
                            pos+=n;
                            return n;
                        }
                    };
                }
            };
        }
        synchronized String snapshot(double time){
            if(stopped)return "";
            long lag=readAt==0 ? 0 : Math.max(0,now()-readAt);
            // The index reports complete samples in both tracks, never a file percentage.
            ReplayPlaybackIndex.Times t=index.times;
            double begin=t==null?-1:t.start(first), finish=t==null?-1:t.end(end);
            // The browser can read minutes ahead. Start the grace period for an
            // exhausted connection at the playback head, not the socket cursor.
            if(Double.isFinite(time) && time>=0 && begin>=0 && time>=begin && finish>time+.3){
                protectedUntil=now()+5000;
                if(failure!=null && failedAt>0)failedAt=now();
            }
            long age=lastAppend==0?-1:Math.max(0,now()-lastAppend);
            return "["+source.receivedBytes()+","+begin+","+finish+","+lag+","+recoveries+","+
                    (end==total && first==0)+","+probing+","+(failure!=null)+","+(t!=null && t.av1())+","+(disk==null && end==total && first==0)+"," +age+",\""+(t==null?"":t.codec())+"\"]";
        }
        // Network backpressure is intentional once the buffer is full. It must
        // never trigger a replacement connection, even during a long pause.
        private synchronized int room(Reply owner)throws InterruptedException{
            while(!stopped && active==owner && end<total){
                if(readers.isEmpty()){
                    if(idleAt==0)idleAt=now();
                    if(now()-idleAt>=3000 && canResume()){
                        // WebView suspends its GET after filling its own queue.
                        // Close the socket, not the cached media.
                        active=null;readAt=0;
                        failure=new IOException("预读已挂起");failedAt=0;break;
                    }
                    if(now()-idleAt>=10000){stop();break;}
                    wait(250);continue;
                }
                long slowest=end;
                for(Cursor c:readers)slowest=Math.min(slowest,c.pos);
                // Reserve half of a large window for recent reads, including
                // the previous keyframe and the audio track after a reconnect.
                if(end-first>=capacity)first=Math.max(first,slowest-keep);
                if(disk!=null && end-slowest>=capacity-keep){wait(500);continue;}
                int n=(int)Math.min(Math.min(BLOCK,total-end),capacity-(end-first));
                if(n>0){readAt=now();return n;}
                wait(1000);
            }
            return 0;
        }
        private synchronized boolean append(Reply owner,byte[] bytes,int n)throws IOException{
            if(stopped || active!=owner)return false;
            readAt=failedAt=retryAt=0;retryDelay=1000;
            if(disk!=null){
                int pos=(int)(end%capacity),firstPart=Math.min(n,capacity-pos);
                disk.seek(pos);disk.write(bytes,0,firstPart);
                if(firstPart<n){disk.seek(0);disk.write(bytes,firstPart,n-firstPart);}
                end+=n;
            }else for(int p=0;p<n;){
                int slot=(int)(end%CAPACITY),page=slot/BLOCK,off=slot%BLOCK;
                if(pages[page]==null)pages[page]=new byte[BLOCK];
                int len=Math.min(BLOCK-off,n-p);
                System.arraycopy(bytes,p,pages[page],off,len);
                p+=len;end+=len;
            }
            lastAppend=now();source.recordReceivedBytes(n);
            notifyAll();return true;
        }
        void pump(Reply owner){
            try(Reply reply=owner){
                byte[] bytes=new byte[BLOCK];
                for(;;){
                    int want=room(owner);
                    if(want==0)return;
                    long pos=end;
                    int n=reply.body.read(bytes,0,want);
                    if(n<0)throw new EOFException();
                    if(n==0)continue;
                    if(!append(owner,bytes,n))return;
                    index.accept(pos,bytes,n,total);
                }
            }catch(Exception e){
                synchronized(this){
                    if(owner==active && !stopped && end<total){
                        readAt=0;failure=new IOException("录像读取中断",e);
                        failedAt=now();notifyAll();
                        if(!readers.isEmpty())considerRescue();
                    }
                }
            }
        }
        private boolean tagged(){return validator!=null && !validator.isEmpty();}
        private boolean canResume(){
            return !invalid && (tagged() || end-first>=BLOCK);
        }
        // Some stations omit both ETag and Last-Modified. For these, require
        // the same total length and a full matching block before the join.
        private synchronized boolean matchesPrevious(long offset,byte[] overlap)throws IOException{
            if(stopped || end!=offset || first>offset-BLOCK)return false;
            byte[] prior=new byte[BLOCK];
            int slot=(int)((offset-BLOCK)%capacity);
            if(disk!=null){
                int n=Math.min(BLOCK,capacity-slot);
                disk.seek(slot);disk.readFully(prior,0,n);
                if(n<BLOCK){disk.seek(0);disk.readFully(prior,n,BLOCK-n);}
            }else{
                int n=BLOCK-slot%BLOCK;
                System.arraycopy(pages[slot/BLOCK],slot%BLOCK,prior,0,n);
                if(n<BLOCK)System.arraycopy(pages[(slot/BLOCK+1)%pages.length],0,prior,n,BLOCK-n);
            }
            return java.util.Arrays.equals(prior,overlap);
        }
        private void considerRescue(){
            if(stopped || closed || probing || !canResume() || end>=total || now()<retryAt)return;
            if(failure==null && (readAt==0 || now()-readAt<RESCUE_MS))return;
            if(failure!=null && failedAt==0)failedAt=now();
            probing=true;long offset=end;
            try{IO.execute(()->rescue(offset));}
            catch(RejectedExecutionException busy){probing=false;retryAt=now()+1000;}
        }
        // Retry independently of the loopback readers. Never close their HTTP
        // response while an outage is recoverable, even when Chrome reads ahead.
        private void rescue(long offset){
            Reply r=null;
            boolean installed=false;
            try{
                long start=tagged()?offset:offset-BLOCK;
                r=source.open("bytes="+start+"-"+(total-1),false);
                if(r.status!=206 || (tagged() && !validator.equals(r.validator)) || r.length!=total-start ||
                        !("bytes "+start+"-"+(total-1)+"/"+total).equals(r.contentRange)){
                    synchronized(this){if(end==offset && r.status==206)invalid=true;}
                    return;
                }
                byte[] bytes=new byte[BLOCK];
                if(!tagged()){
                    new DataInputStream(r.body).readFully(bytes);
                    if(!matchesPrevious(offset,bytes)){
                        synchronized(this){if(end==offset)invalid=true;}
                        return;
                    }
                }
                int n=r.body.read(bytes,0,(int)Math.min(BLOCK,total-offset));
                if(n<=0)return;
                synchronized(this){
                    if(stopped || end!=offset || readers.isEmpty() || n>capacity-(end-first))return;
                    Reply old=active;
                    active=r;
                    try{append(r,bytes,n);}
                    catch(IOException e){active=old;throw e;}
                    failure=null;recoveries++;probing=false;installed=true;
                }
                index.accept(offset,bytes,n,total);
                Reply next=r;r=null;
                pump(next);
            }catch(Exception ignored){ /* Keep serving retained bytes during backoff. */ }
            finally{
                if(!installed)synchronized(this){
                    probing=false;
                    if(end==offset){retryAt=now()+retryDelay;retryDelay=Math.min(10000,retryDelay*2);}
                    notifyAll();
                }
                if(r!=null)try{r.close();}catch(IOException ignored){}
            }
        }
        private final class Cursor extends ReplayMediaGateway.Metered {
            long pos;final long limit;
            boolean detached,cancelled;
            Thread waiting;
            Cursor(long start,long limit){pos=start;this.limit=limit;}
            @Override public int read()throws IOException{
                byte[] b=new byte[1];return read(b,0,1)<0?-1:b[0]&255;
            }
            @Override public int read(byte[] b,int offset,int count)throws IOException{
                if(count==0)return 0;
                synchronized(Window.this){
                    while(!detached && !stopped && pos<limit && pos>=end){
                        if(failure!=null && now()>=protectedUntil &&
                                (!canResume() || (failedAt>0 && now()-failedAt>240000)))throw failure;
                        considerRescue();
                        waiting=Thread.currentThread();
                        try{Window.this.wait(200);}catch(InterruptedException e){throw new InterruptedIOException();}
                        finally{waiting=null;}
                        if(cancelled){cancelled=false;throw new InterruptedIOException("video_seek");}
                    }
                    if(detached || stopped || pos<first)throw new IOException("播放窗口已关闭");
                    if(pos>=limit)return -1;
                    if(failure!=null)considerRescue();
                    if(disk!=null){
                        int slot=(int)(pos%capacity);
                        int n=(int)Math.min(Math.min(count,capacity-slot),Math.min(limit,end)-pos);
                        disk.seek(slot);disk.readFully(b,offset,n);
                        pos+=n;Window.this.notifyAll();return n;
                    }
                    int slot=(int)(pos%CAPACITY),off=slot%BLOCK;
                    int n=(int)Math.min(Math.min(count,BLOCK-off),Math.min(limit,end)-pos);
                    System.arraycopy(pages[slot/BLOCK],off,b,offset,n);
                    pos+=n;Window.this.notifyAll();return n;
                }
            }
            @Override public void close(){
                synchronized(Window.this){detached=true;readers.remove(this);Window.this.notifyAll();}
            }
        }
    }
}
