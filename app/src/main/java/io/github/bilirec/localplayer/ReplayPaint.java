package io.github.bilirec.localplayer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.icu.text.BreakIterator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rasterizes the time-dependent overlay without reading back a decoded video frame. */
final class ReplayPaint implements AutoCloseable {
    private static final Comparator<Event> BY_TIME = Comparator.comparingDouble(e -> e.start);
    private static final Comparator<Event> LEGACY_SC_ORDER =
            Comparator.<Event>comparingDouble(e -> e.price).thenComparingDouble(e -> e.start).reversed();
    private static final Comparator<Event> SC_ORDER = Comparator.<Event>comparingDouble(e -> e.price)
            .reversed().thenComparingDouble(e -> e.start).thenComparingInt(e -> e.id);
    // Bilirec-web fallback body/header colours in increasing price order.
    private static final int[] SC_TIERS = {0, 50, 100, 500, 1000, 2000};
    private static final int[] HEADS = {0xffedf5ff,0xffe3f2ff,0xfffff0fa,0xfffff8e6,0xfffff0f0,0xfffff1f0};
    private static final int[] BODIES = {0xff2a60b2,0xff427dde,0xffe33fff,0xffe5a500,0xffe54d4d,0xffab3b2e};
    private static final int LEFT = 0, RIGHT = 1, TOP = 2, BOTTOM = 3;
    // Match the readable units used by the live SC renderer. CJK text can still
    // break at grapheme boundaries; apostrophes, closing punctuation and emotes stay attached.
    private static final Pattern WRAP_WORD=Pattern.compile("\\[[^\\[\\]\\n]{1,100}\\]|[“‘(\"]*[A-Za-z0-9_\\u00c0-\\u024f\\u0300-\\u036f]+(?:['’][A-Za-z0-9_\\u00c0-\\u024f\\u0300-\\u036f]+)*[,.!?;:%…’”\")，。！？]*");
    private static final int SC_BACKGROUND = 0xff2d6c96, SC_HEADING = 0xffb8e4fa;
    private static final int GIFT_BACKGROUND = 0xf026263b, GIFT_ACCENT = 0xffffd29c;
    private static final String GIFT_ICON = "🎁";
    private static final int GUARD_BACKGROUND = 0xf0472b59, GUARD_ACCENT = 0xffe0c4ff;
    private static final float SC_HEAD_HEIGHT = 1.43f, SC_BODY_PADDING = .44f;
    private static final float SC_CARD_GAP = .22f, SC_LEADING = 1.18f, SC_RULE_HEIGHT = .065f;
    private static final float SC_COMPACT_LEADING = 1.10f;
    private static final String SC_OVERFLOW = "...";

    private static final class Event {
        final String text, user, uid, noticeLabel, noticeLine;
        final int id;
        final JSONArray scWindows;
        final JSONObject chatRecord;
        final double start, end, price;
        final int color, edgeColor, mode, heading, background, foreground, username, amount, count;
        final float font;
        double since, visibleBefore, visibleDuration;
        Event(JSONObject item, String type, int engine) {
            boolean legacy=engine<4;
            boolean subtitle = "subtitle".equals(type);
            double time = item.optDouble(subtitle ? "start" : "time", 0);
            start = finite(time) ? Math.max(0, time) : 0;
            text = item.optString("text", "");
            user = item.optString("user", "");
            uid = item.optString("uid", "");
            noticeLabel = item.optString("noticeLabel", "");
            noticeLine = item.optString("noticeLine", "");
            id = item.optInt("id");
            scWindows = legacy ? null : item.optJSONArray("scWindows");
            chatRecord = !legacy && "chat".equals(type) ? item : null;
            price = Math.max(0, item.optDouble("price", 0));
            count = Math.max(1, item.optInt("count", 1));
            font = (float) limit(item.optDouble("fontSize", 25), 12, 50, 25);
            color = readColor(item, "color", Color.WHITE);
            edgeColor = engine>=10 && "chat".equals(type) && luminance(color)<.14 ? Color.WHITE : Color.BLACK;
            String style = item.optString("mode", "");
            mode = "reverse".equals(style) ? RIGHT : "top".equals(style) ? TOP
                    : "bottom".equals(style) ? BOTTOM : LEFT;
            double naturalEnd = start + duration(item, type, start);
            end = subtitle ? limit(item.optDouble("end", start), start, Double.MAX_VALUE, start)
                    : scWindows == null ? naturalEnd : limit(item.optDouble("scEnd"),naturalEnd,Double.MAX_VALUE,naturalEnd);
            int tier = SC_TIERS.length - 1;
            while (tier > 0 && price < SC_TIERS[tier]) tier--;
            heading = readColor(item, "backgroundColor", legacy ? SC_HEADING : HEADS[tier]);
            background = readColor(item, "backgroundBottomColor", legacy ? SC_BACKGROUND : BODIES[tier]);
            int bodyInk = readColor(item, "messageFontColor", readable(background));
            int nameInk = readColor(item, "nameColor", readable(heading));
            int priceInk = readColor(item, "backgroundPriceColor", readable(heading));
            boolean tuneInk = !legacy && "sc".equals(type);
            foreground = tuneInk ? contrastInk(bodyInk,background,engine>=10 ? 5.5 : 4.5) : bodyInk;
            username = tuneInk ? contrastInk(nameInk,heading,4.5) : nameInk;
            amount = tuneInk ? contrastInk(priceInk,heading,4.5) : priceInk;
        }
    }

    private static final class Window {
        private static final class Span {
            final Event event;
            final double start, end, prior;
            Span(Event e, double a, double b) {
                event = e; start = a; end = b; prior = e.visibleDuration;
                e.visibleDuration += b-a;
            }
        }
        final Span[] spans;
        final double[] latestEnds;
        final ArrayList<Event> active = new ArrayList<>();
        double lastTime = Double.POSITIVE_INFINITY, nextTime = Double.NEGATIVE_INFINITY;

        Window(List<Event> items) {
            ArrayList<Span> ranges = new ArrayList<>();
            for (Event e : items) {
                if (e.scWindows == null) ranges.add(new Span(e,e.start,e.end));
                else for (int j = 0; j < e.scWindows.length(); j++) {
                    JSONArray pair = e.scWindows.optJSONArray(j);
                    if (pair == null) continue;
                    double a = Math.max(e.start,pair.optDouble(0)), b = Math.min(e.end,pair.optDouble(1));
                    if (a < b) ranges.add(new Span(e,a,b));
                }
            }
            ranges.sort(Comparator.comparingDouble(s -> s.start));
            spans = ranges.toArray(new Span[0]);
            latestEnds = new double[spans.length];
            double end = 0;
            for (int i = 0; i < spans.length; i++) {
                end = Math.max(end, spans[i].end);
                latestEnds[i] = end;
            }
        }

        boolean update(double time) {
            if (lastTime <= time && time < nextTime) return false;
            lastTime = time;
            int lo = 0, high = spans.length;
            while (lo < high) {
                int mid = (lo+high) >>> 1;
                if (spans[mid].start <= time) lo = mid+1;
                else high = mid;
            }
            nextTime = high < spans.length ? spans[high].start : Double.POSITIVE_INFINITY;
            boolean changed = !active.isEmpty();
            active.clear();
            while (--high >= 0 && latestEnds[high] > time) {
                Span item = spans[high];
                if (item.end > time) {
                    item.event.since = item.start;
                    item.event.visibleBefore = item.prior;
                    active.add(item.event);
                    nextTime = Math.min(nextTime, item.end);
                }
            }
            return changed || !active.isEmpty();
        }
    }

    static final class Bullet {
        final Event event;
        final String text;
        final float width, font, y;
        final double end, following;
        final List<Object> runs;
        Bullet(Event event, String text, List<Object> runs, float width, float font, float y, double end, double following) {
            this.event = event;
            this.text = text;
            this.runs = runs;
            this.width = width;
            this.font = font;
            this.y = y;
            this.end = end;
            this.following = following;
        }
        int color() { return event.color; }
    }

