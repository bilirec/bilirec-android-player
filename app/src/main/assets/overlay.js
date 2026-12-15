/* All animation uses the video's time in seconds, including after seeking. */
(function () {
  'use strict';

  const css = `
.br-paint{position:absolute;top:0;left:0;width:100%;height:100%;overflow:hidden;pointer-events:none;user-select:none;font:500 13px/1.3 Roboto,"Noto Sans CJK SC",sans-serif;color:white;text-align:left}
.br-paint *{box-sizing:border-box}
.br-paint canvas{display:block;width:100%;height:100%;position:absolute;left:0;top:0}
.br-chat-layers{position:absolute;left:0;right:0;top:0;bottom:0;z-index:0}
.br-chat-tracks{position:absolute;left:0;right:0;top:0;bottom:0;overflow:hidden}
.br-chat-track{position:absolute;left:0;top:0;width:0;height:0;overflow:visible}
.br-paint .br-chat-motion[hidden]{display:none}
.br-paint[data-chat-layer="cards"] > .br-chat-layers{z-index:1}
.br-paint .br-caption{z-index:2}
.br-paint[data-chat-layer="all"] > .br-chat-layers{z-index:3}
.br-paint .br-scs,.br-paint .br-toasts{position:absolute;display:flex;flex-direction:column;align-items:flex-start}
.br-paint .br-scs{transform-origin:top right;-webkit-text-size-adjust:none;text-size-adjust:none}
.br-paint.br-sc-left .br-scs{transform-origin:top left}
.br-paint .br-sc+.br-sc{margin-top:.22em}
.br-paint .br-toasts{max-width:39%;align-items:flex-start}
.br-paint.br-sc-left .br-toasts{align-items:flex-end}
.br-paint .br-sc{width:100%;border-radius:.38em;overflow:hidden;box-shadow:0 1px 3px rgba(0,0,0,.46)}
.br-paint .br-sc-head{display:flex;align-items:center;padding:.14em .45em;font-size:.94em;line-height:1.18;font-weight:700;white-space:nowrap}
.br-paint .br-icon{flex:none;font-size:.83em;font-weight:800;letter-spacing:.03em}
.br-paint .br-user{flex:0 1 auto;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.br-paint .br-uid{flex:0 0 auto;font-size:.79em;margin-left:.4em;font-variant-numeric:tabular-nums}
.br-paint .br-price{flex:0 0 auto;margin-left:auto;padding-left:.5em;font-variant-numeric:tabular-nums}
.br-paint .br-sc-body{padding:.20em .45em .24em}
.br-paint .br-message{position:relative;overflow:hidden}
.br-paint .br-message-text{position:absolute;top:0;left:0;white-space:pre;line-height:1.18;transform-origin:top left}
.br-paint .br-bar{height:1px;transform-origin:left;opacity:.85}
.br-paint .br-toast{display:flex;align-items:center;max-width:100%;padding:.28em .56em;border-radius:.35em;background:rgba(24,32,46,.93);border-left:.21em solid #f6bb76;color:#fff;box-shadow:0 1px 4px rgba(0,0,0,.45);font-size:.9em}
.br-paint .br-toast .br-icon{color:#ffd798;margin-right:.5em}
.br-paint .br-guard .br-icon::before{content:"";display:inline-block;width:1.2em;height:1.2em;margin-right:.25em;vertical-align:-.2em;background:url('boarding-badge.png') center/contain no-repeat}
.br-paint .br-guard{background:rgba(48,35,78,.94);border-color:#c3a7ff}
.br-paint .br-guard .br-icon{color:#e1d4ff}
.br-paint .br-toast+.br-toast{margin-top:.18em}
.br-paint .br-toast-line{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.br-paint .br-caption{position:absolute;left:0;top:0;width:max-content;max-width:92%;text-align:center;font-weight:600;line-height:1.25;white-space:pre-line;overflow-wrap:break-word;word-break:break-word;text-shadow:0 1px 2px #000}
.br-paint .br-caption span{background:rgba(0,0,0,.73);padding:1px .28em;border-radius:3px;-webkit-box-decoration-break:clone;box-decoration-break:clone;pointer-events:auto;touch-action:none}
`;

  function node(tag, name, parent) {
    const element = document.createElement(tag);
    element.className = name;
    parent.appendChild(element);
    return element;
  }

  function upperBound(items, time, key) {
    let lo = 0, hi = items.length;
    while (lo < hi) {
      const mid = lo + Math.floor((hi - lo) / 2);
      if (items[mid][key] <= time) lo = mid + 1;
      else hi = mid;
    }
    return lo;
  }

  // A prefix maximum keeps long SCs and overlapping subtitle cues seekable.
  // Between start/end boundaries the same collection is reused on every frame.
  function intervals(items, startKey, endOf) {
    let maximum = -Infinity;
    const latestEnds = items.map(item => (maximum = Math.max(maximum, endOf(item))));
    let previous = Infinity, next = -Infinity, active = [];
    return function (time) {
      if (previous <= time && time < next) return active;
      previous = time;
      let index = upperBound(items, time, startKey);
      next = index < items.length ? items[index][startKey] : Infinity;
      active = [];
      while (--index >= 0 && latestEnds[index] > time) {
        const end = endOf(items[index]);
        if (end > time) {
          active.push(items[index]);
          next = Math.min(next, end);
        }
      }
      active.reverse();
      return active;
    };
  }

  function duration(event) {
    if (event.type === 'sc' && event.scEnd > event.time) return event.scEnd-event.time;
    return event.duration > 0 ? event.duration : ({sc: 4.5, gift: 3, guard: 10})[event.type];
  }

  function hex(value, fallback) {
    return typeof value === 'string' && /^#[a-f\d]{6}$/i.test(value) ? value : fallback;
  }

  function lightOrDark(color) {
    const rgb = parseInt(color.slice(1), 16);
    const luminance = .299 * (rgb >> 16) + .587 * ((rgb >> 8) & 255) + .114 * (rgb & 255);
    return luminance > 157 ? '#191923' : '#ffffff';
  }

  function contrastInk(requested, ground) {
    function lum(v) {
      const a = [v>>16,(v>>8)&255,v&255].map(x => {
        const c = x/255;
        return c<=.04045 ? c/12.92 : Math.pow((c+.055)/1.055,2.4);
      });
      return .2126*a[0]+.7152*a[1]+.0722*a[2];
    }
    const bg = lum(parseInt(ground.slice(1),16));
    let value = parseInt(requested.slice(1),16);
    const edge = bg > .179 ? 0 : 255;
    for (let i=0; i<12; i++) {
      const fg = lum(value);
      if ((Math.max(bg,fg)+.05)/(Math.min(bg,fg)+.05)>=4.5) break;
      const mix = c => Math.round(.78*c+.22*edge);
      value = (mix(value>>16)<<16)|(mix((value>>8)&255)<<8)|mix(value&255);
    }
    return '#'+('000000'+value.toString(16)).slice(-6);
  }

  const segmenter = window.Intl && Intl.Segmenter ? new Intl.Segmenter(undefined,{granularity:'grapheme'}) : null;
  function graphemeOffsets(text) {
    const offsets = [0];
    if (segmenter) {
      for (const group of segmenter.segment(text)) offsets.push(group.index + group.segment.length);
    } else {
      // Older WebViews lack Intl.Segmenter. Keep common emoji sequences and combining marks together.
      let index = 0, previous = -1, flags = 0;
      for (const char of text) {
        const n = char.codePointAt(0), flag = n >= 0x1f1e6 && n <= 0x1f1ff;
        const suffix = (n>=0x300 && n<=0x36f) || n===0x20e3 || (n>=0xfe00 && n<=0xfe0f) ||
          (n>=0x1f3fb && n<=0x1f3ff) || (n>=0xe0020 && n<=0xe007f);
        if (index && previous!==0x200d && n!==0x200d && !suffix && !(flag && flags%2)) offsets.push(index);
        index += char.length; previous=n; flags=flag ? flags+1 : 0;
      }
      if (index) offsets.push(index);
    }
    return offsets;
  }

  const scLineHeight = 1.18, minScStaticLineHeight = 1.10, minScTextScale = .50, scOmission = '...';

  // Boundaries inside a word point to its start. Its start stores the negative end.
  // CJK characters keep their normal grapheme breaks, including around a Latin word.
  function scWordUnits(text, offsets) {
    const tokens=/\[[^\[\]\n]{1,100}\]|[“‘("]*[A-Za-z0-9_\u00c0-\u024f\u0300-\u036f]+(?:['’][A-Za-z0-9_\u00c0-\u024f\u0300-\u036f]+)*[,.!?;:%…’”")，。！？]*/g;
    let units=null, index=0, match;
    while ((match=tokens.exec(text))) {
      while (offsets[index]<match.index) index++;
      const start=index;
      while (offsets[index]<tokens.lastIndex) index++;
      if (index-start<2) continue;
      if (!units) units=new Int32Array(offsets.length);
      units[start]=-index;
      units.fill(start+1,start+1,index);
    }
    return units;
  }

  function scParagraph(text, offsets, units, room, widthOf, scrolling) {
    const length = offsets.length-1, breaks = new Map();
    const limit = room - (scrolling ? widthOf(scOmission + scOmission) : 0);
    function next(start) {
      if (breaks.has(start)) return breaks.get(start);
      const newline = text.indexOf('\n',offsets[start]);
      let low = start, high = Math.min(length,start+32);
      const fits = end => (newline < 0 || offsets[end] <= newline) &&
        widthOf(text.slice(offsets[start],offsets[end])) <= limit;
      while (high<length && fits(high)) {low=high;high=Math.min(length,start+(high-start)*2);}
      while (low < high) {
        const mid = Math.ceil((low+high)/2);
        if (fits(mid)) low=mid;
        else high=mid-1;
      }
      const tooWide = low===start && offsets[start]!==newline;
      const end = tooWide ? start+1 : low;
      const wordStart=units && units[end]>0 ? units[end]-1 : start;
      const stop=wordStart>start ? wordStart : end;
      let resume=stop;
      while (resume<length && (text[offsets[resume]]===' ' || text[offsets[resume]]==='\t')) resume++;
      const line = {text:text.slice(offsets[start],offsets[stop]).replace(/[ \t]+$/,''),
        next:resume+(offsets[resume]===newline ? 1 : 0),tooWide};
      breaks.set(start,line);
      return line;
    }
    function endAt(start,rows) {
      while (rows-- && start<length) start=next(start).next;
      return start;
    }
    const wordFits=new Map();
    function scrollStart(index, forward) {
      if (!units || units[index]<=0) return index;
      const start=units[index]-1, end=-units[start];
      if (!wordFits.has(start)) wordFits.set(start,widthOf(text.slice(offsets[start],offsets[end]))<=limit);
      return wordFits.get(start) ? (forward ? end : start) : index;
    }
    function finalStart(rows) {
      let start=0, end=length;
      while (start<end) {
        const mid=(start+end)>>>1;
        if (endAt(mid,rows)===length) end=mid;
        else start=mid+1;
      }
      return scrollStart(start,true);
    }
    function read(start,rows) {
      const lines=[];
      let end=start, tooWide=false;
      while (lines.length<rows && end<length) {
        const line=next(end);
        lines.push(line.text);end=line.next;tooWide=tooWide || line.tooWide;
      }
      const complete=end===length;
      if (scrolling && lines.length) {
        if (start>0) lines[0]=scOmission+lines[0];
        if (!complete) lines[lines.length-1]+=scOmission;
      }
      return {lines,fits:complete && !tooWide};
    }
    return {read,finalStart,scrollStart};
  }

  function scMessageLayout(text,room,font,measure,inkLeading) {
    text = String(text || '').replace(/\r\n?/g,'\n');
    const offsets=graphemeOffsets(text);
    const units=scWordUnits(text,offsets);
    const paragraphAt=(scale,scrolling)=>scParagraph(text,offsets,units,room,value=>measure(value,font)*scale,scrolling);
    const normal=paragraphAt(1,false);
    let smallest;
    function rowsAt(height,scale,leading) {
      return Math.max(0,Math.floor((height+.001)/(font*scale*leading)));
    }
    function attempt(height,scale,reserve=false) {
      const paragraph=scale===1 ? normal : scale===minScTextScale ?
        (smallest || (smallest=paragraphAt(scale,false))) : paragraphAt(scale,false);
      const limit=rowsAt(height,scale,minScStaticLineHeight);
      const first=paragraph.read(0,limit);
      const rows=Math.max(1,first.lines.length);
      const textSize=rows*font*scale, natural=textSize*scLineHeight;
      let minimum=natural;
      if (first.fits && (reserve || natural>height+.001)) {
        const safeLeading=inkLeading ? inkLeading(first.lines,font) : minScStaticLineHeight;
        minimum=textSize*safeLeading;
      }
      // Tighten only extra line spacing when it makes a larger static size fit.
      const used=Math.max(minimum,Math.min(natural,height));
      return {scale,paragraph,rows,last:0,fits:limit>0 && first.fits && minimum<=height+.001,
        height:used,leading:used/textSize,minimum};
    }
    function desired(height,scale) {
      const reserve=scale<1;
      const trial=attempt(height,scale,reserve);
      return trial.fits ? (reserve ? trial.minimum : trial.height) : Infinity;
    }
    function fit(height) {
      const full=attempt(height,1);
      if (full.fits) return full;
      let best=attempt(height,minScTextScale);
      if (!best.fits) {
        const rows=Math.max(1,rowsAt(height,minScTextScale,scLineHeight));
        const paragraph=paragraphAt(minScTextScale,true);
        return {scale:minScTextScale,paragraph,rows,last:paragraph.finalStart(rows),
          height:rows*font*scLineHeight*minScTextScale,leading:scLineHeight};
      }
      let high=1;
      for (let i=0;i<7;i++) {
        const scale=(high+best.scale)/2;
        const trial=attempt(height,scale);
        if (trial.fits) best=trial;
        else high=scale;
      }
      return best;
    }
    return {desired,fit};
  }

  function scTextOffset(t, total, last) {
    if (!last || total<=0) return 0;
    const cycles = Math.max(1,Math.round(total/Math.max(7,2.8+last*.32)));
    const cycle = total/cycles, hold = Math.min(1.4,cycle*.2);
    const phase = t>=total ? cycle : Math.max(0,t)%cycle;
    return Math.min(last, Math.floor((last+1)*Math.max(0,phase-hold)/(cycle-2*hold)));
  }

  // A short window of same-direction messages shares a single native transform.
  // Layout and rasterization happen once on entry. Its phase is anchored to the
  // document timeline, including for messages arriving during another flight.
  function createChatTracks(host) {
    if (typeof host.animate!=='function' || !document.timeline) return null;
    const root=node('div','br-chat-tracks',host);
    const groups=[];
    let anchorTime=0,anchorWall=0,velocity=0;

    function sync(group) {
      const animation=group.animation;
      if (!animation) return;
      const age=(anchorTime-group.epoch)*1000;
      if (velocity>0) {
        animation.playbackRate=velocity;
        animation.startTime=anchorWall-age/velocity;
      } else {
        animation.pause();
        animation.currentTime=age;
      }
    }

    function updateClock(time,wall,rate) {
      anchorTime=time; anchorWall=wall; velocity=rate;
      groups.forEach(sync);
    }

    function add(b,g,sprite) {
      const direction=b.mode==='scroll' ? -1 : b.mode==='reverse' ? 1 : 0;
      const span=g.width/g.speed;
      const bucket=direction ? Math.floor(b.time/span) : 0;
      let group;
      for (let i=groups.length-1;i>=0;i--) {
        const candidate=groups[i];
        if (candidate.direction===direction && candidate.bucket===bucket && candidate.until>=b.end) {group=candidate;break;}
        // A newer glyph may join an older batch only if doing so preserves
        // the paint order wherever the ink of different batches could touch.
        let overlaps=false;
        for (const other of candidate.members) {
          if (b.inkTop<=other.inkBottom && other.inkTop<=b.inkBottom) {overlaps=true;break;}
        }
        if (overlaps) break;
      }
      if (!group) {
        const element=node('div','br-chat-track',root),epoch=bucket*span;
        const seconds=span+(g.width+Math.max(1.6*g.width,b.textWidth)+8)/g.speed+1;
        group={element,epoch,bucket,direction,until:direction ? epoch+seconds : Infinity,members:new Set(),animation:null};
        groups.push(group);
        if (direction) {
          // One screen of arrivals plus the longest remaining trip, ending fully offscreen.
          const distance=direction*seconds*g.speed;
          group.animation=element.animate([{transform:'translate3d(0,0,0)'},
            {transform:'translate3d('+distance+'px,0,0)'}],{duration:seconds*1000,easing:'linear',fill:'both'});
          sync(group);
        }
      }
      const elapsed=(b.time-group.epoch)*g.speed;
      let x=(g.width-b.textWidth)/2;
      if (direction<0) x=g.width+2+elapsed;
      if (direction>0) x=-b.textWidth-2-elapsed;
      const image=sprite.image, style=image.style;
      style.left=(Math.round((x-sprite.pad)*g.ratio)/g.ratio)+'px';
      style.top=(Math.round((4+b.row*g.laneHeight-sprite.pad)*g.ratio)/g.ratio)+'px';
      style.width=sprite.w+'px'; style.height=sprite.h+'px';
      group.element.appendChild(image);
      group.members.add(b);
      b.track=group;
    }

    function remove(b) {
      const group=b.track;
      if (!group) return;
      b.sprite.image.remove();
      b.track=null;
      group.members.delete(b);
      if (!group.members.size) {
        if (group.animation) group.animation.cancel();
        group.element.remove();
        groups.splice(groups.indexOf(group),1);
      }
    }

    function close() {
      groups.forEach(group=>{
        if (group.animation) group.animation.cancel();
        for (const b of group.members) {b.track=null; b.sprite.image.remove();}
      });
      groups.length=0;
      root.remove();
    }
    return {add,remove,updateClock,close};
  }

  const chatLayerChoices=[['off','关闭'],['cards','在互动卡片上方'],['all','在字幕和互动卡片上方']];
  function chatLayer(values) {
    if (chatLayerChoices.some(choice=>choice[0]===values.chatLayer)) return values.chatLayer;
    return typeof values.chatOnTop==='boolean' ? (values.chatOnTop ? 'all' : 'off') : 'cards';
  }
  function noticeBottom(value) {
    if (!Number.isFinite(value) || value===.02) return .23;
    // Older sliders stored the extra margin above a 20% caption allowance.
    return Math.max(.20,Math.min(.32,value<=.12 ? .20+value : value));
  }
  window.ReplayLayerSettings={choices:chatLayerChoices,chatLayer,noticeBottom};

  window.createOverlay = function (host) {
    if (!document.getElementById('br-paint-css')) {
      const sheet = node('style', '', document.head);
      sheet.id = 'br-paint-css';
      sheet.textContent = css;
    }
    const stage = node('div', 'br-paint', host);
    stage.dataset.chatLayer='cards';
    stage.setAttribute('aria-hidden', 'true');
    const chatLayers = node('div','br-chat-layers',stage);
    const canvas = node('canvas', '', chatLayers);
    const ctx = canvas.getContext('2d');
    const motion = node('canvas','br-chat-motion',chatLayers);
    motion.hidden=true;
    let worker=null, workerTried=false, workerVisible=false, nextGlyph=0;
    let sentRate=-1, sentHold=false, sentAt=-Infinity, sceneRevision=0, visibleRevision=0;
    const display=window.ReplayChatMotion && ReplayChatMotion.displayClock();
    let tracks=display && createChatTracks(chatLayers), trackClockReady=false;
    const scs = node('div', 'br-scs', stage);
    const toasts = node('div', 'br-toasts', stage);
    const caption = node('div', 'br-caption', stage);
    const family=scope=>window.ReplayFonts ? ReplayFonts.family(scope) : 'Roboto,"Noto Sans CJK SC",sans-serif';
    let globalFamily=family('global'), chatFamily=family('chat'), subtitleFamily=family('subtitle');
    stage.style.fontFamily=globalFamily;
    caption.style.fontFamily=subtitleFamily;
    const options = {chat:true, sc:true, gift:true, guard:true, subtitles:true, chatLayer:'cards', fontScale:1, opacity:1,
      speed:1, area:.78, density:1, outline:2.6, cardScale:1, subtitleScale:1, subtitleBackground:.73,
      chatOffset:0, subtitleOffset:0, subtitleX:.5, subtitleY:.96, subtitleColor:'#ffffff', scLeft:false,
      scTopInset:.04, scSideInset:.04, noticeBottomInset:.23, noticeSideInset:.02};
    const measure = document.createElement('canvas').getContext('2d');
    function measureBodyMetrics(text,font) {
      measure.font = '500 '+font+'px '+globalFamily;
      return measure.measureText(text);
    }
    function measureBody(text,font) {
      return measureBodyMetrics(text,font).width;
    }
    function scInkLeading(lines,font) {
      let extent=0, previousDescent=0;
      for (const line of lines) {
        const box=measureBodyMetrics(line,font);
        const ascent=box.actualBoundingBoxAscent, descent=box.actualBoundingBoxDescent;
        if (!Number.isFinite(ascent) || !Number.isFinite(descent)) return scLineHeight;
        extent=Math.max(extent,ascent+Math.max(descent,previousDescent));
        previousDescent=descent;
      }
      return Math.max(minScStaticLineHeight,Math.min(scLineHeight,extent/font+.03));
    }
    const empty = [];
    let chats = [], scAt = () => empty, giftsAt = () => empty, guardsAt = () => empty, captionsAt = () => empty;
    let widestEmote=NaN;
    let hasSc = false, hasGifts = false, hasGuards = false, hasCaptions = false, spritePixels = 0;
    const idleSprites=[];
    let idlePixels=0;
    let width = 0, height = 0, laneHeight = 0, laneCount = 0, speed = 0, controlInset = 0, captionTop = Infinity, cardFont = 0;
    let lastTime = 0, lastPaint = NaN, chatCursor = 0, onScreen = [], lanes = [];
    let chatPaused=true, chatContentPending=false;
    let shownSc = null, shownGifts = null, shownGuards = null, shownCaptions = null;
    let cards = [], notices = [];
    let clearCanvas = false;
    let planDirty=true, fixedOnly=false, fixedCount=0, fixedEpoch=0, nextTrackChange=-Infinity;
    let motionRate=0, lastRunningRate=1, lastTimelineWall=0;

    function resize(force, preserveChat) {
      const w = Math.round(host.clientWidth), h = Math.round(host.clientHeight);
      const oldWidth=width, oldHeight=height, oldCount=laneCount, oldLaneHeight=laneHeight;
      const dimensionsChanged=w !== width || h !== height;
      if (dimensionsChanged) {
        width = w; height = h;
        const ratio = Math.min(window.devicePixelRatio || 1, 2);
        if (canvas.width!==Math.round(w*ratio)) canvas.width=Math.round(w*ratio);
        if (canvas.height!==Math.round(h*ratio)) canvas.height=Math.round(h*ratio);
        ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
      } else if (force !== true) return;
      const baseLane = Math.max(15,Math.round(Math.max(19,Math.min(33,w/22))*.65));
      laneHeight = Math.max(10,Math.round(baseLane*options.fontScale));
      if (laneHeight!==oldLaneHeight) widestEmote=NaN;
      laneCount = Math.max(1, Math.min(18, Math.floor((h * options.area - 6) / laneHeight)));
      speed = Math.max(48, w / 5.8) * options.speed;
      chatLayers.style.opacity = String(options.opacity);
      cardFont = Math.max(10, Math.min(17, w / 45)) * .8 * options.cardScale;
      stage.style.fontSize = cardFont + 'px';
      caption.style.fontSize = Math.round(Math.max(14, Math.min(27, w / 22)) * .85) * options.subtitleScale + 'px';
      caption.style.color = options.subtitleColor;
      stage.classList.toggle('br-sc-left', !!options.scLeft);
      const scGap = options.scSideInset*100+'%', noticeGap = options.noticeSideInset*100+'%';
      scs.style.top = options.scTopInset*100+'%';
      scs.style.left = options.scLeft ? scGap : 'auto';
      scs.style.right = options.scLeft ? 'auto' : scGap;
      toasts.style.left = options.scLeft ? 'auto' : noticeGap;
      toasts.style.right = options.scLeft ? noticeGap : 'auto';
      toasts.style.bottom = options.noticeBottomInset*100+'%';
      shownSc = shownGifts = shownGuards = null; shownCaptions = undefined;
      // Minor changes to the available height also occur during ordinary UI
      // layout. Keep live messages in their assigned rows, even if a new row
      // just fits. Newly arriving messages use the new lane count.
      const heightOnly=dimensionsChanged && w===oldWidth && h>0 && oldHeight>0 &&
        (laneCount===oldCount || Math.abs(h-oldHeight)<laneHeight);
      if (heightOnly && !(force===true && preserveChat!==true)) {
        planDirty=true;fixedOnly=false;
        paintChat(lastTime-options.chatOffset,0,false);
        refreshDecorations();
      } else if (dimensionsChanged || preserveChat!==true) {
        chatContentPending=false;
        lastPaint=NaN;
        render(lastTime);
      } else refreshDecorations();
    }

    function bulletSize(event) {
      const factor = Math.min(1.08, Math.max(.70, (event.fontSize || 25) / 25));
      return Math.max(Math.round(12*options.fontScale),Math.floor((laneHeight-3*options.fontScale)*factor));
    }

    function bulletFont(size) {
      return 'bold ' + size + 'px '+chatFamily;
    }

    function bulletText(text) {
      return String(text || '').replace(/[\r\n]+/g,' ').slice(0,256);
    }

    function emoteRuns(text,event) {
      const runs=window.ReplayEmotes && window.ReplayEmotes.runs(text,event);
      return runs && runs.some(run=>run && run.image && run.image.naturalWidth>0 && run.image.naturalHeight>0) ? runs : null;
    }

    function emoteParts(runs,size) {
      return runs.map(run=>{
        if (typeof run==='string') return {text:run,width:ctx.measureText(run).width};
        const image=run.image, height=1.08*size;
        return {image,width:height*image.naturalWidth/image.naturalHeight,height};
      });
    }

    function seekLookback() {
      if (!Number.isFinite(widestEmote)) {
        widestEmote=0;
        const service=window.ReplayEmotes;
        if (service && (!service.hasImages || service.hasImages())) {
          for (const event of chats) {
            if (event.mode==='top' || event.mode==='bottom') continue;
            const runs=emoteRuns(bulletText(event.text),event);
            if (!runs) continue;
            const size=bulletSize(event);
            ctx.font=bulletFont(size);
            const extent=emoteParts(runs,size).reduce((sum,part)=>sum+part.width,0);
            widestEmote=Math.max(widestEmote,extent);
          }
        }
      }
      return 2*((width+Math.max(1.6*width,widestEmote)+8)/speed+4);
    }

    function schedule(event) {
      const mode = event.mode || 'scroll';
      const fixed = mode === 'top' || mode === 'bottom';
      let row = mode === 'bottom' ? laneCount - 1 : 0;
      const step = mode === 'bottom' ? -1 : 1;
      while (row >= 0 && row < laneCount) {
        const prior = lanes[row];
        if (!prior || event.time >= prior.end ||
            (!fixed && prior.mode === mode && event.time >= prior.next)) break;
        row += step;
      }
      if (row < 0 || row >= laneCount) return;

      // Resolve the text and emote widths once when this message enters its track.
      const translated = translation(event);
      const text = bulletText(translated || ReplayTraditional.display(event.text));
      if (!text) return;
      const size=bulletSize(event), font=bulletFont(size);
      ctx.font = font;
      ctx.textBaseline='top';
      const runs=emoteRuns(text,event);
      const parts=runs ? emoteParts(runs,size) : null;
      const metrics=ctx.measureText(text);
      // The text limit must not crop an image or the trailing text of mixed content.
      const textWidth=Math.max(1,parts ? parts.reduce((sum,part)=>sum+part.width,0) :
        Math.min(metrics.width,fixed ? width*.97 : width*1.6));
      const end = event.time + (fixed ? 4 : (width + textWidth + 8) / speed);
      const bullet = {time:event.time, end, next:event.time + (textWidth + 12) / (speed * options.density),
        mode, row, font, size, color:hex(event.color, '#ffffff'), text, textWidth, parts, original:event.text};
      lanes[row] = bullet;
      const y=4+row*laneHeight, fringe=options.outline*.325+1;
      bullet.inkTop=y-fringe-(parts || !Number.isFinite(metrics.actualBoundingBoxAscent)
        ? size*.5 : metrics.actualBoundingBoxAscent);
      bullet.inkBottom=y+fringe+(parts || !Number.isFinite(metrics.actualBoundingBoxDescent)
        ? size*1.6 : metrics.actualBoundingBoxDescent);
      onScreen.push(bullet);
      planDirty=true;
    }

    function drawBullet(target,b,x,y) {
      target.font = b.font; target.fillStyle = b.color;
      if (b.parts) {
        target.save(); target.beginPath(); target.rect(x-2,y-2,b.textWidth+4,laneHeight+4); target.clip();
        for (const part of b.parts) {
          if (part.image) target.drawImage(part.image,x,y+(b.size-part.height)/2,part.width,part.height);
          else {
            if (options.outline > 0) target.strokeText(part.text,x,y);
            target.fillText(part.text,x,y);
          }
          x += part.width;
        }
        target.restore();
      } else {
        if (options.outline > 0) target.strokeText(b.text,x,y,b.textWidth);
        target.fillText(b.text,x,y,b.textWidth);
      }
    }

    function setBulletContext(target) {
      target.textBaseline = 'top'; target.lineJoin = 'round';
      if (options.outline > 0) target.lineWidth = options.outline * .65;
      target.strokeStyle = 'rgba(0,0,0,.90)';
    }

    function makeBulletSprite(b) {
      const ratio = Math.min(window.devicePixelRatio || 1, 2);
      const pad = Math.ceil(Math.max(3,options.outline*.65));
      const drawWidth=Math.ceil((b.textWidth+pad*2)*ratio), h=Math.ceil((Math.max(laneHeight,b.size*1.6)+pad*2)*ratio);
      const w=b.parts ? Math.min(4096,drawWidth) : drawWidth;
      if (!b.parts) {
        for (let i=idleSprites.length-1;i>=0;i--) {
          const old=idleSprites[i];
          if (old.text!==b.text || old.font!==b.font || old.color!==b.color || old.outline!==options.outline ||
              old.width!==b.textWidth || old.ratio!==ratio || old.image.width!==w || old.image.height!==h) continue;
          idleSprites.splice(i,1); idlePixels-=w*h; spritePixels+=w*h;
          return old;
        }
      }
      const budget=tracks ? 4000000 : 1500000;
      if (spritePixels+w*h>budget) return null;
      while (idleSprites.length && spritePixels+idlePixels+w*h>budget) evictSprite();
      const image = document.createElement('canvas');
      image.width=w;image.height=h;
      // Static glyph bitmaps share a composited parent. A private GPU surface
      // for every short message would consume texture memory without saving draws.
      const target=image.getContext('2d',{willReadFrequently:true});
      if (!target) return null;
      target.setTransform(ratio*w/drawWidth,0,0,ratio,0,0);
      setBulletContext(target);
      drawBullet(target,b,pad,pad);
      spritePixels+=w*h;
      return {image,pad,w:drawWidth/ratio,h:h/ratio,text:b.parts ? null : b.text,font:b.font,color:b.color,
        outline:options.outline,width:b.textWidth,ratio};
    }

    function evictSprite() {
      const image=idleSprites.shift().image;
      idlePixels-=image.width*image.height;
      image.width=0;
    }

    function releaseBullet(b) {
      if (tracks) tracks.remove(b);
      if (!b.sprite) return;
      const sprite=b.sprite, pixels=sprite.image.width*sprite.image.height;
      spritePixels-=pixels;
      if (sprite.text!==null && pixels<=300000) {
        idleSprites.push(sprite);idlePixels+=pixels;
        while (idleSprites.length>12 || idlePixels>300000) evictSprite();
      } else sprite.image.width=0;
      b.sprite=null;
    }

    function submitMotion(time,reset) {
      if (!workerTried && motionRate>0 && onScreen.length) {
        workerTried=true;
        if (window.ReplayChatMotion) {
          worker=ReplayChatMotion.start(motion,function (revision) {
            if (!worker || revision<visibleRevision) return;
            workerVisible=true;
            motion.hidden=false;
            canvas.style.visibility='hidden';
            if (clearCanvas) ctx.clearRect(0,0,width,height);
            clearCanvas=false;
          },disableWorker);
        }
      }
      if (!worker) return false;
      const now=performance.now(), changed=planDirty || reset;
      const temporaryHold=!motionRate && !chatPaused;
      if (!changed && sentRate===motionRate && sentHold===temporaryHold && now-sentAt<90) return workerVisible;
      const m={time,rate:motionRate,temporaryHold,stamp:performance.timeOrigin+now,reset};
      const transfers=[];
      if (changed) {
        const ratio=Math.min(window.devicePixelRatio || 1,2);
        m.geometry={width,height,ratio,laneHeight,speed,outline:options.outline};
        m.revision=++sceneRevision; m.order=[]; m.added=[];
        for (const b of onScreen) {
          if (b.workerId===undefined) {
            b.workerId=++nextGlyph;
            const pad=Math.ceil(Math.max(3,options.outline*.65));
            const item={id:b.workerId,time:b.time,end:b.end,mode:b.mode,row:b.row,font:b.font,size:b.size,
              color:b.color,text:b.text,textWidth:b.textWidth,pad};
            // Document font faces are unavailable inside a Worker. Transfer the
            // prepared glyph just as we already do for messages with pictures.
            if (b.parts || (window.ReplayFonts && ReplayFonts.customChat())) {
              item.drawWidth=Math.ceil((b.textWidth+2*pad)*ratio);
              const rasterWidth=Math.min(4096,item.drawWidth);
              const image=new OffscreenCanvas(rasterWidth,
                Math.ceil((Math.max(laneHeight,b.size*1.6)+2*pad)*ratio));
              const target=image.getContext('2d');
              target.setTransform(ratio*rasterWidth/item.drawWidth,0,0,ratio,0,0);
              setBulletContext(target);
              drawBullet(target,b,pad,pad);
              item.image=image.transferToImageBitmap();
              transfers.push(item.image);
            }
            m.added.push(item);
          }
          m.order.push(b.workerId);
        }
        planDirty=false;
      }
      worker.postMessage(m,transfers);
      sentRate=motionRate;sentHold=temporaryHold;sentAt=now;
      return workerVisible;
    }

    function disableWorker() {
      if (worker) worker.terminate();
      worker=null; workerVisible=false;
      motion.hidden=true;
      canvas.style.visibility='';
      fixedOnly=false;
      // Retain the live objects and their lanes on an older/failing WebView.
      if (width && height) paintChat(lastTime-options.chatOffset,0,false);
    }

    function disableTracks() {
      tracks.close();
      tracks=null;
      planDirty=true;
    }

    function paintChat(time,expectedAdvance,fast) {
      if((!options.chat || !chats.length) && !clearCanvas && !onScreen.length && !(worker && planDirty))return;
      const previousChatTime = lastPaint - options.chatOffset;
      const reset = !Number.isFinite(lastPaint) || time < previousChatTime ||
          time - previousChatTime > Math.max(.8,expectedAdvance || 0);
      const now=performance.now();
      const clockChanged=display && display.observe(time,now,motionRate,reset,!motionRate && !chatPaused);
      if (tracks && (clockChanged || reset || !trackClockReady)) {
        try {
          tracks.updateClock(display.read(now),now,display.velocity());
          trackClockReady=true;
        } catch (unavailable) { disableTracks(); }
      }
      // Existing flights need no JS work between admission and expiry.
      if (tracks && !reset && !planDirty && time<nextTrackChange) return;
      if (reset) {
        onScreen.forEach(releaseBullet);
        onScreen = []; lanes = []; spritePixels = 0; planDirty=true;
        // Include an extra travel window to repopulate track occupancy after a seek.
        chatCursor = upperBound(chats,time-seekLookback(),'time');
      }
      if (options.chat) {
        while (chatCursor < chats.length && chats[chatCursor].time <= time) schedule(chats[chatCursor++]);
        nextTrackChange=chatCursor<chats.length ? chats[chatCursor].time : Infinity;
        let live=0;
        for (const bullet of onScreen) {
          if (bullet.end>time) {
            onScreen[live++]=bullet;
            nextTrackChange=Math.min(nextTrackChange,bullet.end);
          }
          else releaseBullet(bullet);
        }
        if (onScreen.length!==live) planDirty=true;
        onScreen.length=live;
      } else {
        onScreen.forEach(releaseBullet);
        onScreen = []; planDirty=true;
      }
      if (tracks) {
        try {
          if (planDirty || reset) {
            const g={width,speed,laneHeight,ratio:Math.min(window.devicePixelRatio || 1,2)};
            for (const b of onScreen) {
              if (b.track) continue;
              b.sprite=b.sprite || makeBulletSprite(b);
              if (!b.sprite) throw Error('Glyph surface budget reached');
              tracks.add(b,g,b.sprite);
            }
            planDirty=false;
          }
          return;
        } catch (unavailable) {
          disableTracks();
        }
      }
      try {
        if (submitMotion(time,reset)) return;
      } catch (unavailable) {
        disableWorker();
        return;
      }
      const displayTime=display ? display.read(now) : time;
      let stationary=true, sameFixed=fixedOnly && !reset, count=0;
      for (const b of onScreen) {
        count++;
        if (b.mode==='scroll' || b.mode==='reverse') stationary=false;
        if (b.fixedEpoch!==fixedEpoch) sameFixed=false;
      }
      if (stationary && sameFixed && fixedCount===count) return;
      fixedOnly=stationary; fixedCount=count; fixedEpoch++;
      if (clearCanvas) ctx.clearRect(0, 0, width, height);
      clearCanvas=count>0;
      if (!count) return;
      const edge=Math.max(4,options.outline);
      setBulletContext(ctx);
      for (const b of onScreen) {
        if (stationary) b.fixedEpoch=fixedEpoch;
        const offset = (displayTime - b.time) * speed;
        let x = (width - b.textWidth) / 2;
        if (b.mode === 'reverse') x = -b.textWidth - 2 + offset;
        if (b.mode === 'scroll') x = width + 2 - offset;
        if (x>width+edge || x+b.textWidth<-edge) continue;
        const y = 4 + b.row * laneHeight;
        if (b.sprite===undefined) b.sprite=makeBulletSprite(b);
        const sprite=b.sprite;
        if (sprite) ctx.drawImage(sprite.image,x-sprite.pad,y-sprite.pad,sprite.w,sprite.h);
        else drawBullet(ctx,b,x,y);
      }
    }

    function makeSc(span) {
      const event = span.event;
      const card = node('div', 'br-sc', scs);
      const head = node('div', 'br-sc-head', card);
      const tiers = [
        [2000, '#fff1f0', '#ab3b2e'], [1000, '#fff0f0', '#e54d4d'],
        [500, '#fff8e6', '#e5a500'], [100, '#fff0fa', '#e33fff'],
        [50, '#e3f2ff', '#427dde'], [0, '#edf5ff', '#2a60b2']
      ];
      const tier = tiers.find(t => event.price >= t[0]) || tiers[5];
      const header = hex(event.backgroundColor, tier[1]);
      const body = hex(event.backgroundBottomColor, tier[2]);
      head.style.backgroundColor = header;
      const headInk = lightOrDark(header);
      head.style.color = headInk;
      const user = node('span','br-user',head);
      user.textContent = ReplayTraditional.display(event.user) || ReplayEventActions.fieldText('观众');
      user.dataset.userContent = '';
      user.style.color = contrastInk(hex(event.nameColor,headInk),header);
      const uid = event.uid ? node('span','br-uid',head) : null;
      if (uid) uid.textContent = 'UID ' + event.uid;
      const price = node('b','br-price',head);
      price.textContent = '¥' + (event.price || 0);
      price.style.color = contrastInk(hex(event.backgroundPriceColor,headInk),header);
      const bar = node('div','br-bar',card);
      const content = node('div','br-sc-body',card);
      content.style.backgroundColor = body;
      content.style.color = contrastInk(hex(event.messageFontColor,lightOrDark(body)),body);
      const message = node('div','br-message',content);
      const messageText = node('div','br-message-text',message);
      card.style.backgroundColor = body;
      bar.style.backgroundColor = header;
      return {event, element:card, since:span.start, prior:span.prior, total:span.total,
        head, price, user, uid, message, messageText, bar, offset:-1};
    }

    function sizeUid(card,font,scale) {
      if (!card.uid) return;
      const head = card.head.getBoundingClientRect().width;
      const price = card.price.getBoundingClientRect().width;
      const room = Math.max(1,(head-price)/scale-font*1.25);
      const desired = font*.94*.79;
      measure.font = 'bold '+desired+'px '+globalFamily;
      const uidWidth = measure.measureText(card.uid.textContent).width;
      const reserve = Math.min(room*.26, font*3, card.user.scrollWidth);
      card.uid.style.fontSize = desired*Math.min(1,(room-reserve)/Math.max(1,uidWidth))+'px';
    }

    function makeToast(event) {
      const guard = event.type === 'guard';
      ReplayEventActions.autoGift(event);
      const toast = node('div', guard ? 'br-toast br-guard' : 'br-toast', toasts);
      const badge = node('span','br-icon',toast);
      badge.dataset.userContent = '';
      badge.textContent = ReplayEventActions.fieldText(guard ? '上舰' : '🎁 礼物');
      if (guard) {
        const tone = ['#85bbf7', '#f2c775', '#c7a7ff', '#85bbf7'][event.level] || '#85bbf7';
        badge.style.color = tone; toast.style.borderColor = tone;
      }
      const line = node('span','br-toast-line',toast);
      line.dataset.userContent = '';
      line.textContent = ReplayEventActions.notice(event);
      notices.push({event, element:toast});
    }

    function layoutScCards(ordered) {
      const count=ordered.length;
      const cardSpace=Math.min(height*(.84-options.scTopInset),
        Math.max(height*.40,captionTop-height*(options.scTopInset+.015)));
      const displayFont=Math.min(cardFont,Math.max(1,(cardSpace/count-1)/3.25));
      // WebView can clamp small CSS font sizes. Measure and lay out at a stable
      // size, then scale the SC stack and body to the sizes the player chose.
      const font=Math.max(13,displayFont), scale=displayFont/font;
      const displayWidth=Math.min(width*.62,Math.max(width*.36,displayFont*16));
      scs.style.fontSize=font+'px';
      scs.style.width=(displayWidth/scale)+'px';
      scs.style.transform=scale===1 ? '' : 'scale('+scale+')';
      const stack=ordered.map(makeSc);
      const room=Math.max(1,(stack[0].message.getBoundingClientRect().width-.5)/scale);
      const available=Math.max(0,(cardSpace-scs.getBoundingClientRect().height-count*.25)/scale);
      const base=Math.min(font*scLineHeight,available/count);
      const maxBudget=available-base*(count-1);
      let spare=Math.max(0,available-base*count);
      const messages=stack.map(card=>{
        sizeUid(card,font,scale);
        const layout=scMessageLayout(translation(card.event) || ReplayTraditional.display(card.event.text),room,font,measureBody,scInkLeading);
        return {card,layout,budget:base,desired:layout.desired(maxBudget,1),
          minimum:layout.desired(maxBudget,minScTextScale)};
      });
      const staticCards=[], scrollingCards=[];
      // Reserve the height needed to finish as many messages as possible.
      messages.sort((a,b)=>a.minimum-b.minimum || a.desired-b.desired).forEach(entry=>{
        const additional=Math.max(0,entry.minimum-base);
        if (additional>spare+.001) {
          scrollingCards.push(entry);
          return;
        }
        entry.budget+=additional;
        staticCards.push(entry);
        spare=Math.max(0,spare-additional);
      });
      function shareHeight(group) {
        group.forEach((entry,index)=>{
          const budget=Math.min(entry.desired,entry.budget+spare/(group.length-index));
          entry.fit=entry.layout.fit(budget);
          spare=Math.max(0,spare+entry.budget-entry.fit.height);
        });
      }
      shareHeight(staticCards.sort((a,b)=>a.desired-b.desired));
      // A late card can leave fractional-line height the earlier cards can use.
      staticCards.sort((a,b)=>a.fit.scale-b.fit.scale).forEach(entry=>{
        if (entry.fit.scale===1 || spare<=.001) return;
        const larger=entry.layout.fit(entry.fit.height+spare);
        if (larger.scale>entry.fit.scale) {
          spare=Math.max(0,spare+entry.fit.height-larger.height);
          entry.fit=larger;
        }
      });
      shareHeight(scrollingCards);
      messages.forEach(({card,fit})=>{
        card.paragraph=fit.paragraph;card.last=fit.last;card.rows=fit.rows;
        card.message.style.height=fit.height+'px';
        // Static descenders can use the card's padding when the line gap is compact.
        card.message.style.overflow=fit.fits ? 'visible' : '';
        card.messageText.style.lineHeight=fit.leading;
        card.messageText.style.transform=fit.scale===1 ? '' : 'scale('+fit.scale+')';
      });
      return stack;
    }

    function paintCards(time) {
      const activeSc = options.sc ? scAt(time) : empty;
      const gifts = options.gift ? giftsAt(time) : empty;
      const guards = options.guard ? guardsAt(time) : empty;
      if (activeSc!==shownSc) {
        shownSc=activeSc;
        scs.textContent = '';
        const ordered = activeSc.slice().sort((a,b) => b.event.price-a.event.price ||
          a.event.time-b.event.time || a.event.id-b.event.id);
        cards = ordered.length ? layoutScCards(ordered) : [];
      }
      if (gifts!==shownGifts || guards!==shownGuards) {
        shownGifts=gifts;shownGuards=guards;
        notices=[]; toasts.textContent='';
        const chosen = guards.length ? [guards[guards.length - 1]] : [];
        if ((!chosen.length || height >= 160) && gifts.length) chosen.push(gifts[gifts.length-1]);
        chosen.forEach(makeToast);
      }
      animateCards(cards,time);
      animateCards(notices,time);
    }

    function animateCards(items,time) {
      for (const item of items) {
        const age = time - (item.since == null ? item.event.time : item.since);
        const entrance = Math.max(0, 1 - age / .24);
        if (entrance || item.transform) {
          const axis = item.since > item.event.time ? 'Y' : 'X';
          const sign = axis==='Y' || (item.bar ? options.scLeft : !options.scLeft) ? -1 : 1;
          const transform=entrance ? 'translate'+axis+'('+(sign*12*entrance*entrance).toFixed(2)+'px)' : '';
          if (item.transform!==transform) item.element.style.transform=item.transform=transform;
        }
        const end = item.event.scEnd || item.event.time + duration(item.event);
        const remaining = end-time;
        const opacity=Math.round(1000*Math.min(1,.55+age*3,.30+remaining*5))/1000;
        if (item.opacity!==opacity) {
          item.opacity=opacity;
          item.element.style.opacity=String(opacity);
        }
        if (item.bar) {
          const fraction=Math.round(1000*Math.max(0,remaining/(end-item.event.time)))/1000;
          if (item.fraction!==fraction) {
            item.fraction=fraction;
            item.bar.style.transform='scaleX('+fraction+')';
          }
          const offset=item.paragraph.scrollStart(scTextOffset(item.prior+age,item.total,item.last));
          if (offset!==item.offset) {
            item.offset=offset;
            item.messageText.textContent=item.paragraph.read(offset,item.rows).lines.join('\n');
          }
        }
      }
    }

    function paintCaptions(time) {
      const active = options.subtitles ? captionsAt(time) : null;
      if (active === shownCaptions) return;
      shownCaptions = active;
      caption.textContent = '';
      if (active && active.length) {
        const line = node('span','',caption);
        line.textContent = active.map(cue => cue.text).join('\n');
        line.style.backgroundColor = 'rgba(0,0,0,' + options.subtitleBackground + ')';
      }
      placeCaption();
    }

    function placeCaption() {
      const w = caption.offsetWidth, h = caption.offsetHeight;
      const x = Math.max(width*.02,Math.min(width*.98-w,width*options.subtitleX-w/2));
      const y = Math.max(height*.02,Math.min(height*.98-h-controlInset,height*options.subtitleY-h));
      caption.style.left = x + 'px'; caption.style.top = y + 'px';
      const lowCaption = caption.firstChild && options.subtitleY >= .82;
      const available = lowCaption ? y : Infinity;
      if (available !== captionTop) {captionTop=available;shownSc=null;}
    }

    function translation(event) {
      const service=window.ReplayTranslate;
      if (!service || !service.automatic() || document.hidden || ReplayTraditional.active()) return '';
      service.auto(event.text);
      return service.get(event.text);
    }
    document.addEventListener('replay-interaction-language-changed',()=>{
      shownGifts=shownGuards=shownSc=null;
      paintCards(lastTime-options.chatOffset);
    });
    let translationFrame=0, translatedChat=false, translatedCard=false, translatedNotice=false;
    if (window.ReplayTranslate) ReplayTranslate.subscribe((text) => {
      translatedChat=translatedChat || (!text ? onScreen.length>0 : onScreen.some(b=>b.original===text));
      translatedCard=translatedCard || (!text ? cards.length>0 : cards.some(c=>c.event.text===text));
      translatedNotice=translatedNotice || notices.some(n=>!text || n.event.text===text);
      if (translationFrame || (!translatedChat && !translatedCard && !translatedNotice)) return;
      translationFrame=requestAnimationFrame(()=>{
        translationFrame=0;
        const refreshBullets=translatedChat, refreshCards=translatedCard || translatedNotice;
        if (translatedNotice) shownGifts=shownGuards=null;
        translatedChat=translatedCard=translatedNotice=false;
        if (refreshBullets) refreshChat();
        if (refreshCards) {shownSc=null;paintCards(lastTime-options.chatOffset);}
      });
    });

    function render(time,expectedAdvance,fast,rate,paused,discontinuity) {
      if (discontinuity) lastPaint=NaN;
      const previousPaused=chatPaused;
      if (typeof paused==='boolean') chatPaused=paused;
      else if (rate!==undefined) chatPaused=rate===0;
      if (chatPaused && chatContentPending) {
        chatContentPending=false;
        lastPaint=NaN;
      }
      lastTime = Number.isFinite(time) ? Math.max(0, time) : 0;
      const now=performance.now();
      const nextRate=rate===undefined ? motionRate : rate;
      const rateChanged=motionRate!==nextRate;
      motionRate=nextRate;
      if (motionRate>0) lastRunningRate=motionRate;
      // A stale sample can accompany the waiting event itself. Keep the lane
      // scheduler monotonic too; real seeks clear lastPaint above.
      if (!chatPaused && lastTime<lastPaint && lastPaint-lastTime<.22*lastRunningRate) lastTime=lastPaint;
      const advanced=lastTime!==lastPaint;
      if (!width || !height || (!advanced && !rateChanged && !motionRate && chatPaused===previousPaused)) return;
      const elapsed=lastTimelineWall ? Math.max(0,now-lastTimelineWall)/1000 : 0;
      lastTimelineWall=now;
      paintChat(lastTime-options.chatOffset,Math.max(expectedAdvance || 0,Math.min(4,elapsed*motionRate+.25)),fast);
      if (advanced || rateChanged) {
        paintCaptions(lastTime-options.subtitleOffset);
        paintCards(lastTime-options.chatOffset);
      }
      lastPaint = lastTime;
    }

    function setData(events, cues) {
      widestEmote=NaN;
      planDirty=true; visibleRevision=sceneRevision+1;
      onScreen.forEach(releaseBullet);
      onScreen=[]; lanes=[];
      while (idleSprites.length) evictSprite();
      const all = events || [];
      chats = all.filter(e => e.type === 'chat');
      const until = e => e.time + duration(e);
      const superChats = all.filter(e => e.type === 'sc');
      if (superChats.some(e => !Array.isArray(e.scWindows))) window.BilirecFiles.scheduleSc(superChats);
      const spans = [];
      superChats.forEach(e => {
        const total=e.scWindows.reduce((n,p)=>n+p[1]-p[0],0);
        let prior=0;
        e.scWindows.forEach(([start,end])=>{
          spans.push({event:e,start,end,prior,total}); prior+=end-start;
        });
      });
      spans.sort((a,b) => a.start-b.start);
      const gifts=all.filter(e => e.type === 'gift'), guards=all.filter(e => e.type === 'guard');
      hasSc=spans.length>0;hasGifts=gifts.length>0;hasGuards=guards.length>0;
      shownGifts=shownGuards=null;
      scAt = intervals(spans, 'start', s => s.end);
      giftsAt = intervals(gifts, 'time', until);
      guardsAt = intervals(guards, 'time', until);
      shownSc = null;
      lastPaint=NaN;
      chatContentPending=false;
      setCaptions(cues);
    }

    function setCaptions(cues) {
      hasCaptions=!!(cues && cues.length);
      captionsAt = intervals(cues || [], 'start', c => c.end);
      shownCaptions = undefined;
      if (Number.isFinite(lastPaint)) refreshDecorations();
      else render(lastTime);
    }

    function refreshDecorations() {
      if (!width || !height) return;
      paintCaptions(lastTime-options.subtitleOffset);
      paintCards(lastTime-options.chatOffset);
    }

    function refreshChat() {
      widestEmote=NaN;
      if (!onScreen.length) return;
      chatContentPending=true;
      if (chatPaused) render(lastTime);
    }

    function setOptions(values) {
      if ('chatOnTop' in values || 'chatLayer' in values || 'noticeBottomInset' in values) {
        values=Object.assign({},values);
        if ('chatOnTop' in values || 'chatLayer' in values) values.chatLayer=chatLayer(values);
        delete values.chatOnTop;
        if ('noticeBottomInset' in values) values.noticeBottomInset=noticeBottom(values.noticeBottomInset);
      }
      const changed = Object.keys(values).filter(k => values[k] !== options[k]);
      if (!changed.length) return;
      Object.assign(options, values);
      if (changed.includes('fontScale')) widestEmote=NaN;
      if (changed.includes('chatLayer')) stage.dataset.chatLayer=options.chatLayer;
      if (changed.includes('opacity')) chatLayers.style.opacity=String(options.opacity);
      if (changed.every(k => k==='chatLayer' || k==='opacity' || k==='subtitleX' || k==='subtitleY')) {
        if (changed.includes('subtitleX') || changed.includes('subtitleY')) {
          placeCaption();paintCards(lastTime-options.chatOffset);
        }
        return;
      }
      const affectsChat=changed.some(k=>['chat','fontScale','speed','area','density','outline','chatOffset'].includes(k));
      resize(true,!affectsChat);
    }

    if (window.ResizeObserver) new ResizeObserver(resize).observe(host);
    window.addEventListener('replayfontchange',function(){
      const nextChat=family('chat'), nextGlobal=family('global'), nextSubtitle=family('subtitle');
      const chatChanged=nextChat!==chatFamily;
      if (!chatChanged && nextGlobal===globalFamily && nextSubtitle===subtitleFamily) return;
      globalFamily=nextGlobal;chatFamily=nextChat;subtitleFamily=nextSubtitle;
      stage.style.fontFamily=globalFamily;caption.style.fontFamily=subtitleFamily;
      if (chatChanged) widestEmote=NaN;
      resize(true,!chatChanged);
    });
    resize();
    function positionCaption(x,y) {
      options.subtitleX = x; options.subtitleY = y;
      placeCaption();
    }
    function setControlInset(pixels) {
      if (controlInset !== pixels) {
        controlInset=pixels;
        placeCaption();
        if (shownSc===null && hasSc) paintCards(lastTime-options.chatOffset);
      }
    }
    function hasVisibleData() {
      return (options.chat && chats.length) || (options.sc && hasSc) || (options.gift && hasGifts) ||
        (options.guard && hasGuards) || (options.subtitles && hasCaptions);
    }
    return {setData, setCaptions, setOptions, render, resize, refreshChat, positionCaption, setControlInset,
      hasVisibleData, separateDrawing:()=>!!tracks || workerVisible};
  };
})();
