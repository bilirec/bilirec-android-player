package io.github.bilirec.localplayer;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;

/** Transfers the decoded picture directly onto the encoder's GPU surface. */
final class ReplayGl implements AutoCloseable {
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;
    private static final int VIDEO_TEXTURE = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
    private static final int RGBA_TEXTURE = GLES20.GL_TEXTURE_2D;
    private static final int POSITION_ATTRIBUTE = 0, COORDINATE_ATTRIBUTE = 1;
    private static final float[] POSITIONS = {-1, -1, 1, -1, -1, 1, 1, 1};
    private static final float[] BITMAP_COORDS = {0, 1, 1, 1, 0, 0, 1, 0};
    private static final String VERTEX =
            "attribute vec4 aPosition; attribute vec4 aCoord; varying vec2 vCoord; uniform mat4 uMatrix;"
                    + "void main(){gl_Position=aPosition;vCoord=(uMatrix*aCoord).xy;}";
    private static final String VIDEO_FRAGMENT =
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float;"
                    + "varying vec2 vCoord; uniform samplerExternalOES uTexture;"
                    + "void main(){gl_FragColor=texture2D(uTexture,vCoord);}";
    private static final String OVERLAY_FRAGMENT =
            "precision mediump float; varying vec2 vCoord; uniform sampler2D uTexture;"
                    + "void main(){gl_FragColor=texture2D(uTexture,vCoord);}";
    private static final String NATIVE_OVERLAY_FRAGMENT = "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n"
            + "#else\nprecision mediump float;\n#endif\nvarying vec2 vCoord; uniform sampler2D uTexture;"
            + "void main(){gl_FragColor=texture2D(uTexture,vCoord);}";
    private static final float[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

    private final Surface encoderInput;
    private final int width, height;
    private final Object frameMonitor = new Object();
    private final float[] transform = new float[16];
    private final FloatBuffer positions = buffer(POSITIONS);
    private final FloatBuffer spritePositions = buffer(POSITIONS);
    private final FloatBuffer bitmapCoords = buffer(BITMAP_COORDS);
    private final FloatBuffer videoCoords;
    private final boolean spriteChat;
    private final boolean pixelAligned;
    private final boolean nativePatches;
    private final boolean batchChat;
    private final boolean reuseDrawState;
    private final FloatBuffer chatVertices;
    private static final int GLYPHS_PER_BATCH = 32, FLOATS_PER_GLYPH = 24;
    private GlyphAtlas glyphAtlas;
    private boolean atlasUnavailable;
    private final int[] patchTextures=new int[ReplayPaint.LAYER_COUNT];
    private final int[] patchRevisions=new int[ReplayPaint.LAYER_COUNT];
    private final int[] patchFilters=new int[ReplayPaint.LAYER_COUNT];
    private final FloatBuffer[] patchPositions=new FloatBuffer[ReplayPaint.LAYER_COUNT];
    private final int[] textureWidths=new int[ReplayPaint.LAYER_COUNT],textureHeights=new int[ReplayPaint.LAYER_COUNT];
    private final int[] barTextures=new int[5],barColors=new int[5];
    private final ByteBuffer barPixel=ByteBuffer.allocateDirect(4);
    private int textureLimit;
    private final boolean hasEvents;
    private final IdentityHashMap<ReplayPaint.Bullet, ActiveSprite> sprites = new IdentityHashMap<>();
    private final LinkedHashMap<GlyphKey, Sprite> glyphs = new LinkedHashMap<>(32, .75f, true);
    private int cacheBytes;
    private static final int MAX_CACHED_BYTES = 4 * 1024 * 1024;
    private final int[] textureToDelete = new int[1];
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface window = EGL14.EGL_NO_SURFACE;
    private SurfaceTexture decodedTexture;
    private Surface decodedSurface;
    private HandlerThread callbacks;
    private ReplayPaint overlay;
    private boolean hasFrame, overlayAllocated, overlayVisible;
    private int videoTexture, overlayTexture, spriteFrame;
    private int activeProgram;
    private FloatBuffer activeCoordinates;
    private boolean staticVideoPosition;
    private Quad video, decorations;

    private static final class Sprite {
        final int texture;
        final float width, height;
        final float originX, originY;
        final boolean atlas;
        final float u0, v0, u1, v1;
        int lastFrame;
        final int bytes;

        Sprite(int texture, ReplayPaint.Glyph glyph, int x, int y, int atlasSize) {
            this.texture = texture;
            width = glyph.width;
            height = glyph.height;
            originX = glyph.originX;
            originY = glyph.originY;
            atlas = atlasSize>0;
            float dimension = Math.max(1,atlasSize);
            u0 = x/dimension;
            v0 = y/dimension;
            u1 = atlas ? (x+glyph.bitmap.getWidth())/dimension : 1;
            v1 = atlas ? (y+glyph.bitmap.getHeight())/dimension : 1;
            bytes = atlas ? 0 : glyph.bitmap.getByteCount();
        }
    }

    // Glyphs include transparent padding. Keep an extra pixel between slots
    // so bilinear filtering remains confined to the original glyph edges.
    private static final class GlyphAtlas {
        final int texture, size, framebuffer;
        int x=1, y=1, rowHeight, lastResetFrame;
        boolean full;
        GlyphAtlas(int texture,int size,int framebuffer) {
            this.texture=texture;
            this.size=size;
            this.framebuffer=framebuffer;
        }

        boolean clear(boolean attach) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,framebuffer);
            try {
                if (attach) {
                    GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,
                            RGBA_TEXTURE,texture,0);
                    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)
                        return false;
                }
                GLES20.glClearColor(0,0,0,0);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                return true;
            } finally {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            }
        }

        Sprite put(ReplayPaint.Glyph glyph) {
            Bitmap pixels=glyph.bitmap;
            int w=pixels.getWidth(), h=pixels.getHeight();
            if (w>size-2 || h>size-2) return null;
            if (x+w>=size) {
                x=1;
                y+=rowHeight+1;
                rowHeight=0;
            }
            if (y+h>=size) {
                full=true;
                return null;
            }
            Sprite sprite=new Sprite(texture,glyph,x,y,size);
            GLES20.glBindTexture(RGBA_TEXTURE,texture);
            GLUtils.texSubImage2D(RGBA_TEXTURE,0,x,y,pixels);
            x+=w+1;
            rowHeight=Math.max(rowHeight,h);
            return sprite;
        }

        void reset(int frame) {
            // Linear sampling at a slot edge can see a gutter texel, including after reuse.
            clear(false);
            x=y=1;
            rowHeight=0;
            lastResetFrame=frame;
            full=false;
        }
    }

    private static final class ActiveSprite {
        final Sprite sprite;
        int lastFrame;
        ActiveSprite(Sprite sprite) { this.sprite = sprite; }
    }

    // The same emoji text can refer to different station images. Runs compare the decoded
    // Bitmap identities as well as text, so those glyphs never share a texture by accident.
    private static final class GlyphKey {
        final String text;
        final List<Object> runs;
        final int color;
        final float font, width;
        final int hash;
        GlyphKey(ReplayPaint.Bullet bullet) {
            text = bullet.text;
            runs = bullet.runs;
            color = bullet.color();
            font = bullet.font;
            width = bullet.width;
            int style = ((text.hashCode() * 31 + Objects.hashCode(runs)) * 31 + color) * 31 + Float.floatToIntBits(font);
            hash = style * 31 + Float.floatToIntBits(width);
        }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            if (!(other instanceof GlyphKey)) return false;
            GlyphKey key = (GlyphKey) other;
            return color == key.color && font == key.font && width == key.width
                    && text.equals(key.text) && Objects.equals(runs, key.runs);
        }
    }

    ReplayGl(Surface destination, int width, int height, int sourceWidth, int sourceHeight, int rotation,
             JSONObject overlayData, double start, double end) throws IOException {
        this(destination,width,height,sourceWidth,sourceHeight,rotation,overlayData,start,end,null);
    }

    ReplayGl(Surface destination, int width, int height, int sourceWidth, int sourceHeight, int rotation,
             JSONObject overlayData, double start, double end, Bitmap boardingBadge) throws IOException {
        this(destination,width,height,sourceWidth,sourceHeight,rotation,overlayData,start,end,boardingBadge,ReplayFonts.SYSTEM);
    }

    ReplayGl(Surface destination, int width, int height, int sourceWidth, int sourceHeight, int rotation,
             JSONObject overlayData, double start, double end, Bitmap boardingBadge, ReplayFonts.Faces fonts) throws IOException {
        this.encoderInput = destination;
        this.width = width;
        this.height = height;
        this.videoCoords = buffer(videoCoords(rotation));
        JSONObject options = overlayData == null ? null : overlayData.optJSONObject("options");
        // Older engines combine all decorations in one texture. If they receive the
        // middle order explicitly, include chat in that raster so subtitles stay above it.
        nativePatches = options != null && options.optInt("engineVersion") >= 6;
        spriteChat = options != null && options.optInt("engineVersion") >= 2
                && (nativePatches || ReplayPaint.chatLayer(options)!=ReplayPaint.CHAT_ABOVE_CARDS);
        pixelAligned = options != null && options.optInt("engineVersion") >= 4;
        batchChat = options != null && options.optInt("engineVersion") >= 11;
        reuseDrawState = options != null && options.optInt("engineVersion") >= 13;
        chatVertices = batchChat ? buffer(new float[GLYPHS_PER_BATCH*FLOATS_PER_GLYPH]) : null;
        hasEvents = overlayData != null && (overlayData.optJSONArray("events") != null
                && overlayData.optJSONArray("events").length() > 0 || overlayData.optJSONArray("cues") != null
                && overlayData.optJSONArray("cues").length() > 0);
        try {
            createContext();
            video = new Quad(VIDEO_FRAGMENT);
            decorations = new Quad(nativePatches ? NATIVE_OVERLAY_FRAGMENT : OVERLAY_FRAGMENT);
            if (reuseDrawState) {
                // Both programs use the same attributes and texture unit in this private EGL context.
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glEnableVertexAttribArray(POSITION_ATTRIBUTE);
                GLES20.glEnableVertexAttribArray(COORDINATE_ATTRIBUTE);
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            }
            videoTexture = newTexture(VIDEO_TEXTURE);
            if (nativePatches) {
                int[] limit=new int[1];
                GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE,limit,0);
                if (limit[0]<=0) throw new IOException("无法读取 GPU 的纹理尺寸限制");
                textureLimit=limit[0];
            } else overlayTexture = newTexture(RGBA_TEXTURE);
            decodedTexture = new SurfaceTexture(videoTexture);
            decodedTexture.setDefaultBufferSize(sourceWidth, sourceHeight);
            callbacks = new HandlerThread("录播视频帧");
            callbacks.start();
            decodedTexture.setOnFrameAvailableListener(unused -> {
                synchronized (frameMonitor) {
                    hasFrame = true;
                    frameMonitor.notifyAll();
                }
            }, new Handler(callbacks.getLooper()));
            decodedSurface = new Surface(decodedTexture);
            overlay = new ReplayPaint(width, height, overlayData, start, end, boardingBadge,fonts);
            requireNoGlError();
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    Surface decoderSurface() {
        return decodedSurface;
    }

    private void createContext() throws IOException {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        if (display == EGL14.EGL_NO_DISPLAY
                || !EGL14.eglInitialize(display, version, 0, version, 1)) throw eglError();
        int[] request = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
        };
        EGLConfig[] config = new EGLConfig[1];
        int[] count = new int[1];
        if (!EGL14.eglChooseConfig(display, request, 0, config, 0, config.length, count, 0)
                || count[0] == 0) {
            // Mesa and some older EGL stacks do not advertise the Android recordable extension.
            // The actual codec surface creation below still checks whether rendering is possible.
            EGL14.eglGetError();
            request[request.length - 3] = EGL14.EGL_NONE;
            if (!EGL14.eglChooseConfig(display, request, 0, config, 0, config.length, count, 0)
                    || count[0] == 0) throw eglError();
        }
        context = EGL14.eglCreateContext(display, config[0], EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (context == EGL14.EGL_NO_CONTEXT) throw eglError();
        window = EGL14.eglCreateWindowSurface(display, config[0], encoderInput,
                new int[]{EGL14.EGL_NONE}, 0);
        if (window == EGL14.EGL_NO_SURFACE
                || !EGL14.eglMakeCurrent(display, window, window, context)) throw eglError();
        if (batchChat) GLES20.glViewport(0, 0, width, height);
    }

    void drawFrame(long sourceUs, long outputUs, ReplayEncoder.Progress progress, Runnable afterLatch) throws IOException {
        long expires = SystemClock.elapsedRealtime() + 8000;
        synchronized (frameMonitor) {
            while (!hasFrame) {
                if (progress.cancelled() || Thread.currentThread().isInterrupted()) throw new CancellationException("已暂停压制");
                if (SystemClock.elapsedRealtime() >= expires) throw new ReplayEncoder.CodecTimeout("没有收到解码后的画面");
                try {
                    frameMonitor.wait(120);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException("已暂停压制");
                }
            }
            hasFrame = false;
        }
        decodedTexture.updateTexImage();
        decodedTexture.getTransformMatrix(transform);
        // The external texture now owns this picture until the next updateTexImage.
        if (afterLatch != null) afterLatch.run();
        drawHeldFrame(sourceUs, outputUs);
    }

    boolean canRedraw() { return hasEvents; }

    void drawHeldFrame(long sourceUs, long outputUs) throws IOException {
        if (!batchChat) GLES20.glViewport(0, 0, width, height);
        video.draw(VIDEO_TEXTURE, videoTexture, positions, videoCoords, transform);
        double time = sourceUs * .000001;
        if (nativePatches) overlay.renderPatches(time,textureLimit);
        else if (overlay.render(time, spriteChat)) {
            Bitmap bitmap = overlay.bitmap();
            overlayVisible = bitmap != null;
            if (bitmap != null) {
                GLES20.glBindTexture(RGBA_TEXTURE, overlayTexture);
                if (overlayAllocated) GLUtils.texSubImage2D(RGBA_TEXTURE, 0, 0, 0, bitmap);
                else {
                    GLUtils.texImage2D(RGBA_TEXTURE, 0, bitmap, 0);
                    overlayAllocated = true;
                }
            }
        }
        if (batchChat ? hasLiveDecorations() : overlayVisible || spriteChat) {
            GLES20.glEnable(GLES20.GL_BLEND);
            // Android Canvas bitmaps carry premultiplied alpha.
            if (!reuseDrawState) GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            decorations.begin(bitmapCoords, IDENTITY);
            int chatLayer = overlay.chatLayer();
            if (spriteChat && chatLayer==ReplayPaint.CHAT_BELOW) drawChat(time);
            if (nativePatches) drawPatches(time);
            else if (overlayVisible) decorations.drawTexture(RGBA_TEXTURE, overlayTexture, positions);
            if (spriteChat && chatLayer==ReplayPaint.CHAT_ABOVE_ALL) drawChat(time);
            decorations.end();
            GLES20.glDisable(GLES20.GL_BLEND);
        }
        if (!EGLExt.eglPresentationTimeANDROID(display, window, outputUs * 1000)
                || !EGL14.eglSwapBuffers(display, window)) throw eglError();
        requireNoGlError();
    }

    private boolean hasLiveDecorations() {
        if (overlayVisible || !sprites.isEmpty() || !overlay.bullets().isEmpty()) return true;
        for (int i=0;i<patchTextures.length;i++) if (overlay.patch(i).visible) return true;
        return false;
    }

    private void drawPatches(double time) throws IOException {
        for (int i=0;i<patchTextures.length;i++) {
            if (i==ReplayPaint.SUBTITLE_LAYER && overlay.chatLayer()==ReplayPaint.CHAT_ABOVE_CARDS) drawChat(time);
            ReplayPaint.Patch patch=overlay.patch(i);
            if (!patch.visible) continue;
            if (patch.revision!=patchRevisions[i]) {
                if (patchTextures[i]==0) patchTextures[i]=newTexture(RGBA_TEXTURE);
                GLES20.glBindTexture(RGBA_TEXTURE,patchTextures[i]);
                Bitmap pixels=patch.bitmap;
                if (textureWidths[i]!=pixels.getWidth() || textureHeights[i]!=pixels.getHeight()) {
                    textureWidths[i]=pixels.getWidth();textureHeights[i]=pixels.getHeight();
                    GLUtils.texImage2D(RGBA_TEXTURE,0,pixels,0);
                } else GLUtils.texSubImage2D(RGBA_TEXTURE,0,0,0,pixels);
                boolean exact=textureWidths[i]==patch.right-patch.left && textureHeights[i]==patch.bottom-patch.top;
                int filter=exact ? GLES20.GL_NEAREST : GLES20.GL_LINEAR;
                if (!reuseDrawState || patchFilters[i]!=filter) {
                    GLES20.glTexParameteri(RGBA_TEXTURE,GLES20.GL_TEXTURE_MAG_FILTER,filter);
                    GLES20.glTexParameteri(RGBA_TEXTURE,GLES20.GL_TEXTURE_MIN_FILTER,filter);
                    patchFilters[i]=filter;
                }
                if (reuseDrawState) {
                    if (patchPositions[i]==null) patchPositions[i]=buffer(POSITIONS);
                    writePixelRect(patchPositions[i],patch.left,patch.top,patch.right,patch.bottom);
                }
                patchRevisions[i]=patch.revision;
            }
            if (reuseDrawState) decorations.drawTexture(RGBA_TEXTURE,patchTextures[i],patchPositions[i]);
            else drawPixelRect(patchTextures[i],patch.left,patch.top,patch.right,patch.bottom);
            if (i==ReplayPaint.SC_LAYER) drawTimers(time);
        }
    }

    // The moving end of an SC timer only needs a quad. Do not re-rasterize 4K text for it.
    private void drawTimers(double time) {
        for (int i=0;i<overlay.timerBarCount();i++) {
            ReplayPaint.TimerBar bar=overlay.timerBar(i);
            if (barTextures[i]==0 || barColors[i]!=bar.color) {
                if (barTextures[i]==0) barTextures[i]=newTexture(RGBA_TEXTURE);
                GLES20.glBindTexture(RGBA_TEXTURE,barTextures[i]);
                int a=bar.color>>>24;
                barPixel.clear();
                barPixel.put((byte)(((bar.color>>>16)&255)*a/255));
                barPixel.put((byte)(((bar.color>>>8)&255)*a/255));
                barPixel.put((byte)((bar.color&255)*a/255)).put((byte)a).flip();
                GLES20.glTexImage2D(RGBA_TEXTURE,0,GLES20.GL_RGBA,1,1,0,
                        GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,barPixel);
                barColors[i]=bar.color;
            }
            drawPixelRect(barTextures[i],bar.x,bar.y,overlay.timerBarRight(bar,time),bar.y+bar.height);
        }
    }

    private void drawPixelRect(int texture,float x,float y,float rightEdge,float bottomEdge) {
        writePixelRect(spritePositions,x,y,rightEdge,bottomEdge);
        decorations.drawTexture(RGBA_TEXTURE,texture,spritePositions);
    }

    private void writePixelRect(FloatBuffer vertices,float x,float y,float rightEdge,float bottomEdge) {
        float left=2*x/width-1,right=2*rightEdge/width-1;
        float top=1-2*y/height,bottom=1-2*bottomEdge/height;
        vertices.position(0);
        vertices.put(left).put(bottom).put(right).put(bottom)
                .put(left).put(top).put(right).put(top).position(0);
    }

    private void drawChat(double time) throws IOException {
        if (sprites.isEmpty() && overlay.bullets().isEmpty()) return;
        int frame = ++spriteFrame;
        if (glyphAtlas!=null && glyphAtlas.full && frame-glyphAtlas.lastResetFrame>=90) {
            // Reclaim inactive slots only before assembling this frame's triangles.
            sprites.values().removeIf(active -> active.sprite.atlas);
            glyphs.values().removeIf(sprite -> sprite.atlas);
            glyphAtlas.reset(frame);
        }
        float rw = overlay.rasterWidth(), rh = overlay.rasterHeight();
        int rendered = 0;
        for (ReplayPaint.Bullet bullet : overlay.bullets()) {
            float x = overlay.bulletX(bullet, time);
            if (x > rw + bullet.font || x + bullet.width < -bullet.font) continue;
            ActiveSprite active = sprites.get(bullet);
            if (active == null) {
                GlyphKey key = pixelAligned ? new GlyphKey(bullet) : null;
                Sprite cached = key == null ? null : glyphs.get(key);
                if (cached == null) {
                    ReplayPaint.Glyph glyph = overlay.glyph(bullet);
                    try {
                        cached = uploadGlyph(glyph);
                        if (key != null) {
                            glyphs.put(key, cached);
                            cacheBytes += cached.bytes;
                        }
                    } finally {
                        glyph.bitmap.recycle();
                    }
                }
                active = new ActiveSprite(cached);
                sprites.put(bullet, active);
            }
            Sprite sprite = active.sprite;
            active.lastFrame = frame;
            sprite.lastFrame = frame;
            rendered++;
            float sx = x - sprite.originX;
            float sy = bullet.y - sprite.originY;
            if (pixelAligned) {
                sx = Math.round(sx * width / rw) * rw / width;
                sy = Math.round(sy * height / rh) * rh / height;
            }
            float left = 2 * sx / rw - 1;
            float right = left + 2 * sprite.width / rw;
            float top = 1 - 2 * sy / rh;
            float bottom = top - 2 * sprite.height / rh;
            if (sprite.atlas) {
                if (chatVertices.remaining()<FLOATS_PER_GLYPH) flushGlyphs();
                appendGlyph(sprite,left,bottom,right,top);
            } else {
                // Preserve the original alpha-compositing order for large or
                // temporarily unpacked glyphs drawn with their own textures.
                flushGlyphs();
                spritePositions.position(0);
                spritePositions.put(left).put(bottom).put(right).put(bottom)
                        .put(left).put(top).put(right).put(top).position(0);
                decorations.drawTexture(RGBA_TEXTURE, sprite.texture, spritePositions);
            }
        }
        flushGlyphs();
        if (!reuseDrawState || rendered != sprites.size()) {
            Iterator<ActiveSprite> it = sprites.values().iterator();
            while (it.hasNext()) {
                ActiveSprite active = it.next();
                if (active.lastFrame != frame) {
                    if (!pixelAligned) deleteTexture(active.sprite);
                    it.remove();
                }
            }
        }
        if (cacheBytes > MAX_CACHED_BYTES || glyphs.size() > 256) {
            Iterator<Sprite> cold = glyphs.values().iterator();
            while (cold.hasNext() && (cacheBytes > MAX_CACHED_BYTES || glyphs.size() > 256)) {
                Sprite sprite = cold.next();
                if (sprite.lastFrame == frame) continue;
                deleteTexture(sprite);
                cacheBytes -= sprite.bytes;
                cold.remove();
            }
        }
    }

    private Sprite uploadGlyph(ReplayPaint.Glyph glyph) throws IOException {
        if (batchChat && !atlasUnavailable) {
            int size=Math.min(1024,textureLimit);
            if (size>=512 && glyph.bitmap.getWidth()<=size-2 && glyph.bitmap.getHeight()<=size-2) {
                if (glyphAtlas==null) {
                    requireNoGlError();
                    int atlasTexture=newTexture(RGBA_TEXTURE);
                    GLES20.glTexImage2D(RGBA_TEXTURE,0,GLES20.GL_RGBA,size,size,0,
                            GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                    int error=GLES20.glGetError();
                    if (error==GLES20.GL_NO_ERROR) {
                        int[] framebuffer=new int[1];
                        GLES20.glGenFramebuffers(1,framebuffer,0);
                        if (framebuffer[0]!=0) {
                            GlyphAtlas candidate=new GlyphAtlas(atlasTexture,size,framebuffer[0]);
                            boolean ready=candidate.clear(true);
                            error=GLES20.glGetError();
                            if (ready && error==GLES20.GL_NO_ERROR) glyphAtlas=candidate;
                            else GLES20.glDeleteFramebuffers(1,framebuffer,0);
                        } else error=GLES20.glGetError();
                    }
                    if (glyphAtlas==null) {
                        textureToDelete[0]=atlasTexture;
                        GLES20.glDeleteTextures(1,textureToDelete,0);
                        atlasUnavailable=true;
                    }
                }
                Sprite packed=glyphAtlas==null ? null : glyphAtlas.put(glyph);
                if (packed!=null) return packed;
            }
        }
        int texture=newTexture(RGBA_TEXTURE);
        GLUtils.texImage2D(RGBA_TEXTURE,0,glyph.bitmap,0);
        return new Sprite(texture,glyph,0,0,0);
    }

    private void appendGlyph(Sprite sprite,float left,float bottom,float right,float top) {
        chatVertices.put(left).put(bottom).put(sprite.u0).put(sprite.v1)
                .put(right).put(bottom).put(sprite.u1).put(sprite.v1)
                .put(left).put(top).put(sprite.u0).put(sprite.v0)
                .put(left).put(top).put(sprite.u0).put(sprite.v0)
                .put(right).put(bottom).put(sprite.u1).put(sprite.v1)
                .put(right).put(top).put(sprite.u1).put(sprite.v0);
    }

    private void flushGlyphs() {
        if (chatVertices==null || chatVertices.position()==0) return;
        decorations.drawBatch(glyphAtlas.texture,chatVertices);
        chatVertices.clear();
    }

    private void deleteTexture(Sprite sprite) {
        if (sprite.atlas) return;
        textureToDelete[0] = sprite.texture;
        GLES20.glDeleteTextures(1, textureToDelete, 0);
    }

    private static FloatBuffer buffer(float[] values) {
        FloatBuffer result = ByteBuffer.allocateDirect(values.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        result.put(values).position(0);
        return result;
    }

    private static float[] videoCoords(int rotation) {
        switch (rotation) {
            case 90: return new float[]{1, 0, 1, 1, 0, 0, 0, 1};
            case 180: return new float[]{1, 1, 0, 1, 1, 0, 0, 0};
            case 270: return new float[]{0, 1, 0, 0, 1, 1, 1, 0};
            default: return new float[]{0, 0, 1, 0, 0, 1, 1, 1};
        }
    }

    private static int newTexture(int type) {
        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        GLES20.glBindTexture(type, ids[0]);
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        return ids[0];
    }

    private final class Quad {
        final int program, position, coordinates, matrix, sampler;
        private FloatBuffer drawCoordinates;
        private float[] uploadedTransform;

        Quad(String fragment) throws IOException {
            int vert = shader(GLES20.GL_VERTEX_SHADER, VERTEX);
            int frag = 0, linked = 0;
            try {
                frag = shader(GLES20.GL_FRAGMENT_SHADER, fragment);
                linked = GLES20.glCreateProgram();
                GLES20.glAttachShader(linked, vert);
                GLES20.glAttachShader(linked, frag);
                if (reuseDrawState) {
                    GLES20.glBindAttribLocation(linked, POSITION_ATTRIBUTE, "aPosition");
                    GLES20.glBindAttribLocation(linked, COORDINATE_ATTRIBUTE, "aCoord");
                }
                GLES20.glLinkProgram(linked);
                int[] result = new int[1];
                GLES20.glGetProgramiv(linked, GLES20.GL_LINK_STATUS, result, 0);
                if (result[0] == 0) throw new IOException("GPU 程序链接失败：" + GLES20.glGetProgramInfoLog(linked));
                program = linked;
                position = GLES20.glGetAttribLocation(program, "aPosition");
                coordinates = GLES20.glGetAttribLocation(program, "aCoord");
                matrix = GLES20.glGetUniformLocation(program, "uMatrix");
                sampler = GLES20.glGetUniformLocation(program, "uTexture");
            } catch (IOException e) {
                if (linked != 0) GLES20.glDeleteProgram(linked);
                throw e;
            } finally {
                if (frag != 0) GLES20.glDeleteShader(frag);
                GLES20.glDeleteShader(vert);
            }
        }

        void draw(int type, int texture, FloatBuffer vertices, FloatBuffer coords, float[] transform) {
            begin(coords, transform);
            drawTexture(type, texture, vertices);
            end();
        }

        void begin(FloatBuffer coords, float[] transform) {
            if (reuseDrawState) {
                if (activeProgram != program) {
                    GLES20.glUseProgram(program);
                    activeProgram = program;
                }
                if (!Arrays.equals(uploadedTransform, transform)) {
                    if (uploadedTransform == null) {
                        GLES20.glUniform1i(sampler, 0);
                        uploadedTransform = new float[16];
                    }
                    GLES20.glUniformMatrix4fv(matrix, 1, false, transform, 0);
                    System.arraycopy(transform, 0, uploadedTransform, 0, uploadedTransform.length);
                }
                drawCoordinates = coords;
                return;
            }
            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glUniform1i(sampler, 0);
            GLES20.glUniformMatrix4fv(matrix, 1, false, transform, 0);
            GLES20.glEnableVertexAttribArray(position);
            GLES20.glEnableVertexAttribArray(coordinates);
            GLES20.glVertexAttribPointer(coordinates, 2, GLES20.GL_FLOAT, false, 0, coords);
        }

        void drawTexture(int type, int texture, FloatBuffer vertices) {
            GLES20.glBindTexture(type, texture);
            if (reuseDrawState && activeCoordinates != drawCoordinates) {
                GLES20.glVertexAttribPointer(coordinates, 2, GLES20.GL_FLOAT, false, 0, drawCoordinates);
                activeCoordinates = drawCoordinates;
            }
            if (!reuseDrawState || !staticVideoPosition || vertices != positions)
                GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices);
            staticVideoPosition = vertices == positions;
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }

        void drawBatch(int texture,FloatBuffer vertices) {
            int count=vertices.position()/4;
            GLES20.glBindTexture(RGBA_TEXTURE,texture);
            vertices.position(0);
            GLES20.glVertexAttribPointer(position,2,GLES20.GL_FLOAT,false,16,vertices);
            vertices.position(2);
            GLES20.glVertexAttribPointer(coordinates,2,GLES20.GL_FLOAT,false,16,vertices);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,count);
            if (reuseDrawState) {
                activeCoordinates = null;
                staticVideoPosition = false;
            } else GLES20.glVertexAttribPointer(coordinates,2,GLES20.GL_FLOAT,false,0,bitmapCoords);
        }

        void end() {
            if (reuseDrawState) return;
            GLES20.glDisableVertexAttribArray(position);
            GLES20.glDisableVertexAttribArray(coordinates);
        }
    }

    private static int shader(int kind, String source) throws IOException {
        int shader = GLES20.glCreateShader(kind);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] != 0) return shader;
        String reason = GLES20.glGetShaderInfoLog(shader);
        GLES20.glDeleteShader(shader);
        throw new IOException("GPU 着色器编译失败：" + reason);
    }

    private static IOException eglError() {
        return new IOException("GPU 视频合成失败，EGL 0x" + Integer.toHexString(EGL14.eglGetError()));
    }

    private static void requireNoGlError() throws IOException {
        int error = GLES20.glGetError();
        if (error != GLES20.GL_NO_ERROR) throw new IOException("GPU 绘制失败，GL 0x" + Integer.toHexString(error));
    }

    @Override public void close() {
        if (decodedSurface != null) decodedSurface.release();
        if (decodedTexture != null) decodedTexture.release();
        if (callbacks != null) callbacks.quitSafely();
        if (overlay != null) overlay.close();
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (window != EGL14.EGL_NO_SURFACE) {
                if (video != null) GLES20.glDeleteProgram(video.program);
                if (decorations != null) GLES20.glDeleteProgram(decorations.program);
                GLES20.glDeleteTextures(2, new int[]{videoTexture, overlayTexture}, 0);
                GLES20.glDeleteTextures(patchTextures.length,patchTextures,0);
                GLES20.glDeleteTextures(barTextures.length,barTextures,0);
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                EGL14.eglDestroySurface(display, window);
            }
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglReleaseThread();
            EGL14.eglTerminate(display);
        }
        encoderInput.release();
    }
}
