package io.github.bilirec.localplayer;

import android.content.res.AssetFileDescriptor;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;

/** Builds a seekable local MP4 from the original TS or fMP4 packet timestamps and payloads. */
final class ReplayContainerRemux {
    static void convert(AssetFileDescriptor source, File output, ReplayFlvRemux.Progress progress) throws IOException {
        try {
            System.loadLibrary("replayremux");
        } catch (LinkageError unavailable) {
            throw new IOException("无法准备这段录像", unavailable);
        }
        int mode = ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_CREATE;
        try (ParcelFileDescriptor target = ParcelFileDescriptor.open(output, mode)) {
            int result = copyTracks(source.getParcelFileDescriptor().getFd(), source.getStartOffset(),
                    source.getLength(), target.getFd(), progress);
            if (result < 0) throw new IOException("无法读取录像的音视频轨道，请确认文件已录制完整");
        }
    }

    private static native int copyTracks(int input, long offset, long length, int output, ReplayFlvRemux.Progress progress);
    private ReplayContainerRemux() {}
}
