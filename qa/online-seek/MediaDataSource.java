package android.media;
import java.io.*;
public abstract class MediaDataSource implements Closeable {
 public abstract long getSize() throws IOException;
 public abstract int readAt(long pos,byte[] out,int offset,int size) throws IOException;
}
