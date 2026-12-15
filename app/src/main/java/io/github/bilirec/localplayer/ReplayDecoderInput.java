package io.github.bilirec.localplayer;

import android.media.MediaDataSource;
import java.io.IOException;
import java.io.InterruptedIOException;
import io.github.bilirec.localplayer.ReplayMediaGateway.Reply;

/**
 * Independent seek cursor for the video demuxer or Android audio player.
 * A sequential read stays on the existing transfer. Both consumers share
 * the same ticket and retained bytes, including after a WebView handoff.
 */
final class ReplayDecoderInput extends MediaDataSource {
    private static final int BLOCK=65536;
    private final ReplayPlaybackBuffer buffer;
    private final Object guard=new Object();
    private final byte[] page=new byte[BLOCK];
    private volatile boolean closed;
    private volatile Reply stream;
    private long length,base=-1,position=-1;
    private int used;

    ReplayDecoderInput(ReplayMediaGateway.Source source){
        buffer=source.playbackBuffer();
        length=source.knownSize();
    }

    private void check()throws IOException{
        if(closed || Thread.currentThread().isInterrupted())throw new InterruptedIOException("video_cancelled");
    }

    private void move(long at)throws IOException{
        detach();
        check();
        Reply next=buffer.openDecoder(at);
        long total=next.representationSize();
        if(total<=at || (length>0 && length!=total) || next.body==null ||
                next.length!=total-at || !(next.status==200 && at==0 ||
                next.status==206 && ("bytes "+at+"-"+(total-1)+"/"+total).equals(next.contentRange))){
            next.close();
            throw new IOException("video_range");
        }
        synchronized(guard){
            if(!closed){
                stream=next;length=total;position=at;
                return;
            }
        }
        next.close();
        throw new InterruptedIOException("video_cancelled");
    }

    @Override public synchronized long getSize()throws IOException{
        check();
        if(length<=0)move(0);
        return length;
    }
    @Override public synchronized int readAt(long at,byte[] out,int off,int count)throws IOException{
        check();
        if(at<0 || off<0 || count<0 || off>out.length-count)throw new IOException("video_range");
        if(count==0)return 0;
        if(at>=getSize())return -1;
        if(base<0 || at<base || at-base>=used){
            if(at!=position || stream==null)move(at);
            Reply r=stream;
            if(r==null)throw new InterruptedIOException("video_cancelled");
            base=-1;
            used=r.body.read(page,0,(int)Math.min(BLOCK,length-at));
            if(used<=0)throw new IOException("video_read");
            check();
            if(!(r.body instanceof ReplayMediaGateway.Metered))buffer.noteDecoderRead(at,page,used,length);
            base=at;position=at+used;
        }
        int skip=(int)(at-base),n=Math.min(count,used-skip);
        System.arraycopy(page,skip,out,off,n);
        return n;
    }
    private void detach(){
        Reply old;
        synchronized(guard){old=stream;stream=null;}
        if(old==null)return;
        if(old.body instanceof ReplayMediaGateway.Metered || !closed){
            try{old.close();}catch(IOException ignored){}
        }else{
            // Never wait on an HTTP close on the activity thread.
            Thread closer=new Thread(()->{try{old.close();}catch(IOException ignored){}},"Replay input close");
            closer.setDaemon(true);closer.start();
        }
    }
    @Override public void close(){closed=true;detach();}
}
