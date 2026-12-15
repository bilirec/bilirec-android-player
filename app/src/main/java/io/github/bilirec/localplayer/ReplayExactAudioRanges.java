package io.github.bilirec.localplayer;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Fetches only validated byte ranges and writes them consecutively in request order. */
final class ReplayExactAudioRanges {
    static final int BASE_WORKERS = 12;
    static final int MAX_WORKERS = 24;
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(MAX_WORKERS, MAX_WORKERS, 15,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(MAX_WORKERS), operation -> {
                Thread thread = new Thread(operation, "Replay audio range");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY-2);
                return thread;
            });
    static { POOL.allowCoreThreadTimeOut(true); }

    private final ReplayMediaGateway.Source source;

    ReplayExactAudioRanges(ReplayMediaGateway.Source source) { this.source = source; }

    byte[] read(long position,int length,long total) throws IOException {
        return read(position,length,total,() -> false);
    }

    byte[] read(long position,int length,long total,BooleanSupplier cancelled) throws IOException {
        checkRange(position,length,total);
        checkCancelled(cancelled);
        byte[] data = new byte[length];
        readRange(position,length,total,data,0,cancelled);
        return data;
    }

    void read(long[] positions,int[] lengths,int count,long total,byte[] output,BooleanSupplier cancelled)
            throws IOException {
        read(positions,lengths,count,total,output,BASE_WORKERS,cancelled);
    }

    void read(long[] positions,int[] lengths,int count,long total,byte[] output,int parallelism,
              BooleanSupplier cancelled) throws IOException {
        if (count<0 || count>positions.length || count>lengths.length) throw new IllegalArgumentException();
        checkCancelled(cancelled);
        int[] offsets = new int[count];
        int end = 0;
        for (int i=0; i<count; i++) {
            checkRange(positions[i],lengths[i],total);
            if (lengths[i]>output.length-end) throw new IllegalArgumentException();
            offsets[i] = end;
            end += lengths[i];
        }
        if (count==0) return;

        int workers = Math.min(count,Math.max(1,Math.min(parallelism,MAX_WORKERS)));
        AtomicInteger next = new AtomicInteger();
        AtomicBoolean stopped = new AtomicBoolean();
        BooleanSupplier unavailable = () -> stopped.get() || cancelled.getAsBoolean();
        BlockingQueue<Future<Void>> completions = new LinkedBlockingQueue<>();
        List<FutureTask<Void>> pending = new ArrayList<>(workers);
        try {
            for (int i=0; i<workers; i++) {
                FutureTask<Void> task = new FutureTask<Void>(() -> {
                    for (int index; !unavailable.getAsBoolean() && (index=next.getAndIncrement())<count;) {
                        readRange(positions[index],lengths[index],total,output,offsets[index],unavailable);
                    }
                    return null;
                }) {
                    @Override protected void done() { completions.add(this); }
                };
                POOL.execute(task);
                pending.add(task);
            }
            for (int completed=0; completed<workers;) {
                checkCancelled(cancelled);
                Future<Void> ready = completions.poll(100,TimeUnit.MILLISECONDS);
                if (ready!=null) {
                    ready.get();
                    completed++;
                }
            }
            checkCancelled(cancelled);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("音频读取已取消");
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException("未能读取录像音频字节",cause);
        } catch (RejectedExecutionException busy) {
            throw new IOException("音频读取通道繁忙，请稍后重试",busy);
        } finally {
            stopped.set(true);
            for (FutureTask<Void> task : pending) {
                if (task.cancel(true)) POOL.remove(task);
            }
        }
    }

    private static void checkRange(long position,int length,long total) throws IOException {
        if (position<0 || total<=position || length<=0 || length>total-position)
            throw new IOException("音频字节范围无效");
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedIOException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("音频读取已取消");
    }

    private void readRange(long position,int length,long total,byte[] output,int offset,BooleanSupplier cancelled)
            throws IOException {
        checkCancelled(cancelled);
        long last = position + length - 1L;
        String expected = "bytes " + position + "-" + last + "/" + total;
        try (ReplayMediaGateway.Reply reply=source.openAudioRange("bytes="+position+"-"+last)) {
            if (reply.status!=206 || reply.body==null || reply.length!=length || !expected.equals(reply.contentRange))
                throw new IOException("录播站未返回所请求的精确音频范围");
            for (int done=0; done<length;) {
                checkCancelled(cancelled);
                int read=reply.body.read(output,offset+done,length-done);
                if (read<=0) throw new EOFException("录像音频字节读取中断");
                done += read;
            }
            checkCancelled(cancelled);
        }
    }
}
