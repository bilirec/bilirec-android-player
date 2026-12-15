package io.github.bilirec.localplayer;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

// Supply an interleaved fast-start MP4 and seek triples in seconds, video
// keyframe byte offset, audio byte offset. Hold the old transfer open.
class SeekCheck implements ReplayMediaGateway.Source {
 final byte[] original;
 final AtomicInteger received=new AtomicInteger();
 final List<Integer> starts=Collections.synchronizedList(new ArrayList<>());
 final ReplayPlaybackBuffer buffer=new ReplayPlaybackBuffer(this);
 final CountDownLatch done=new CountDownLatch(1);
 SeekCheck(String file,boolean disk)throws Exception{
  original=Files.readAllBytes(Paths.get(file));
  if(disk)buffer.cacheDirectory=new File(System.getProperty("java.io.tmpdir"));
 }
 public ReplayPlaybackBuffer playbackBuffer(){return buffer;}
 public long knownSize(){return original.length;}
 public void recordReceivedBytes(int n){received.addAndGet(n);}
 public long receivedBytes(){return received.get();}
 public ReplayMediaGateway.Reply open(String range,boolean head)throws IOException{
  int first=Integer.parseInt(range.substring(6,range.indexOf('-')));
  starts.add(first);
  int length=original.length;
  return new ReplayMediaGateway.Reply(206,length-first,"bytes "+first+"-"+(length-1)+"/"+length,
    new ByteArrayInputStream(original,first,length-first){
     @Override public int read(byte[] out,int off,int count){
      int cap=first==0?1500000:first+1100000;
      if(pos>=cap)try{done.await(20,TimeUnit.SECONDS);}catch(InterruptedException e){return -1;}
      return super.read(out,off,Math.min(8191,Math.min(count,Math.max(1,cap-pos))));
     }
    },"\"test\"");
 }
 void check(ReplayDecoderInput input,int start,int length)throws Exception{
  byte[] dest=new byte[length];
  int used=0;
  while(used<length){
    int n=input.readAt(start+used,dest,used,length-used);
    if(n<1)throw new AssertionError();
    used+=n;
  }
  if(!Arrays.equals(dest,0,length,original,start,start+length))throw new AssertionError();
 }
 void run(String[] args)throws Exception{
  try(ReplayDecoderInput video=new ReplayDecoderInput(this);ReplayMediaGateway gateway=new ReplayMediaGateway()){
   String url=gateway.share((range,head)->buffer.open(range,head));
   check(video,0,900000);
   try(ReplayMediaGateway.Reply old=buffer.open("bytes=700000-",false)){
    if(old.body.read()<0)throw new AssertionError();
    // Stall an actual FFmpeg-style read exactly at the unbuffered edge.
    FutureTask<Boolean> blocked=new FutureTask<>(()->{
      try{video.readAt(1500000,new byte[16],0,16);return false;}
      catch(InterruptedIOException expected){return true;}
    });
    Thread reader=new Thread(blocked);
    reader.start();
    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
    while(reader.getState()!=Thread.State.TIMED_WAITING && System.nanoTime()<deadline)Thread.sleep(2);
    buffer.prioritize(Long.parseLong(args[1])*1000);
    buffer.wakeDecoder(reader);
    if(!blocked.get(2,TimeUnit.SECONDS))throw new AssertionError("stale read");
    System.out.println("PASS cancelled old decoder wait, original HTTP response remains stalled");
    for(int i=1;i<args.length;i+=3){
     int t=Integer.parseInt(args[i]),v=Integer.parseInt(args[i+1]),a=Integer.parseInt(args[i+2]);
     long before=System.nanoTime();
     buffer.prioritize(t*1000L);
     int n=starts.size();
     if(i%2==0)check(video,v,100000);
     HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
     c.setRequestProperty("Range","bytes="+a+"-"+(a+65535));
     c.setReadTimeout(2800);
     try(InputStream in=c.getInputStream()){
      if(c.getResponseCode()!=206 || !Arrays.equals(in.readAllBytes(),Arrays.copyOfRange(original,a,a+65536)))throw new AssertionError();
     }
     check(video,v,500000);
     if(starts.size()!=n+1 || starts.get(n)>Math.min(a,v) || starts.get(n)<v-600000)
      throw new AssertionError(starts);
     System.out.println("PASS "+t+"s one new GET from "+starts.get(n)+" in "+(System.nanoTime()-before)/1000000+"ms "+buffer.state(t));
    }
    buffer.prioritize(3000);
    check(video,800000,40000);
    if(starts.size()!=1+(args.length-1)/3)throw new AssertionError(starts);
    System.out.println("PASS retained prefix, "+starts);
   }
  }finally{buffer.stop();done.countDown();}
 }
 public static void main(String[] args)throws Exception{
  for(boolean disk:new boolean[]{true,false})new SeekCheck(args[0],disk).run(args);
 }
}
