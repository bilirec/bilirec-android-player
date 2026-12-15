package io.github.bilirec.localplayer;

import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.media.Image;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.concurrent.CancellationException;

/** Buffer-based I420 compositor for devices without a recordable EGL surface. */
final class ReplayYuv implements AutoCloseable {
    private final int width;
    private final int height;
    private final int rotation;
    private final byte[] frame;
    private final byte[] heldPicture;
    private final ReplayPaint paint;
    private final PlaneMap luma;
    private final PlaneMap blue;
    private final PlaneMap red;
    private final int[] overlayColumns;
    private final int[] overlayRows;
    private final int[] overlayStarts;
    private final int[] overlayEnds;
    private int[] overlayPixels;
    private byte[] encoderRow;
    private boolean softwarePicture;

    ReplayYuv(int width, int height, int rotation, JSONObject overlay, double start, double end) {
        this(width,height,rotation,overlay,start,end,null);
    }

    ReplayYuv(int width, int height, int rotation, JSONObject overlay, double start, double end, Bitmap boardingBadge) {
        this(width,height,rotation,overlay,start,end,boardingBadge,ReplayFonts.SYSTEM);
    }

    ReplayYuv(int width, int height, int rotation, JSONObject overlay, double start, double end,
              Bitmap boardingBadge, ReplayFonts.Faces fonts) {
        this.width = width;
        this.height = height;
        this.rotation = rotation;
        frame = new byte[width * height * 3 / 2];
        JSONObject settings = overlay == null ? null : overlay.optJSONObject("options");
        boolean hasEvents = overlay != null && (overlay.optJSONArray("events") != null
                && overlay.optJSONArray("events").length() != 0 || overlay.optJSONArray("cues") != null
                && overlay.optJSONArray("cues").length() != 0);
        heldPicture = settings != null && settings.optInt("engineVersion") >= 4 && hasEvents
                ? new byte[frame.length] : null;
        paint = new ReplayPaint(width, height, overlay, start, end, boardingBadge,fonts);
        luma = new PlaneMap(width,height);
        blue = new PlaneMap(width / 2,height / 2);
        red = new PlaneMap(width / 2,height / 2);
        overlayColumns = new int[width];
        overlayRows = new int[height];
        overlayStarts = new int[height];
        overlayEnds = new int[height];
    }

    boolean canRedraw() { return heldPicture != null; }

    void loadPicture(ReplayExportDecoder decoder) throws IOException {
        decoder.copyPicture(heldPicture == null ? frame : heldPicture, width, height, rotation);
        softwarePicture = true;
    }

    int draw(Image decoded, ByteBuffer output, double videoTime, ReplayEncoder.Progress progress)
            throws IOException {
        if (output == null || output.capacity() < frame.length) {
            throw new IOException("设备编解码器未提供离线压制所需的 YUV 缓冲区");
        }
        byte[] result=renderFrame(decoded,videoTime,progress);
        output.clear();
        output.put(result);
        return frame.length;
    }

    void drawEncoderImage(Image decoded, Image destination, double videoTime, ReplayEncoder.Progress progress)
            throws IOException {
        if (destination == null || destination.getFormat() != ImageFormat.YUV_420_888) {
            throw new IOException("硬件编码器没有提供可写入的灵活 YUV 图像");
        }
        Rect crop = destination.getCropRect();
        Image.Plane[] planes = destination.getPlanes();
        if (planes.length != 3 || crop.width() < width || crop.height() < height ||
                (crop.left & 1) != 0 || (crop.top & 1) != 0) {
            throw new IOException("硬件编码器的 YUV 平面尺寸不匹配");
        }
        byte[] result=renderFrame(decoded,videoTime,progress);
        int area = width * height;
        copyToEncoderPlane(planes[0],crop.left,crop.top,width,height,result,0,progress);
        copyToEncoderPlane(planes[1],crop.left / 2,crop.top / 2,width / 2,height / 2,result,area,progress);
        copyToEncoderPlane(planes[2],crop.left / 2,crop.top / 2,width / 2,height / 2,result,area + area / 4,progress);
    }

    private void copyToEncoderPlane(Image.Plane plane, int left,int top,int columns,int rows,byte[] picture,int offset,
                                    ReplayEncoder.Progress progress) throws IOException {
        ByteBuffer pixels = plane.getBuffer();
        int rowStride = plane.getRowStride(), columnStride = plane.getPixelStride();
        int start = pixels.position() + top * rowStride + left * columnStride;
        long last = (long)start + (long)(rows - 1) * rowStride + (long)(columns - 1) * columnStride;
        if (rowStride < 1 || columnStride < 1 || start < 0 || last >= pixels.limit() || pixels.isReadOnly()) {
            throw new IOException("硬件编码器的 YUV 平面布局无法写入");
        }
        if (columnStride == 1 && rowStride == columns) {
            checkCancelled(progress);
            pixels.position(start);
            pixels.put(picture,offset,columns*rows);
            return;
        }
        int span = columnStride == 2 ? 2*columns-1 : 0;
        if (span>0 && (encoderRow==null || encoderRow.length<span)) encoderRow=new byte[span];
        int initialPosition=pixels.position();
        for (int y = 0; y < rows; y++) {
            if ((y & 31) == 0) checkCancelled(progress);
            int target = start + y * rowStride, source = offset + y * columns;
            if (columnStride == 1) {
                pixels.position(target);
                pixels.put(picture,source,columns);
            } else if (columnStride == 2) {
                // U and V may alias one interleaved allocation. Preserve the neighbour
                // component and never include row padding or the byte after the last sample.
                pixels.position(target);
                pixels.get(encoderRow,0,span);
                for (int x=0;x<columns;x++) encoderRow[2*x]=picture[source+x];
                pixels.position(target);
                pixels.put(encoderRow,0,span);
            } else {
                for(int x = 0; x < columns; x++) pixels.put(target + x * columnStride,picture[source + x]);
            }
        }
        if (columnStride==2) pixels.position(initialPosition);
    }