    private final int width, height, opacity;
    private final int outputWidth, outputHeight;
    private final boolean nativePixels;
    private final float size, outline, subtitleSize, cardFont, laneHeight, scrollSpeed, density;
    private final float subtitleBackground, subtitleX, subtitleY, glyphScale;
    private final float scSideInset, scTopInset, noticeSideInset, noticeBottomInset, scSpace;
    private final int subtitleColor;
    private final float minScBodyScale;
    private final boolean adjustableCards, fitScText, adaptiveSc, wordWrap;
    private final boolean efficientFrameState, wideEmotes;
    private final boolean legacyLayout, readingLayout, scLeft;
    static final int CHAT_BELOW=0, CHAT_ABOVE_CARDS=1, CHAT_ABOVE_ALL=2;
    private final int chatLayer;
    private final boolean fixedNotices, giftIcon, giftEmoji;
    private final double chatOffset, subtitleOffset, chatLookback;
    private final Event[] chat;
    private final Map<String,Bitmap> emotes;
    private final Bitmap boardingBadge;
    private final ReplayFonts.Faces fonts;
    private final Window sc, gifts, guards, subtitles;
    private final ArrayList<Bullet> bullets = new ArrayList<>();
    private final Bullet[] lanes;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint scMetrics = new Paint(paint);
    private final RectF shape = new RectF();
    private Bitmap raster;
    private Canvas canvas;
    // Separate textures let an SC countdown advance without uploading subtitles or gifts.
    static final int SC_LAYER=0, NOTICE_LAYER=1, SUBTITLE_LAYER=2, LAYER_COUNT=3;
    private final Patch[] patches = {new Patch(),new Patch(),new Patch()};
    private final Picture commands = new Picture();
    private final RectF coverage = new RectF();
    private boolean recording;
    private final TimerBar[] timerBars = {new TimerBar(),new TimerBar(),new TimerBar(),new TimerBar(),new TimerBar()};
    private int barCount;
    private double lastTime = Double.NaN;
    private double nextBulletEnd = Double.POSITIVE_INFINITY;
    private long lastScTick = Long.MIN_VALUE;
    private boolean cardsMoving;
    private final int[] lastScPixels = new int[5];
    private final ArrayList<ArrayList<String>> cardLines = new ArrayList<>(5);
    private final ArrayList<ScBody> cardBodies = new ArrayList<>(5);
    private int cursor;
    private boolean visible;

    ReplayPaint(int outputWidth, int outputHeight, JSONObject input, double start, double end) {
        this(outputWidth,outputHeight,input,start,end,null);
    }

    ReplayPaint(int outputWidth, int outputHeight, JSONObject input, double start, double end, Bitmap boardingBadge) {
        this(outputWidth,outputHeight,input,start,end,boardingBadge,ReplayFonts.SYSTEM);
    }

    ReplayPaint(int outputWidth, int outputHeight, JSONObject input, double start, double end, Bitmap boardingBadge,
                ReplayFonts.Faces fonts) {
        this.fonts=fonts;
        JSONObject data = input == null ? new JSONObject() : input;
        JSONObject options = data.optJSONObject("options");
        if (options == null) options = new JSONObject();
        int engine = options.optInt("engineVersion",4);
        this.boardingBadge=engine>=14 ? boardingBadge : null;
        this.outputWidth=outputWidth;
        this.outputHeight=outputHeight;
        nativePixels=engine>=6;
        legacyLayout = engine < 4;
        readingLayout = engine >= 5;
        adjustableCards = engine >= 6;
        fitScText = engine >= 7;
        adaptiveSc = engine >= 12;
        wordWrap = engine >= 16;
        efficientFrameState = engine >= 13;
        wideEmotes = engine >= 14;
        minScBodyScale = engine >= 9 ? .50f : .33f;
        scLeft = !readingLayout || options.optBoolean("scLeft",false);
        fixedNotices = engine>=14 || options.has("chatLayer");
        chatLayer = chatLayer(options);
        double ratio = Math.min(1, Math.min(960.0 / outputWidth, 960.0 / outputHeight));
        width = Math.round((float) (ratio * outputWidth));
        height = Math.round((float) (ratio * outputHeight));
        glyphScale = legacyLayout ? 1 : Math.min((float)outputWidth/width,(float)outputHeight/height);
        float base = Math.max(12, Math.min(width * .039f, height * .072f));
        size = base * (readingLayout ? .65f : 1f) * (float) limit(options.optDouble("fontScale"), .65, 1.6, 1);
        opacity = (int) (255 * limit(options.optDouble("opacity"), .25, 1, 1));
        scrollSpeed = Math.max(34, width / 5.8f) * (float) limit(options.optDouble("speed"), .6, 1.8, 1);
        double normalLookback = 2 * ((2.6 * width + 8) / scrollSpeed + 4);
        outline = base * .032f * (readingLayout ? .65f : 1f) * (float) limit(options.optDouble("outline"), 0, 4, 2.6);
        laneHeight = size * 1.17f;
        double area = limit(options.optDouble("area"), .25, 1, .78);
        density = (float) limit(options.optDouble("density"), .5, 1, 1);
        lanes = new Bullet[Math.max(1, Math.min(30, (int) ((height * area - 4) / laneHeight)))];
        subtitleSize = base * 1.02f * (readingLayout ? .85f : 1f) * (float) limit(options.optDouble("subtitleScale"), .60, 1.6, 1);
        subtitleColor = readColor(options, "subtitleColor", Color.WHITE);
        subtitleBackground = (float) limit(options.optDouble("subtitleBackground"), 0, .9, .73);
        subtitleX = (float)limit(options.optDouble("subtitleX"), 0, 1, .5);
        subtitleY = (float)limit(options.optDouble("subtitleY"), 0, 1, .96);
        cardFont = (legacyLayout ? base * .77f : width / 45f) * (adjustableCards ? .8f : 1f) *
                (float)limit(options.optDouble("cardScale"), .75, adjustableCards ? 1.75 : 1.4, 1);
        double oldScInset = limit(options.optDouble("scInset"), 0, .12, .04);
        double oldNoticeInset = limit(options.optDouble("noticeInset"), 0, .12, .02);
        scSideInset = adjustableCards ? (float)limit(options.optDouble("scSideInset"), 0, .12, oldScInset) : .02f;
        scTopInset = adjustableCards ? (float)limit(options.optDouble("scTopInset"), 0, .12, oldScInset) : .03f;
        noticeSideInset = adjustableCards ? (float)limit(options.optDouble("noticeSideInset"), 0, .12, oldNoticeInset) : .02f;
        if (fixedNotices) noticeBottomInset=(float)limit(options.optDouble("noticeBottomInset"), .20, .32, .23);
        else noticeBottomInset = adjustableCards ? (float)limit(options.optDouble("noticeBottomInset"), 0, .12, oldNoticeInset) : .02f;
        scSpace = height*(adjustableCards ? .84f-scTopInset : .81f);
        chatOffset = limit(options.optDouble("chatOffset"), -30, 30, 0);
        subtitleOffset = limit(options.optDouble("subtitleOffset"), -30, 30, 0);
        paint.setTypeface(fonts.global);
        scMetrics.setTypeface(fonts.scBody);
        giftIcon = engine >= 8;
        giftEmoji = giftIcon && paint.hasGlyph(GIFT_ICON);
        paint.setStrokeJoin(Paint.Join.ROUND);

        ArrayList<Event> chatEvents = new ArrayList<>(), scEvents = new ArrayList<>();
        ArrayList<Event> giftEvents = new ArrayList<>(), guardEvents = new ArrayList<>();
        ArrayList<Event> cues = new ArrayList<>();
        JSONArray events = data.optJSONArray("events");
        JSONObject files = options.optJSONObject("emoteFiles");
        boolean checkWideEmotes = wideEmotes && files != null && files.length()>0;
        if (events != null) {
            for (int i = 0; i < events.length(); i++) {
                JSONObject item = events.optJSONObject(i);
                if (item == null) continue;
                String type = item.optString("type");
                if (!options.optBoolean(type, true)) continue;
                double time = item.optDouble("time", 0);
                if (!finite(time) || time > end - chatOffset) continue;
                boolean chatType = "chat".equals(type);
                double keepUntil = time + (chatType ? normalLookback : duration(item, type, time));
                if ("sc".equals(type)) keepUntil = Math.max(keepUntil,item.optDouble("scEnd",keepUntil));
                if ((!chatType || !checkWideEmotes) && keepUntil < start - chatOffset) continue;
                switch (type) {
                    case "chat": chatEvents.add(new Event(item, type, engine)); break;
                    case "sc": scEvents.add(new Event(item, type, engine)); break;
                    case "gift": giftEvents.add(new Event(item, type, engine)); break;
                    case "guard": guardEvents.add(new Event(item, type, engine)); break;
                    default: break;
                }
            }
        }
        JSONArray subtitlesData = data.optJSONArray("cues");
        if (options.optBoolean("subtitles", true) && subtitlesData != null) {
            for (int i = 0; i < subtitlesData.length(); i++) {
                JSONObject cue = subtitlesData.optJSONObject(i);
                if (cue != null && cue.optDouble("start", 0) <= end - subtitleOffset
                        && cue.optDouble("end", 0) > start - subtitleOffset) {
                    cues.add(new Event(cue, "subtitle", engine));
                }
            }
        }
        chatEvents.sort(BY_TIME);
        HashSet<String> neededEmotes = new HashSet<>();
        if (files != null && files.length()>0) {
            for (Event e:chatEvents) ReplayEmotes.collectKeys(files,e.chatRecord,neededEmotes);
        }
        emotes = ReplayEmotes.load(options,neededEmotes);
        double extendedLookback = normalLookback;
        if (checkWideEmotes && !emotes.isEmpty()) {
            paint.setTypeface(fonts.chat);
            float extent = width*1.6f;
            for (Event event : chatEvents) {
                if (event.mode==TOP || event.mode==BOTTOM) continue;
                List<Object> runs=emoteRuns(event,chatText(event));
                if (runs == null) continue;
                float font=chatFont(event);
                paint.setTextSize(font);
                extent=Math.max(extent,emoteRunWidth(runs,font));
            }
            extendedLookback=2*((width+extent+8)/scrollSpeed+4);
        }
        chatLookback=extendedLookback;
        if (checkWideEmotes) chatEvents.removeIf(event -> event.start+chatLookback<start-chatOffset);
        chat = chatEvents.toArray(new Event[0]);
        sc = new Window(scEvents);
        gifts = new Window(giftEvents);
        guards = new Window(guardEvents);
        subtitles = new Window(cues);
    }

