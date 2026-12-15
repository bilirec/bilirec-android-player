package io.github.bilirec.localplayer;

import android.content.Context;
import android.media.MediaDataSource;
import android.net.Uri;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;

/** Audio-only, seekable view for platform extractors that reject the accompanying video track. */
final class ReplayExportAudio extends MediaDataSource {
    private final MediaDataSource file;
    private final ReplayMp4AudioIndex index;
    private final ReplayAudioM4a m4a;

    private ReplayExportAudio(MediaDataSource file, ReplayMp4AudioIndex index) throws IOException {
        this.file = file;
        this.index = index;
        m4a = ReplayAudioM4a.create(index.mvhd, index.audioTrak, index.chunkLengths);
    }

    // For a raw TS where native MP4 repackaging was unavailable, retain the platform's track selection.
    static ReplayExportAudio open(Context context, Uri uri, boolean platformOpened) throws IOException {
        MediaDataSource input = ReplayVideoPackets.openData(context, uri, null);
        boolean taken = false;
        try {
            ReplayMp4AudioIndex.Reader reader = new ReplayMp4AudioIndex.Reader() {
                public long size() throws IOException { return input.getSize(); }
                public byte[] read(long position, int length) throws IOException {
                    byte[] data = new byte[length];
                    for (int done = 0; done < length;) {
                        int count = input.readAt(position + done, data, done, length - done);
                        if (count <= 0) throw new IOException("无法读取录像音轨");
                        done += count;
                    }
                    return data;
                }
            };
            if (platformOpened && reader.size() >= ReplayRecordingFormat.TS.probeLength()) {
                byte[] sample = reader.read(0, ReplayRecordingFormat.TS.probeLength());
                if (sample[0] == 0x47 || sample[4] == 0x47) {
                    try {
                        ReplayRecordingFormat.TS.verifyHeader(new ByteArrayInputStream(sample));
                        return null;
                    } catch (IOException notTransportStream) {
                        // Fall through to the movie's track directory.
                    }
                }
            }
            if (!ReplayMp4AudioIndex.hasAudioTrack(reader)) return null;
            ReplayExportAudio projection = new ReplayExportAudio(input, ReplayMp4AudioIndex.parse(reader));
            taken = true;
            return projection;
        } finally {
            if (!taken) input.close();
        }
    }

    @Override public long getSize() { return m4a.fileSize; }

    @Override public int readAt(long position, byte[] output, int offset, int size) throws IOException {
        if (size == 0) return 0;
        if (position >= m4a.fileSize) return -1;
        if (position < 0) throw new IOException("无法读取录像音轨");
        int requested = (int)Math.min(size, m4a.fileSize - position);
        int done = 0;
        if (position < m4a.header.length) {
            int n = Math.min(requested, m4a.header.length - (int)position);
            System.arraycopy(m4a.header, (int)position, output, offset, n);
            if (n == requested) return n;
            position += n;
            done = n;
        }
        int chunk = Arrays.binarySearch(m4a.chunkOffsets, position);
        if (chunk < 0) chunk = -chunk - 2;
        while (done < requested) {
            long within = position - m4a.chunkOffsets[chunk];
            int n = (int)Math.min(requested - done, index.chunkLengths[chunk] - within);
            int count = file.readAt(index.chunkOffsets[chunk] + within, output, offset + done, n);
            if (count <= 0) throw new IOException("无法读取录像音轨");
            position += count;
            done += count;
            if (within + count == index.chunkLengths[chunk]) chunk++;
        }
        return done;
    }

    @Override public void close() throws IOException { file.close(); }
}
