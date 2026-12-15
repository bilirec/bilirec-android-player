package io.github.bilirec.localplayer;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Reads the MP4 movie header without downloading the media data or sample tables. */
final class ReplayMovieDuration {
    private static final int MOOV = 0x6d6f6f76, MVHD = 0x6d766864;
    private final ReplayMediaGateway.Source source;
    private final long size;
    private long start = -1;
    private ByteBuffer page;
    private int requests;

    ReplayMovieDuration(ReplayMediaGateway.Source source,long size) {
        this.source = source;
        this.size = size;
    }

    double seconds() throws IOException {
        long pos = 0, limit = size;
        boolean movie = false;
        for (int boxes=0; boxes<64 && limit-pos>=8; boxes++) {
            ByteBuffer header = at(pos,8);
            long length = header.getInt() & 0xffffffffL;
            int type = header.getInt();
            int prefix = length == 1 ? 16 : 8;
            if (length == 1) length = at(pos+8,8).getLong();
            else if (length == 0) length = limit-pos;
            if (length < prefix || length > limit-pos) return 0;
            if (!movie && type == MOOV) {
                movie = true;
                limit = pos+length;
                pos += prefix;
                continue;
            }
            if (movie && type == MVHD && length >= prefix+20) {
                long data = pos+prefix;
                int version = at(data,1).get() & 255;
                if (version > 1 || version == 1 && length < prefix+32) return 0;
                ByteBuffer fields = at(data + (version==1 ? 20 : 12), version==1 ? 12 : 8);
                long scale = fields.getInt() & 0xffffffffL;
                long duration = version==1 ? fields.getLong() : fields.getInt() & 0xffffffffL;
                if (scale==0 || duration<=0 || version==0 && duration==0xffffffffL) return 0;
                return (double)duration/scale;
            }
            pos += length;
        }
        return 0;
    }

    private ByteBuffer at(long offset,int count) throws IOException {
        if (offset<0 || offset>size-count) throw new IOException("MP4 文件头不完整");
        if (page==null || offset<start || offset-start>page.capacity()-count) {
            if (++requests>12) throw new IOException("此 MP4 的时长暂不可用");
            int length=(int)Math.min(4096,size-offset);
            try (ReplayMediaGateway.Reply part=source.open("bytes="+offset+"-"+(offset+length-1),false)) {
                if (part.status!=206 || part.length!=length || part.body==null ||
                        !("bytes "+offset+"-"+(offset+length-1)+"/"+size).equals(part.contentRange))
                    throw new IOException("无法读取 MP4 时长");
                byte[] data=new byte[length];
                new DataInputStream(part.body).readFully(data);
                start=offset;
                page=ByteBuffer.wrap(data);
            }
        }
        page.position((int)(offset-start));
        return page;
    }
}