    Bitmap bitmap() {
        return visible ? raster : null;
    }

    boolean render(double videoTime) {
        return render(videoTime, false);
    }

    boolean render(double videoTime, boolean spriteChat) {
        return render(videoTime,spriteChat,0);
    }

    boolean renderPatches(double videoTime,int textureLimit) {
        return render(videoTime,true,textureLimit);
    }

    private boolean render(double videoTime, boolean spriteChat, int textureLimit) {
        double time = videoTime - chatOffset;
        boolean priorChat = !bullets.isEmpty();
        advanceBullets(time);
        boolean changed = sc.update(time);
        if (changed) {
            paint.setTypeface(fonts.global);
            sc.active.sort(legacyLayout ? LEGACY_SC_ORDER : SC_ORDER);
            if (readingLayout) layoutReadingCards();
            else if (!legacyLayout) layoutSc();
        }
        boolean noticesChanged = gifts.update(time) | guards.update(time);
        boolean captionsChanged = subtitles.update(videoTime - subtitleOffset);
        if (spriteChat) {
            // Cards change on cue boundaries. Only the SC timer bar needs intermediate updates.
            if (legacyLayout) {
                long tick = (long) Math.floor(time * 8);
                if (!sc.active.isEmpty() && tick != lastScTick) changed = true;
                lastScTick = tick;
            } else {
                boolean moving=false;
                boolean trackTimerPixels=textureLimit==0 || !efficientFrameState;
                for (int i=0; i<Math.min(5,sc.active.size()); i++) {
                    Event e = sc.active.get(i);
                    if (trackTimerPixels) {
                        int pixels = Math.round(scWidth(scFont()) * remaining(e,time));
                        if (textureLimit==0 && lastScPixels[i] != pixels) changed = true;
                        lastScPixels[i] = pixels;
                    }
                    if (readingLayout && cardBodies.get(i).offsetAt(e,time)!=cardBodies.get(i).offset) changed=true;
                    if (e.since > e.start && time-e.since <= .24) moving=true;
                }
                changed |= moving || (textureLimit>0 && cardsMoving);
                cardsMoving=moving;
            }
            if (textureLimit>0) {
                if (changed) paintPatch(SC_LAYER,time,textureLimit,!sc.active.isEmpty());
                boolean showNotices=!gifts.active.isEmpty() || !guards.active.isEmpty();
                if (noticesChanged || (!fixedNotices && captionsChanged && showNotices)) paintPatch(NOTICE_LAYER,time,textureLimit,showNotices);
                if (captionsChanged) paintPatch(SUBTITLE_LAYER,time,textureLimit,!subtitles.active.isEmpty());
            }
            changed |= noticesChanged | captionsChanged;
            if (textureLimit>0 || !changed) return changed;
        } else if (!changed && !noticesChanged && !captionsChanged && !priorChat && bullets.isEmpty() && sc.active.isEmpty()) {
            return false;
        }
        visible = (!spriteChat && !bullets.isEmpty()) || !sc.active.isEmpty() || !gifts.active.isEmpty()
                || !guards.active.isEmpty() || !subtitles.active.isEmpty();
        if (!visible) return true;
        if (raster == null) {
            raster = Bitmap.createBitmap(nativePixels ? outputWidth : width,
                    nativePixels ? outputHeight : height, Bitmap.Config.ARGB_8888);
            canvas = new Canvas(raster);
            if (nativePixels) canvas.scale((float)outputWidth/width,(float)outputHeight/height);
        }
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        if (!spriteChat && chatLayer==CHAT_BELOW) drawChat(videoTime);
        if (legacyLayout) drawLegacySc(time);
        else drawSc(time);
        drawNotices();
        if (!spriteChat && chatLayer==CHAT_ABOVE_CARDS) drawChat(videoTime);
        drawSubtitles();
        if (!spriteChat && chatLayer==CHAT_ABOVE_ALL) drawChat(videoTime);
        return true;
    }

    static int chatLayer(JSONObject options) {
        if (options==null) return CHAT_BELOW;
        switch (options.optString("chatLayer")) {
            case "off": return CHAT_BELOW;
            case "cards": return CHAT_ABOVE_CARDS;
            case "all": return CHAT_ABOVE_ALL;
            default:
                if (!options.has("chatOnTop") && options.optInt("engineVersion")>=14) return CHAT_ABOVE_CARDS;
                return options.optBoolean("chatOnTop") ? CHAT_ABOVE_ALL : CHAT_BELOW;
        }
    }
    int chatLayer() { return chatLayer; }

    private void drawChat(double videoTime) {
        for (Bullet bullet : bullets) {
            drawBullet(canvas, bullet, bulletX(bullet, videoTime), bullet.y);
        }
    }

    static final class Patch {
        Bitmap bitmap;
        int left,top,right,bottom;
        boolean visible;
        int revision;
    }

    Patch patch(int layer) { return patches[layer]; }

    static final class TimerBar {
        float x,y,width,height;
        int color;
        Event event;
    }

    int timerBarCount() { return barCount; }
    TimerBar timerBar(int i) { return timerBars[i]; }
    float timerBarRight(TimerBar bar,double videoTime) {
        return bar.x+bar.width*remaining(bar.event,videoTime-chatOffset);
    }

    private void paintPatch(int layer, double time, int textureLimit, boolean visible) {
        Patch patch=patches[layer];
        patch.revision++;
        patch.visible=visible;
        if (layer==SC_LAYER) barCount=0;
        if (!visible) return;
        float sx=(float)outputWidth/width, sy=(float)outputHeight/height;
        // Record in output pixel space so Skia draws the glyph outlines at their final size.
        // Only their occupied rectangle is allocated and sent to the encoder's GPU surface.
        Canvas savedCanvas=canvas;
        canvas=commands.beginRecording(outputWidth,outputHeight);
        canvas.scale(sx,sy);
        coverage.setEmpty();recording=true;
        try {
            if (layer==SC_LAYER) drawSc(time);
            else if (layer==NOTICE_LAYER) drawNotices();
            else drawSubtitles();
        } finally {recording=false; commands.endRecording(); canvas=savedCanvas;}
        patch.left=Math.max(0,(int)Math.floor(coverage.left*sx)-2);
        patch.top=Math.max(0,(int)Math.floor(coverage.top*sy)-2);
        patch.right=Math.min(outputWidth,(int)Math.ceil(coverage.right*sx)+2);
        patch.bottom=Math.min(outputHeight,(int)Math.ceil(coverage.bottom*sy)+2);
        int w=patch.right-patch.left,h=patch.bottom-patch.top;
        if (coverage.isEmpty() || w<=0 || h<=0) {patch.visible=false;return;}
        float pixelScale=Math.min(1,(float)textureLimit/Math.max(w,h));
        int textureWidth=Math.max(1,Math.round(w*pixelScale));
        int textureHeight=Math.max(1,Math.round(h*pixelScale));
        if (patch.bitmap==null || patch.bitmap.getWidth()!=textureWidth || patch.bitmap.getHeight()!=textureHeight) {
            if (patch.bitmap!=null) patch.bitmap.recycle();
            patch.bitmap=Bitmap.createBitmap(textureWidth,textureHeight,Bitmap.Config.ARGB_8888);
        } else patch.bitmap.eraseColor(Color.TRANSPARENT);
        Canvas target=new Canvas(patch.bitmap);
        target.scale((float)textureWidth/w,(float)textureHeight/h);
        target.translate(-patch.left,-patch.top);
        target.drawPicture(commands);
    }