    private byte[] renderFrame(Image decoded, double videoTime, ReplayEncoder.Progress progress) throws IOException {
        int area = width * height;
        byte[] base = heldPicture == null ? frame : heldPicture;
        if (decoded != null) {
            try {
                if (decoded.getFormat() != ImageFormat.YUV_420_888) throw new UnreadablePicture(null);
                Rect crop = decoded.getCropRect();
                Image.Plane[] source = decoded.getPlanes();
                if (crop.width() < 2 || crop.height() < 2 || source.length != 3) throw new UnreadablePicture(null);
                luma.configure(source[0],crop,1,rotation);
                blue.configure(source[1],crop,2,rotation);
                red.configure(source[2],crop,2,rotation);
                luma.copyTo(base, 0, progress);
                blue.copyTo(base, area, progress);
                red.copyTo(base, area + area / 4, progress);
            } catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException | BufferUnderflowException error) {
                if (error instanceof CancellationException) throw error;
                throw new UnreadablePicture(error);
            }
        } else if (heldPicture == null && !softwarePicture) throw new IOException("缺少用于合成的画面");
        boolean changed = paint.render(videoTime);
        Bitmap overlay = paint.bitmap();
        if (overlay != null && (changed || overlayPixels == null)) updateOverlay(overlay);