    private static int bound(Event[] items, double time) {
        int lo = 0, hi = items.length;
        while (lo < hi) {
            int middle = (lo + hi) >>> 1;
            if (items[middle].start <= time) lo = middle + 1;
            else hi = middle;
        }
        return lo;
    }

    private void advanceBullets(double time) {
        if (chat.length == 0) return;
        if (!finite(lastTime) || time < lastTime || time - lastTime > .8) {
            Arrays.fill(lanes, null);
            bullets.clear();
            nextBulletEnd = Double.POSITIVE_INFINITY;
            cursor = bound(chat, time - chatLookback);
        }
        while (cursor < chat.length && chat[cursor].start <= time) schedule(chat[cursor++]);
        if (!efficientFrameState) {
            if (!bullets.isEmpty()) bullets.removeIf(b -> b.end <= time);
        } else if (time >= nextBulletEnd) {
            nextBulletEnd = Double.POSITIVE_INFINITY;
            for (int i = bullets.size() - 1; i >= 0; i--) {
                double end = bullets.get(i).end;
                if (end <= time) bullets.remove(i);
                else nextBulletEnd = Math.min(nextBulletEnd, end);
            }
        }
        lastTime = time;
    }

    private void schedule(Event event) {
        boolean fixed = event.mode == TOP || event.mode == BOTTOM;
        int lane = event.mode == BOTTOM ? lanes.length - 1 : 0;
        int step = event.mode == BOTTOM ? -1 : 1;
        while (lane >= 0 && lane < lanes.length) {
            Bullet previous = lanes[lane];
            if (previous == null || event.start >= previous.end
                    || (!fixed && previous.event.mode == event.mode && event.start >= previous.following)) break;
            lane += step;
        }
        if (lane < 0 || lane >= lanes.length || event.text.isEmpty()) return;
        float font = chatFont(event);
        paint.setTypeface(fonts.chat);
        paint.setTextSize(font);
        String line = chatText(event);
        float room = fixed ? width*.96f : width*1.6f;
        List<Object> runs = emoteRuns(event,line);
        float textWidth;
        if (runs == null) {
            line = fit(line,room);
            textWidth = paint.measureText(line);
        } else {
            textWidth=emoteRunWidth(runs,font);
            if (!wideEmotes) textWidth=Math.min(room,textWidth);
        }
        double end = event.start + (fixed ? 4 : (width + textWidth + 8) / scrollSpeed);
        float y = size + lane * laneHeight;
        Bullet bullet = new Bullet(event, line, runs, textWidth, font, y, end,
                event.start + (textWidth + size * .6f) / (scrollSpeed * density));
        lanes[lane] = bullet;
        bullets.add(bullet);
        if (efficientFrameState) nextBulletEnd = Math.min(nextBulletEnd, end);
    }

    private float chatFont(Event event) {
        return size*(float)limit(event.font/25,.7,1.08,1);
    }

    private static String chatText(Event event) {
        return event.text.replace('\n',' ').replace('\r',' ');
    }

    private List<Object> emoteRuns(Event event,String text) {
        if (emotes.isEmpty() || event.chatRecord == null) return null;
        List<Object> runs=ReplayEmotes.runs(text,event.chatRecord,emotes);
        for (Object part:runs) if (part instanceof Bitmap) return runs;
        return null;
    }

    private float emoteRunWidth(List<Object> runs,float font) {
        float width=0;
        for (Object part:runs) {
            if (part instanceof Bitmap) width+=imageWidth((Bitmap)part,font);
            else if (part instanceof String) width+=paint.measureText((String)part);
        }
        return width;
    }

    int rasterWidth() { return width; }
    int rasterHeight() { return height; }
    List<Bullet> bullets() { return bullets; }

    float bulletX(Bullet bullet, double videoTime) {
        float delta = (float) ((videoTime - chatOffset - bullet.event.start) * scrollSpeed);
        float x = (width - bullet.width) / 2;
        if (bullet.event.mode == LEFT) x = width + 2 - delta;
        else if (bullet.event.mode == RIGHT) x = -bullet.width - 2 + delta;
        return x;
    }

    static final class Glyph {
        final Bitmap bitmap;
        final float originX, originY, width, height;

        Glyph(Bitmap bitmap, float originX, float originY, float width,float height) {
            this.bitmap = bitmap;
            this.originX = originX;
            this.originY = originY;
            this.width=width;
            this.height=height;
        }
    }

    Glyph glyph(Bullet bullet) {
        paint.setTypeface(fonts.chat);
        paint.setTextSize(bullet.font);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float padding = Math.max(2, (float) Math.ceil(outline + bullet.font * .16f));
        float baseline = (float) Math.ceil(padding - metrics.top);
        int w = (int) Math.ceil(bullet.width + padding * 2);
        int h = (int) Math.ceil(baseline + metrics.bottom + padding);
        if (wideEmotes && bullet.runs!=null) {
            int pixelsWide=Math.max(1,Math.round(w*Math.min(glyphScale,2048f/w)));
            int pixelsHigh=Math.max(1,Math.round(h*Math.min(glyphScale,2048f/h)));
            Bitmap bitmap=Bitmap.createBitmap(pixelsWide,pixelsHigh,Bitmap.Config.ARGB_8888);
            Canvas glyphCanvas=new Canvas(bitmap);
            glyphCanvas.scale((float)pixelsWide/w,(float)pixelsHigh/h);
            drawBullet(glyphCanvas,bullet,padding,baseline);
            return new Glyph(bitmap,padding,baseline,w,h);
        }
        // Draw each moving label once at the output's pixel density.
        float scale = Math.min(glyphScale,2048f/Math.max(w,h));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1,Math.round(w*scale)),
                Math.max(1,Math.round(h*scale)), Bitmap.Config.ARGB_8888);
        Canvas glyphCanvas = new Canvas(bitmap);
        glyphCanvas.scale(scale,scale);
        drawBullet(glyphCanvas, bullet, padding, baseline);
        return new Glyph(bitmap,padding,baseline,bitmap.getWidth()/scale,bitmap.getHeight()/scale);
    }

    private void drawBullet(Canvas target, Bullet bullet, float x, float y) {
        paint.setTypeface(fonts.chat);
        paint.setTextSize(bullet.font);
        if (bullet.runs == null) {
            drawChatText(target,bullet.text,x,y,bullet.event);
            return;
        }
        float start = x;
        target.save();
        target.clipRect(x-outline,y-bullet.font*1.25f,x+bullet.width+outline,y+bullet.font*.35f);
        for (Object r : bullet.runs) {
            if (x > start+bullet.width) break;
            if (r instanceof Bitmap) {
                Bitmap img = (Bitmap)r;
                float w = imageWidth(img,bullet.font);
                float h = wideEmotes ? bullet.font*1.08f :
                        bullet.font*1.08f*img.getHeight()/Math.max(img.getWidth(),img.getHeight());
                float top = y-bullet.font*.36f-h*.5f;
                shape.set(x,top,x+w,top+h);
                fill(Color.WHITE,opacity);
                target.drawBitmap(img,null,shape,paint);
                x += w;
            } else if (r instanceof String) {
                String part = (String)r;
                drawChatText(target,part,x,y,bullet.event);
                x += paint.measureText(part);
            }
        }
        target.restore();
    }

    private float imageWidth(Bitmap img,float font) {
        int basis=wideEmotes ? img.getHeight() : Math.max(img.getWidth(),img.getHeight());
        return font*1.08f*img.getWidth()/basis;
    }

    private void drawChatText(Canvas target,String text,float x,float y,Event event) {
        if (outline > 0) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(outline);
            paint.setColor(withAlpha(event.edgeColor, opacity));
            target.drawText(text, x, y, paint);
        }
        fill(event.color, opacity);
        target.drawText(text, x, y, paint);
    }

    private void drawLegacySc(double time) {
        paint.setTypeface(fonts.global);
        if (sc.active.isEmpty()) return;
        int maxCards = height > width * .67f ? 2 : 1;
        float x = width * .02f;
        float y = height * .04f;
        float right = Math.min(width * .58f, x + cardFont * 18);
        float pad = cardFont * .49f;
        paint.setTextSize(cardFont);
        for (int i = 0; i < Math.min(maxCards, sc.active.size()); i++) {
            Event event = sc.active.get(i);
            float header = cardFont * 1.54f;
            String amount = "¥" + (event.price == (long) event.price ?
                    Long.toString((long) event.price) : String.valueOf(event.price));
            float next = y + header + cardFont * 1.6f;
            if (next > height * .62f) break;
            rounded(x, y, right, next, cardFont * .33f, event.background, 246);
            rounded(x, y, right, y + header, cardFont * .33f, event.heading, 255);
            float amountWidth = paint.measureText(amount);
            label(amount, right - pad - amountWidth, y + cardFont * 1.05f, event.amount, 255);
            String title = fit("SC  " + safeUser(event), right - x - pad * 3 - amountWidth);
            label(title, x + pad, y + cardFont * 1.05f, event.username, 255);
            String message = fit(event.text.replace('\n', ' '), right - x - pad * 2);
            label(message, x + pad, y + header + cardFont * 1.04f, event.foreground, 255);
            float fraction = (float) Math.max(0, (event.end - time) / (event.end - event.start));
            rounded(x + pad, next - cardFont * .17f, x + pad + (right - x - pad * 2) * fraction,
                    next - cardFont * .08f, cardFont * .06f, event.heading, 210);
            y = next + cardFont * .24f;
        }
    }

    private float scFont() {
        float slot = scSpace / Math.max(1,Math.min(5,sc.active.size()));
        if (adaptiveSc) return Math.min(cardFont,Math.max(1,(slot-1)/3.25f));
        int baseLines = slot/cardFont >= 3.8f ? 2 : 1;
        if (fitScText) {
            float fixed = SC_HEAD_HEIGHT + SC_BODY_PADDING + SC_CARD_GAP + baseLines*SC_LEADING;
            // Reserve the SC timer bar, including its one-pixel minimum.
            return Math.min(cardFont, Math.min(slot/(fixed+SC_RULE_HEIGHT), Math.max(.01f,(slot-1)/fixed)));
        }
        return Math.min(cardFont,slot/(2.25f+baseLines*1.18f));
    }

    private float scWidth(float font) {
        return Math.min(width*.62f,Math.max(width*.36f,font*16));
    }

    private static float remaining(Event e,double time) {
        return (float)Math.min(1,Math.max(0,(e.end-time)/(e.end-e.start)));
    }

    /** Video-clock text window. Store only measured lines and their grapheme boundaries;
     * no layout work is needed for the intervening encoded frames. */
    private final class ScBody {
        final String text;
        final int[] boundaries, next, wordUnits;
        final float font, room;
        final ArrayList<String> visible = new ArrayList<>(4);
        int rows, last, offset=-1;
        float overflowWidth;
        boolean oversizedGlyph;
        int measuredWord=-1;
        boolean measuredWordFits;
        float leading=SC_LEADING, minLeading;

        ScBody(String value,float font,float room) {
            this.text=value.replace("\r\n","\n").replace('\r','\n');
            this.font=font;
            this.room=room;
            BreakIterator iter=BreakIterator.getCharacterInstance();
            iter.setText(text);
            int[] all=new int[text.length()+1];
            int count=1;
            for (int i=iter.next();i!=BreakIterator.DONE;i=iter.next()) {
                if (i<text.length()) {
                    // Old ICU versions can separate recently introduced joined emoji.
                    int point=text.codePointAt(i);
                    if (point==0x200d || text.codePointBefore(i)==0x200d ||
                            (point>=0x1f3fb && point<=0x1f3ff)) continue;
                }
                all[count++]=i;
            }
            boundaries=Arrays.copyOf(all,count);
            next=new int[count];
            wordUnits=wordWrap ? wordUnits(text,boundaries) : null;
        }

        ScBody(ScBody source,float font) {
            text=source.text;
            room=source.room;
            this.font=font;
            boundaries=source.boundaries;
            wordUnits=source.wordUnits;
            next=new int[boundaries.length];
        }

        int lineEnd(int start) {
            if (next[start]>start) return next[start];
            next[start]=lineEnd(start,room);
            return next[start];
        }

        int lineEnd(int start,float available) {
            int position=boundaries[start], newline=text.indexOf('\n',position);
            int boundary=newline<0 ? text.length() : newline;
            Paint metrics=adaptiveSc ? scMetrics : paint;
            metrics.setTextSize(font);
            int chars=metrics.breakText(text,position,boundary,true,available,null);
            int end=Arrays.binarySearch(boundaries,position+chars);
            if (end<0) end=-end-2;
            if (end==start && position!=newline) oversizedGlyph=true;
            if (!wordWrap) return boundaries[end]==newline || end==start ? end+1 : end;
            if (end==start && position!=newline) end++;
            if (wordUnits!=null && wordUnits[end]>0 && wordUnits[end]-1>start) end=wordUnits[end]-1;
            while (end<boundaries.length-1 && wrapSpace(text.charAt(boundaries[end]))) end++;
            if (boundaries[end]==newline) end++;
            return end;
        }

        int afterRows(int start,int count) {
            while (start<boundaries.length-1 && count-->0) start=lineEnd(start);
            return start;
        }

        int firstRows(int max) {
            int end=0, count=0;
            while (end<boundaries.length-1 && count<max) {end=lineEnd(end);count++;}
            return Math.max(1,count);
        }

        void fitRows(int count) {
            rows=Math.min(count,firstRows(count));
            int end=boundaries.length-1;
            if (afterRows(0,rows)>=end) return;
            if (fitScText) {
                Paint metrics=adaptiveSc ? scMetrics : paint;
                metrics.setTextSize(font);
                overflowWidth=metrics.measureText(SC_OVERFLOW);
            }
            int low=1, high=end;
            while (low<high) {
                int mid=(low+high)>>>1;
                int next=fitScText ? lineEnd(mid,Math.max(0,room-overflowWidth)) : lineEnd(mid);
                if (afterRows(next,rows-1)==end) high=mid;
                else low=mid+1;
            }
            last=scrollStart(low,true);
        }

        int scrollStart(int index,boolean forward) {
            if (wordUnits==null || wordUnits[index]<=0) return index;
            int start=wordUnits[index]-1,end=-wordUnits[start];
            if (start!=measuredWord) {
                scMetrics.setTextSize(font);
                measuredWordFits=scMetrics.measureText(text,boundaries[start],boundaries[end])<=room-2*overflowWidth;
                measuredWord=start;
            }
            return measuredWordFits ? (forward ? end : start) : index;
        }

        int rowsAtHeight(float bodyHeight) {
            return Math.max(1,(int)Math.floor(bodyHeight/(font*SC_LEADING)+.001f));
        }

        boolean fits(int rows) {
            return afterRows(0,rows)==boundaries.length-1;
        }

        float fullHeight(float budget) {
            int limit=(int)Math.floor(budget/(font*SC_LEADING)+.0001f);
            if (limit<1 || !fits(limit) || oversizedGlyph) return Float.POSITIVE_INFINITY;
            return firstRows(limit)*font*SC_LEADING;
        }

        float minimumStaticHeight(float budget) {
            int limit=(int)Math.floor(budget/(font*SC_COMPACT_LEADING)+.0001f);
            if (limit<1 || !fits(limit) || oversizedGlyph) return Float.POSITIVE_INFINITY;
            if (minLeading==0) {
                scMetrics.setTextSize(font);
                Rect ink=new Rect();
                int start=0, previousDescent=0;
                minLeading=SC_COMPACT_LEADING;
                while (start<boundaries.length-1 && minLeading<SC_LEADING) {
                    int end=lineEnd(start),stop=boundaries[end];
                    if (stop>boundaries[start] && text.charAt(stop-1)=='\n') stop--;
                    scMetrics.getTextBounds(text,boundaries[start],stop,ink);
                    int clearance=start==0 ? ink.height() : Math.max(ink.height(),previousDescent-ink.top);
                    minLeading=Math.min(SC_LEADING,Math.max(minLeading,clearance/font+.03f));
                    previousDescent=ink.bottom;start=end;
                }
            }
            float needed=firstRows(limit)*font*minLeading;
            return needed<=budget+.0005f ? needed : Float.POSITIVE_INFINITY;
        }

        float height(){return font*leading*rows;}

        int offsetAt(Event event,double time) {
            if (last==0 || event.visibleDuration<=0) return 0;
            double total=event.visibleDuration, elapsed=event.visibleBefore+time-event.since;
            long cycles=Math.max(1L,Math.round(total/Math.max(7,2.8+last*.32)));
            double cycle=total/cycles, hold=Math.min(1.4,cycle*.2);
            double phase=elapsed>=total ? cycle : Math.max(0,elapsed)%cycle;
            return scrollStart(Math.min(last,(int)Math.floor((last+1)*Math.max(0,phase-hold)/(cycle-2*hold))),false);
        }

        void display(int start) {
            if (offset==start) return;
            visible.clear();
            offset=start;
            while (start<boundaries.length-1 && visible.size()<rows) {
                boolean prefix=overflowWidth>0 && offset>0 && visible.isEmpty();
                float available=Math.max(0,room-(prefix ? overflowWidth : 0));
                int end=prefix ? lineEnd(start,available) : lineEnd(start);
                boolean suffix=overflowWidth>0 && visible.size()==rows-1 && end<boundaries.length-1;
                if (suffix) end=lineEnd(start,Math.max(0,available-overflowWidth));
                int limit=boundaries[end];
                if (limit>boundaries[start] && text.charAt(limit-1)=='\n') limit--;
                if (wordWrap) while (limit>boundaries[start] && wrapSpace(text.charAt(limit-1))) limit--;
                String line=text.substring(boundaries[start],limit);
                if (prefix) line=SC_OVERFLOW+line;
                if (suffix) line+=SC_OVERFLOW;
                visible.add(line);
                start=end;
            }
        }
    }

    private static boolean wrapSpace(char c) {return c==' ' || c=='\t';}

    private static int[] wordUnits(String text,int[] boundaries) {
        int[] units=null;
        int index=0;
        Matcher words=WRAP_WORD.matcher(text);
        while (words.find()) {
            while (boundaries[index]<words.start()) index++;
            int start=index;
            while (boundaries[index]<words.end()) index++;
            if (index-start<2) continue;
            if (units==null) units=new int[boundaries.length];
            units[start]=-index;
            Arrays.fill(units,start+1,index,start+1);
        }
        return units;
    }

    private void layoutReadingCards() {
        cardBodies.clear();
        int count=Math.min(5,sc.active.size());
        if (count==0) return;
        float font=scFont(), room=scWidth(font)-.9f*font-.5f;
        if (adaptiveSc) {
            layoutAdaptiveSc(count,font,Math.max(1,room));
            return;
        }
        int extra=Math.max(0,(int)((scSpace/font-count*2.25f)/1.18f+.001f)-count);
        int maxRows=4;
        if (fitScText) {
            room=Math.max(1,room);
            float fixed=count*((SC_HEAD_HEIGHT+SC_BODY_PADDING)*font+Math.max(1,SC_RULE_HEIGHT*font))
                    +(count-1)*SC_CARD_GAP*font;
            extra=Math.max(0,(int)((scSpace-fixed)/(font*SC_LEADING)+.001f)-count);
            maxRows=extra+1;
        }
        int[] limits=new int[count], wanted=new int[count];
        Arrays.fill(limits,1);
        for (int i=0;i<count;i++) {
            ScBody body=new ScBody(sc.active.get(i).text,font,room);
            cardBodies.add(body);
            wanted[i]=body.firstRows(maxRows);
        }
        for (int level=2;level<=maxRows && extra>0;level++) {
            for (int i=0;i<count && extra>0;i++) {
                if (wanted[i]>=level) {limits[i]++;extra--;}
            }
        }
        for (int i=0;i<count;i++) {
            ScBody body=cardBodies.get(i);
            if (fitScText) {
                cardBodies.set(i,fitScBody(body,limits[i]));
                continue;
            }
            body.fitRows(limits[i]);
            if (body.last==0 || limits[i]==1) continue;
            for (float factor : new float[]{.94f,.88f,.82f}) {
                ScBody trial=new ScBody(body.text,font*factor,room);
                trial.fitRows(limits[i]);
                if (trial.last==0) {cardBodies.set(i,trial);break;}
            }
        }
    }

    /** A card's rank on screen stays fixed while its height is negotiated with its neighbours. */
    private final class ScAllocation {
        final int index;
        final ScBody normal, floor;
        final float desired, extraToFit;
        float reserved;

        ScAllocation(int index,float font,float room,float base,float cap) {
            this.index=index;
            normal=new ScBody(sc.active.get(index).text,font,room);
            floor=new ScBody(normal,font*minScBodyScale);
            float floorHeight=floor.minimumStaticHeight(cap);
            desired=Float.isInfinite(floorHeight) ? Float.POSITIVE_INFINITY : normal.fullHeight(cap);
            extraToFit=Math.max(0,floorHeight-base);
            reserved=base;
        }
    }

    private void layoutAdaptiveSc(int count,float font,float room) {
        float fixed=count*((SC_HEAD_HEIGHT+SC_BODY_PADDING)*font+Math.max(1,font*SC_RULE_HEIGHT))
                +(count-1)*font*SC_CARD_GAP;
        float available=Math.max(0,scSpace-fixed);
        float base=Math.min(font*SC_LEADING,available/count),spare=Math.max(0,available-base*count);
        ArrayList<ScAllocation> plans=new ArrayList<>(count);
        for (int i=0;i<count;i++) {
            plans.add(new ScAllocation(i,font,room,base,base+spare));
            cardBodies.add(null);
        }
        plans.sort(Comparator.comparingDouble((ScAllocation p)->p.extraToFit).thenComparingDouble(p->p.desired));
        ArrayList<ScAllocation> complete=new ArrayList<>(count),scrolling=new ArrayList<>(count);
        for (ScAllocation p:plans) {
            if (p.extraToFit<=spare+.0001f) {
                p.reserved+=p.extraToFit;
                spare=Math.max(0,spare-p.extraToFit);
                complete.add(p);
            } else scrolling.add(p);
        }
        complete.sort(Comparator.comparingDouble((ScAllocation p)->p.desired).thenComparingInt(p->p.index));
        for (int i=0;i<complete.size();i++) {
            ScAllocation p=complete.get(i);
            ScBody chosen=fitAdaptiveSc(p,p.reserved+spare/(complete.size()-i));
            cardBodies.set(p.index,chosen);
            spare=Math.max(0,spare+p.reserved-chosen.height());
        }
        // A later card may use fewer lines than its share. Give these pixels back to
        // earlier static cards, beginning with the least readable size on screen.
        complete.sort(Comparator.comparingDouble((ScAllocation p)->cardBodies.get(p.index).font).thenComparingInt(p->p.index));
        for (ScAllocation p:complete) {
            ScBody previous=cardBodies.get(p.index);
            if (spare<.001f || previous.font>=p.normal.font) continue;
            float budget=previous.height()+spare;
            ScBody larger=fitAdaptiveSc(p,budget);
            if (larger.font>previous.font) {
                cardBodies.set(p.index,larger);
                spare=Math.max(0,budget-larger.height());
            }
        }
        scrolling.sort(Comparator.comparingInt(p->p.index));
        for (int i=0;i<scrolling.size();i++) {
            ScAllocation p=scrolling.get(i);
            float budget=p.reserved+spare/(scrolling.size()-i);
            p.floor.fitRows(p.floor.rowsAtHeight(budget));
            cardBodies.set(p.index,p.floor);
            spare=Math.max(0,spare+p.reserved-p.floor.height());
        }
    }

    private ScBody fitAdaptiveSc(ScAllocation p,float height) {
        ScBody normal=p.normal, best=p.floor;
        if (Float.isInfinite(best.minimumStaticHeight(height))) {
            best.fitRows(best.rowsAtHeight(height));
            return best;
        }
        if (!Float.isInfinite(normal.minimumStaticHeight(height))) best=normal;
        else {
            float low=best.font, high=normal.font;
            for (int i=0;i<8;i++) {
                float mid=(low+high)*.5f;
                ScBody trial=new ScBody(normal,mid);
                if (!Float.isInfinite(trial.minimumStaticHeight(height))) {low=mid;best=trial;}
                else high=mid;
            }
        }
        int rows=best.firstRows((int)Math.floor(height/(best.font*SC_COMPACT_LEADING)+.0001f));
        float leading=Math.min(SC_LEADING,Math.max(best.minLeading,height/(rows*best.font)));
        // Keep floor and normal probes immutable when testing a larger allocation later.
        ScBody chosen=(best==p.floor || best==p.normal) ? new ScBody(best,best.font) : best;
        chosen.rows=rows;chosen.leading=leading;
        return chosen;
    }

    private ScBody fitScBody(ScBody normal,int nominalRows) {
        if (normal.fits(nominalRows)) {
            normal.fitRows(nominalRows);
            return normal;
        }
        float bodyHeight=nominalRows*normal.font*SC_LEADING;
        float low=normal.font*minScBodyScale, high=normal.font;
        ScBody best=new ScBody(normal,low);
        if (best.fits(best.rowsAtHeight(bodyHeight))) {
            for (int i=0;i<7;i++) {
                float size=(low+high)*.5f;
                ScBody trial=new ScBody(normal,size);
                if (trial.fits(trial.rowsAtHeight(bodyHeight))) {
                    best=trial;
                    low=size;
                } else high=size;
            }
        }
        best.fitRows(best.rowsAtHeight(bodyHeight));
        return best;
    }

    private void layoutSc() {
        cardLines.clear();
        int n = Math.min(5,sc.active.size());
        if (n==0) return;
        float font = scFont(), room = scWidth(font)-.9f*font;
        paint.setTextSize(font);
        int[] limits = new int[n];
        Arrays.fill(limits,1);
        for (int i=0; i<n; i++) cardLines.add(wrap(sc.active.get(i).text,room,4));
        int extra = Math.max(0,(int)((height*.81f/font-n*2.25f)/1.18f+.001f)-n);
        for (int level=2; level<=4 && extra>0; level++) {
            for (int i=0; i<n && extra>0; i++) {
                if (cardLines.get(i).size()>=level) {limits[i]++; extra--;}
            }
        }
        for (int i=0; i<n; i++) {
            if (cardLines.get(i).size()>limits[i]) cardLines.set(i,wrap(sc.active.get(i).text,room,limits[i]));
        }
    }

    private void drawSc(double time) {
        if (sc.active.isEmpty()) return;
        paint.setTypeface(fonts.global);
        float font = scFont(), box = scWidth(font), x = scLeft ? width*scSideInset : width*(1-scSideInset)-box, y = height*scTopInset;
        float pad = font*.45f, head = font*SC_HEAD_HEIGHT, leading = font*SC_LEADING;
        float right = x+box, rule = Math.max(1,font*SC_RULE_HEIGHT);
        for (int i = 0; i < Math.min(5,sc.active.size()); i++) {
            Event e = sc.active.get(i);
            paint.setTextSize(font);
            ScBody reading = readingLayout ? cardBodies.get(i) : null;
            if (reading!=null) reading.display(reading.offsetAt(e,time));
            ArrayList<String> lines = reading==null ? cardLines.get(i) : reading.visible;
            float bodyFont = reading==null ? font : reading.font;
            float body = font*SC_BODY_PADDING + (reading==null ? Math.max(1,lines.size())*bodyFont*SC_LEADING : reading.height());
            float bottom = y+head+rule+body;
            canvas.save();
            float slide=0;
            if (e.since>e.start && time-e.since<.24) {
                float ease = (float)(1-(time-e.since)/.24);
                slide=-font*.8f*ease*ease;
                canvas.clipRect(x,y,right,bottom);
                canvas.translate(0,slide);
            }
            rounded(x,y,right,bottom,font*.34f,e.background,255);
            rounded(x,y,right,y+head,font*.34f,e.heading,255);
            fill(e.heading,255);
            canvas.drawRect(x,y+head*.6f,right,y+head,paint);
            float baseline = y+font*1.04f;
            paint.setTextSize(font*.94f);
            String amount = "¥"+(e.price==(long)e.price ? Long.toString((long)e.price) : String.valueOf(e.price));
            float amountLeft = right-pad-paint.measureText(amount);
            label(amount,amountLeft,baseline,e.amount,255);
            String uid = e.uid.isEmpty() ? "" : "UID "+e.uid;
            float uidFont=font*.75f;
            paint.setTextSize(uidFont);
            float uidWidth = paint.measureText(uid);
            if (readingLayout && uidWidth>0) {
                float available=Math.max(1,amountLeft-x-2*pad-font*.35f);
                paint.setTextSize(font*.94f);
                float reserve=Math.min(available*.26f,Math.min(font*3,paint.measureText(safeUser(e))));
                uidFont*=Math.min(1,(available-reserve)/uidWidth);
                paint.setTextSize(uidFont);
                uidWidth=paint.measureText(uid);
            }
            paint.setTextSize(font*.94f);
            float gap = uid.isEmpty() ? 0 : font*.35f;
            String nick = fit(safeUser(e),amountLeft-x-2*pad-uidWidth-gap);
            label(nick,x+pad,baseline,e.username,255);
            if (!uid.isEmpty()) {
                float uidX = x+pad+paint.measureText(nick)+gap;
                paint.setTextSize(uidFont);
                label(uid,uidX,baseline,readingLayout ? readable(e.heading) : e.username,255);
            }
            if (recording) {
                TimerBar bar=timerBars[barCount++];
                bar.event=e;
                bar.x=x*outputWidth/width;
                bar.y=(y+head+slide)*outputHeight/height;
                bar.width=box*outputWidth/width;
                bar.height=rule*outputHeight/height;
                bar.color=withAlpha(e.heading,220);
            } else {
                fill(e.heading,220);
                canvas.drawRect(x,y+head,x+remaining(e,time)*box,y+head+rule,paint);
            }
            paint.setTextSize(bodyFont);
            Typeface headerFace=paint.getTypeface();
            if (adaptiveSc) paint.setTypeface(scMetrics.getTypeface());
            float bodyY = y+head+rule+(reading==null ? font*1.13f : font*.2f+bodyFont*.93f);
            for (String line:lines) {
                label(line,x+pad,bodyY,e.foreground,255);
                bodyY += reading==null ? leading : bodyFont*reading.leading;
            }
            if (adaptiveSc) paint.setTypeface(headerFace);
            canvas.restore();
            y = bottom+font*SC_CARD_GAP;
        }
    }

    private ArrayList<String> wrap(String text,float room,int limit) {
        ArrayList<String> lines = new ArrayList<>(limit);
        String[] blocks = text.split("\\n",-1);
        for (int i=0; i<blocks.length && lines.size()<limit; i++) {
            String rest = blocks[i].trim();
            if (rest.isEmpty()) lines.add("");
            while (!rest.isEmpty() && lines.size()<limit) {
                int count = fittingChars(rest,room);
                if (count <= 0) break;
                if (lines.size()==limit-1 && (count<rest.length() || i<blocks.length-1)) {
                    String tail = rest.substring(0,fittingChars(rest,room-paint.measureText("…")));
                    lines.add(tail+"…"); break;
                }
                lines.add(rest.substring(0,count));
                rest = rest.substring(count).trim();
            }
        }
        return lines;
    }

    private void drawNotices() {
        paint.setTypeface(fonts.global);
        if (!legacyLayout) {
            float bottom = height*(subtitles.active.isEmpty() ? .94f : .78f);
            if (adjustableCards) {
                boolean lowCaption = !fixedNotices && !subtitles.active.isEmpty() && subtitleY>=.82f;
                bottom = height*(1-noticeBottomInset-(lowCaption ? .20f : 0));
            }
            if (!gifts.active.isEmpty() && (guards.active.isEmpty() || height >= 160)) {
                bottom = drawNotice(gifts.active.get(0),false,bottom);
            }
            if (!guards.active.isEmpty()) drawNotice(guards.active.get(0),true,bottom);
            return;
        }
        float y = height * (subtitles.active.isEmpty() ? .91f : .75f);
        if (!gifts.active.isEmpty()) y = drawNotice(gifts.active.get(0), false, y);
        if (!guards.active.isEmpty()) drawNotice(guards.active.get(0), true, y);
    }

    private float drawNotice(Event event, boolean guard, float bottom) {
        float left = width * noticeSideInset, pad = cardFont * .5f;
        float top = bottom - cardFont * 1.57f;
        paint.setTextSize(cardFont * .88f);
        String kind = (giftEmoji && !guard ? GIFT_ICON + " " : "") +
                (event.noticeLabel.isEmpty() ? ReplayLocale.text(guard ? "上舰" : "礼物") : event.noticeLabel);
        float iconSize = guard ? (boardingBadge==null ? 0 : paint.getTextSize()*1.2f)
                : giftIcon && !giftEmoji ? paint.getTextSize() : 0;
        float iconAdvance = iconSize == 0 ? 0 : iconSize + paint.measureText(" ");
        float kindWidth = iconAdvance + paint.measureText(kind);
        String notice = event.noticeLine;
        if (notice.isEmpty()) {
            String action = " " + ReplayLocale.text(guard ? "开通" : "送出") + " ";
            String number = guard ? " · " + event.count + ReplayLocale.text("个月") : " ×" + event.count;
            notice = safeUser(event) + action + (guard ? ReplayLocale.text(event.text) : event.text) + number;
        }
        String line = fit(notice,
                width * (legacyLayout ? .64f : .39f) - 4 * pad - kindWidth);
        float right = left + 3 * pad + kindWidth + paint.measureText(line);
        if (!legacyLayout && scLeft) {
            left = width*(1-noticeSideInset)-(right-left);
            right = width*(1-noticeSideInset);
        }
        int accent = guard ? GUARD_ACCENT : GIFT_ACCENT;
        rounded(left, top, right, bottom, cardFont * .27f,
                guard ? GUARD_BACKGROUND : GIFT_BACKGROUND, 255);
        rounded(left, top, left + cardFont * .17f, bottom, cardFont * .1f, accent, 255);
        float baseline = top + cardFont * 1.05f;
        if (iconSize > 0) {
            float iconTop=baseline-iconSize*.84f;
            if (guard) {
                shape.set(left+pad,iconTop,left+pad+iconSize,iconTop+iconSize);
                fill(Color.WHITE,255);
                canvas.drawBitmap(boardingBadge,null,shape,paint);
            } else drawGiftIcon(left+pad,iconTop,iconSize);
        }
        label(kind, left + pad + iconAdvance, baseline, accent, 255);
        label(line, left + pad * 2 + kindWidth, baseline, Color.WHITE, 255);
        return top - cardFont * .19f;
    }

    private void drawGiftIcon(float left, float top, float size) {
        float middle = left + size * .5f, right = left + size;
        float radius = size * .06f, ribbon = size * .055f;
        // Unpainted space between the two halves leaves a ribbon over the card background.
        rounded(left + size * .12f, top + size * .45f, middle - ribbon, top + size * .95f, radius, GIFT_ACCENT, 255);
        rounded(middle + ribbon, top + size * .45f, right - size * .12f, top + size * .95f, radius, GIFT_ACCENT, 255);
        rounded(left + size * .05f, top + size * .30f, right - size * .05f, top + size * .47f, radius, GIFT_ACCENT, 255);
        rounded(middle - size * .28f, top + size * .05f, middle, top + size * .34f, size * .12f, GIFT_ACCENT, 255);
        rounded(middle, top + size * .05f, middle + size * .28f, top + size * .34f, size * .12f, GIFT_ACCENT, 255);
    }

    private void drawSubtitles() {
        if (subtitles.active.isEmpty()) return;
        paint.setTypeface(fonts.subtitle);
        paint.setTextSize(subtitleSize);
        ArrayList<String> lines = new ArrayList<>(4);
        float room = width * .86f;
        for (int i = subtitles.active.size() - 1; i >= 0 && lines.size() < 4; i--) {
            String[] sentences = subtitles.active.get(i).text.split("\n");
            for (String sentence : sentences) {
                String rest = sentence.trim();
                while (!rest.isEmpty() && lines.size() < 4) {
                    int count = fittingChars(rest, room);
                    if (wordWrap && count>0 && count<rest.length()) {
                        Matcher words=WRAP_WORD.matcher(rest);
                        while (words.find() && words.start()<count) {
                            if (words.start()>0 && words.end()>count) {count=words.start();break;}
                        }
                    }
                    if (count <= 0) break;
                    lines.add(wordWrap ? rest.substring(0,count).trim() : rest.substring(0,count));
                    rest = rest.substring(count).trim();
                }
                if (lines.size() >= 4) break;
            }
        }
        float spacing = subtitleSize * 1.23f;
        float contentHeight = Math.max(0,lines.size()-1)*spacing + subtitleSize*1.17f;
        float bottom = Math.min(height*.98f,Math.max(height*.02f+contentHeight,height*subtitleY));
        float base = (legacyLayout ? height*.95f : bottom-subtitleSize*.20f) -
                Math.max(0, lines.size() - 1) * spacing;
        float maxWidth = 0;
        for (String line : lines) maxWidth = Math.max(maxWidth,paint.measureText(line));
        float safeHalf = maxWidth*.5f + subtitleSize*.24f + width*.02f;
        float center = legacyLayout ? width*.5f : Math.max(safeHalf,Math.min(width-safeHalf,width*subtitleX));
        for (String line : lines) {
            float wide = paint.measureText(line);
            float x = center - wide*.5f;
            rounded(x - subtitleSize * .24f, base - subtitleSize * .97f,
                    x + wide + subtitleSize * .24f, base + subtitleSize * .20f, subtitleSize * .12f,
                    Color.BLACK, (int) (255 * subtitleBackground));
            label(line, x, base, subtitleColor, 255);
            base += spacing;
        }
    }

    private String fit(String text, float maxWidth) {
        if (maxWidth <= 0) return "";
        int count = fittingChars(text, maxWidth);
        if (count == text.length()) return text;
        return text.substring(0, fittingChars(text, Math.max(0, maxWidth - paint.measureText("…")))) + "…";
    }

    private int fittingChars(String text, float maxWidth) {
        if (maxWidth <= 0) return 0;
        int count = paint.breakText(text, true, maxWidth, null);
        if (count < text.length() && count > 0 && Character.isHighSurrogate(text.charAt(count - 1))) count--;
        return count;
    }

    private static String safeUser(Event event) {
        return event.user.isEmpty() ? ReplayLocale.text("观众") : event.user;
    }

    private void label(String text, float x, float y, int color, int alpha) {
        fill(color, alpha);
        if (recording && !text.isEmpty()) coverage.union(x-1,y+paint.ascent()-1,x+paint.measureText(text)+1,y+paint.descent()+1);
        canvas.drawText(text, x, y, paint);
    }

    private void rounded(float left, float top, float right, float bottom, float radius,
                         int color, int alpha) {
        if (right <= left || bottom <= top || alpha <= 0) return;
        if (recording) coverage.union(left,top,right,bottom);
        fill(color, alpha);
        shape.set(left, top, right, bottom);
        canvas.drawRoundRect(shape, radius, radius, paint);
    }

    private void fill(int color, int alpha) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(color, alpha));
    }

    private static int withAlpha(int color, int alpha) {
        return ((color >>> 24) * alpha / 255 << 24) | (color & 0xffffff);
    }

    private static int readColor(JSONObject data, String key, int fallback) {
        String color = data.optString(key, "");
        if (color.length() != 7 || color.charAt(0) != '#') return fallback;
        try { return Color.parseColor(color); } catch (IllegalArgumentException ignored) { return fallback; }
    }

    private static int readable(int color) {
        return .299 * Color.red(color) + .587 * Color.green(color) + .114 * Color.blue(color) >= 157
                ? 0xff211b16 : Color.WHITE;
    }

    private static double linear(int channel) {
        double v = channel/255.;
        return v<=.04045 ? v/12.92 : Math.pow((v+.055)/1.055,2.4);
    }

    private static double luminance(int c) {
        return .2126*linear(Color.red(c))+.7152*linear(Color.green(c))+.0722*linear(Color.blue(c));
    }

    private static int contrastInk(int ink,int ground,double target) {
        double bg = luminance(ground);
        double againstBlack=(bg+.05)/.05, againstWhite=1.05/(bg+.05);
        int edge = target>4.5 ? (againstBlack>=againstWhite ? 0 : 255) : (bg>.179 ? 0 : 255);
        target = Math.min(target,Math.max(againstBlack,againstWhite));
        for (int i=0; i<12; i++) {
            double fg = luminance(ink);
            if ((Math.max(bg,fg)+.05)/(Math.min(bg,fg)+.05)>=target) break;
            ink = Color.rgb(Math.round(.78f*Color.red(ink)+.22f*edge),
                    Math.round(.78f*Color.green(ink)+.22f*edge),Math.round(.78f*Color.blue(ink)+.22f*edge));
        }
        return ink;
    }

    private static boolean finite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private static double duration(JSONObject item, String type, double start) {
        double fallback = "sc".equals(type) ? 4.5 : "guard".equals(type) ? 10 : 3;
        return limit(item.optDouble("duration", fallback), .05, Double.MAX_VALUE - start, fallback);
    }

    private static double limit(double value, double min, double max, double fallback) {
        return finite(value) ? Math.max(min, Math.min(max, value)) : fallback;
    }

    @Override public void close() {
        if (raster != null) raster.recycle();
        for (Patch patch:patches) if (patch.bitmap!=null) patch.bitmap.recycle();
        for (Bitmap image:new HashSet<>(emotes.values())) {
            if (image != null && !image.isRecycled()) image.recycle();
        }
    }
}