        if (overlay == null) return base;
        if (base != frame) System.arraycopy(base, 0, frame, 0, frame.length);
        for (int y = 0; y < height; y++) {
            if ((y & 31) == 0) checkCancelled(progress);
            int overlayRow = overlayRows[y], offset = width * y;
            for (int x = overlayStarts[y]; x < overlayEnds[y]; x++) {
                int pixel = overlayPixels[overlayRow + overlayColumns[x]];
                int alpha = pixel >>> 24;
                if (alpha > 0) frame[offset + x] = (byte) blend(frame[offset + x] & 255, pixel & 255, alpha);
            }
        }
        int uvWidth = width / 2, uvHeight = height / 2, redOffset = area + area / 4;
        for (int y = 0; y < uvHeight; y++) {
            if ((y & 31) == 0) checkCancelled(progress);
            int row = y * uvWidth;
            int start = Math.min(overlayStarts[y * 2], overlayStarts[y * 2 + 1]) / 2;
            int end = (Math.max(overlayEnds[y * 2], overlayEnds[y * 2 + 1]) + 1) / 2;
            for (int x = start; x < end; x++) {
                int col0 = overlayColumns[x * 2], col1 = overlayColumns[x * 2 + 1];
                int row0 = overlayRows[y * 2], row1 = overlayRows[y * 2 + 1];
                int first = overlayPixels[row0 + col0], second = overlayPixels[row0 + col1];
                int third = overlayPixels[row1 + col0], fourth = overlayPixels[row1 + col1];
                int a = first >>> 24, b = second >>> 24, c = third >>> 24, d = fourth >>> 24;
                int alpha = a + b + c + d;
                if (alpha > 0) {
                    int u = area + row + x, v = redOffset + row + x;
                    frame[u] = (byte) blendChroma(frame[u] & 255,16,alpha,first,second,third,fourth,a,b,c,d);
                    frame[v] = (byte) blendChroma(frame[v] & 255,8,alpha,first,second,third,fourth,a,b,c,d);
                }
            }
        }
        return frame;
    }

    static final class UnreadablePicture extends IOException {
        UnreadablePicture(Throwable cause) { super("设备解码器未提供可读的 YUV 图像", cause); }
    }

    private void updateOverlay(Bitmap overlay) {
        int rasterWidth = overlay.getWidth(), rasterHeight = overlay.getHeight();
        if (overlayPixels == null) {
            overlayPixels = new int[rasterWidth * rasterHeight];
            for (int x = 0; x < width; x++) overlayColumns[x] = x * rasterWidth / width;
            for (int y = 0; y < height; y++) overlayRows[y] = (y * rasterHeight / height) * rasterWidth;
        }
        overlay.getPixels(overlayPixels,0,rasterWidth,0,0,rasterWidth,rasterHeight);
        int outputRow = 0;
        for (int row = 0; row < rasterHeight; row++) {
            int start = rasterWidth, end = 0, offset = row * rasterWidth;
            for (int x = 0; x < rasterWidth; x++) {
                int pixel = overlayPixels[offset + x];
                if (pixel >>> 24 == 0) continue;
                start = Math.min(start, x);
                end = x + 1;
                int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
                int y = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                int cb = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                int cr = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                overlayPixels[offset + x] = (pixel & 0xff000000) | (cb << 16) | (cr << 8) | y;
            }
            while (outputRow < height && overlayRows[outputRow] == offset) {
                overlayStarts[outputRow] = (start * width + rasterWidth - 1) / rasterWidth;
                overlayEnds[outputRow] = (end * width + rasterWidth - 1) / rasterWidth;
                outputRow++;
            }
        }
    }

    private static int blend(int background,int foreground,int alpha) {
        return (background * (255 - alpha) + foreground * alpha + 127) / 255;
    }

    private static int blendChroma(int background,int shift,int alpha,int first,int second,int third,int fourth,
                                   int a,int b,int c,int d) {
        int foreground = ((first >>> shift) & 255) * a + ((second >>> shift) & 255) * b
                + ((third >>> shift) & 255) * c + ((fourth >>> shift) & 255) * d;
        return (background * (1020 - alpha) + foreground + 510) / 1020;
    }

    private static void checkCancelled(ReplayEncoder.Progress progress) {
        if (progress.cancelled() || Thread.currentThread().isInterrupted()) throw new CancellationException("已暂停压制");
    }

    @Override public void close() { paint.close(); }

    private static final class PlaneMap {
        private final int[] columns;
        private final int[] rows;
        private ByteBuffer pixels;
        private boolean contiguous, packed;
        private byte[] interleavedRow;
        private int lastStart = -1, lastWidth, lastHeight, lastRowStride, lastColumnStride, lastRotation = -1;

        PlaneMap(int width,int height) {
            columns = new int[width];
            rows = new int[height];
        }

        void configure(Image.Plane plane,Rect crop,int subsampling,int rotation) {
            pixels = plane.getBuffer();
            int rowStride = plane.getRowStride(), columnStride = plane.getPixelStride();
            int left = crop.left / subsampling, top = crop.top / subsampling;
            int width = (crop.right + subsampling - 1) / subsampling - left;
            int height = (crop.bottom + subsampling - 1) / subsampling - top;
            int start = pixels.position() + top * rowStride + left * columnStride;
            if (start == lastStart && width == lastWidth && height == lastHeight && rowStride == lastRowStride
                    && columnStride == lastColumnStride && rotation == lastRotation) return;
            lastStart = start;
            lastWidth = width;
            lastHeight = height;
            lastRowStride = rowStride;
            lastColumnStride = columnStride;
            lastRotation = rotation;
            boolean transposed = rotation == 90 || rotation == 270;
            int across = transposed ? height : width;
            int down = transposed ? width : height;
            int acrossStride = transposed ? rowStride : columnStride;
            int downStride = transposed ? columnStride : rowStride;
            boolean reverseColumns = rotation == 90 || rotation == 180;
            boolean reverseRows = rotation == 180 || rotation == 270;
            contiguous = !reverseColumns && !transposed && across == columns.length && acrossStride == 1;
            packed = contiguous && !reverseRows && down == rows.length && downStride == columns.length;
            // Bulk read the common semiplanar row instead of calling into a direct
            // ByteBuffer separately for every chroma sample.
            if (!transposed && across==columns.length && columnStride==2) {
                int span=2*across-1;
                if (interleavedRow==null || interleavedRow.length!=span) interleavedRow=new byte[span];
            } else interleavedRow=null;
            if (!contiguous) {
                for (int x = 0; x < columns.length; x++) {
                    int index = x * across / columns.length;
                    columns[x] = (reverseColumns ? across - 1 - index : index) * acrossStride;
                }
            }
            for (int y = 0; y < rows.length; y++) {
                int index = y * down / rows.length;
                rows[y] = start + (reverseRows ? down - 1 - index : index) * downStride;
            }
        }

        void copyTo(byte[] target, int offset, ReplayEncoder.Progress progress) {
            int size = columns.length * rows.length;
            if (packed && rows[0] >= 0 && rows[0] <= pixels.limit() - size) {
                pixels.position(rows[0]);
                pixels.get(target, offset, size);
                return;
            }
            for (int y = 0; y < rows.length; y++) {
                if ((y & 31) == 0) checkCancelled(progress);
                copyRow(y, target, offset + y * columns.length);
            }
        }

        void copyRow(int row, byte[] target, int offset) {
            int from = rows[row];
            if (contiguous && from >= 0 && from <= pixels.limit() - columns.length) {
                pixels.position(from);
                pixels.get(target, offset, columns.length);
                return;
            }
            if (interleavedRow!=null) {
                pixels.position(from);
                pixels.get(interleavedRow,0,interleavedRow.length);
                for (int x=0;x<columns.length;x++) target[offset+x]=interleavedRow[columns[x]];
                return;
            }
            for (int x = 0; x < columns.length; x++) {
                target[offset + x] = pixels.get(from + (contiguous ? x : columns[x]));
            }
        }
    }
}
