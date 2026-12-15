/* One media-to-display mapping is shared by all active chat messages. */
(function () {
  'use strict';

  function displayClock() {
    let anchor=0, wall=0, rate=0, slope=0, initialized=false;
    let latest=0, sampledAt=0, repeatedSince=NaN, repeats=0, held=false, temporary=false;
    let adjustment=0, candidate=0, evidenceSince=NaN;
    function read(now) {
      return anchor+Math.max(0,now-wall)*slope/1000;
    }
    function map(position,now,velocity) {
      anchor=position;wall=now;slope=velocity;
      return true;
    }
    function clearEvidence(media,now) {
      adjustment=0;repeatedSince=evidenceSince=NaN;repeats=0;latest=media;sampledAt=now;
    }
    function observe(media,now,nextRate,reset,temporaryHold) {
      if (!initialized || reset) {
        initialized=true;rate=nextRate;held=false;temporary=!rate && !!temporaryHold;
        clearEvidence(media,now);
        return map(media,now,rate);
      }
      const projected=read(now);
      if (!nextRate) {
        // A waiting video can report an old sample. Freeze the displayed pose
        // through buffering; a real pause or seek still lands on its exact frame.
        const pose=temporaryHold ? projected : media;
        const changed=slope!==0 || pose!==anchor;
        rate=0;temporary=!!temporaryHold;held=false;
        return changed && map(pose,now,0);
      }
      if (rate!==nextRate) {
        const preserve=temporary || rate>0;
        held=(temporary || held) && media<projected;
        rate=nextRate;temporary=false;
        clearEvidence(media,now);
        return map(preserve ? projected : media,now,held ? 0 : rate);
      }
      if (media>latest+.0005) {
        latest=media;repeats=0;repeatedSince=NaN;
      } else if (now>sampledAt) {
        if (!repeats) repeatedSince=now;
        repeats++;
      }
      sampledAt=now;
      if (held) {
        // A delayed playback event must not drag messages backwards. Let the
        // media catch the held pose, then restart all lanes at their normal speed.
        if (media<anchor) return false;
        held=false;evidenceSince=NaN;
        return map(anchor,now,rate);
      }
      // Only fresh, unchanged media samples establish a stall. Silence from
      // a busy page does not stop animations already running on the compositor.
      if (repeats>=3 && now-repeatedSince>=360) {
        held=true;adjustment=0;evidenceSince=NaN;
        return map(projected,now,0);
      }

      // Compare in wall seconds so a short quantization plateau at 4x gets
      // the same tolerance as at 1x. A persistent phase error changes the
      // shared slope once; ordinary sample jitter never retimes each message.
      const error=(media-projected)/rate;
      let wanted=adjustment;
      if (adjustment) {
        if (error*adjustment<=.035) wanted=0;
      } else if (Math.abs(error)>.14) wanted=Math.sign(error);
      if (wanted===adjustment) {evidenceSince=NaN;return false;}
      if (wanted!==candidate || !Number.isFinite(evidenceSince)) {
        candidate=wanted;evidenceSince=now;
        return false;
      }
      if (now-evidenceSince<(adjustment ? 180 : 650)) return false;
      adjustment=wanted;evidenceSince=NaN;
      return map(projected,now,rate*(1+.06*adjustment));
    }
    return {read,observe,velocity:()=>slope};
  }

  // The worker owns one viewport-sized surface. A live glyph stays in one
  // lane and uses the same pixels throughout forward and reverse motion.
  function workerMain(makeClock) {
    'use strict';
    const clock=makeClock(), glyphs=new Map(), textImages=new Map();
    let pixels=0;
    let surface, context, scene=[], geometry, rate=0, frame=0;
    let revision=0, reported=-1, lastPosition=NaN, lastDrawAt=-Infinity, moving=false;

    function paintText(c,b,g,x,y) {
      c.font=b.font; c.textBaseline='top'; c.lineJoin='round';
      if (g.outline>0) {
        c.lineWidth=g.outline*.65; c.strokeStyle='rgba(0,0,0,.90)';
        c.strokeText(b.text,x,y,b.textWidth);
      }
      c.fillStyle=b.color;
      c.fillText(b.text,x,y,b.textWidth);
    }

    function prepareGlyph(b,g) {
      if (b.image) return;
      const key=JSON.stringify([b.text,b.font,b.color,b.textWidth,b.pad,g.laneHeight,g.outline,g.ratio]);
      const cached=textImages.get(key);
      if (cached) {
        b.key=key; b.image=cached.image; cached.users++;
        return;
      }
      const w=Math.ceil((b.textWidth+2*b.pad)*g.ratio);
      const h=Math.ceil((Math.max(g.laneHeight,b.size*1.6)+2*b.pad)*g.ratio);
      if (pixels+w*h>4000000) return;
      const image=new OffscreenCanvas(Math.max(1,w),Math.max(1,h));
      const c=image.getContext('2d');
      c.setTransform(g.ratio,0,0,g.ratio,0,0);
      paintText(c,b,g,b.pad,b.pad);
      b.image=image.transferToImageBitmap(); b.key=key;
      textImages.set(key,{image:b.image,users:1});
      pixels+=w*h;
    }

    function releaseGlyph(b) {
      if (!b.image) return;
      if (b.key) {
        if (--textImages.get(b.key).users) return;
        textImages.delete(b.key);
        pixels-=b.image.width*b.image.height;
      }
      b.image.close();
    }

    function install(message) {
      geometry=message.geometry;
      const live=new Set(message.order);
      for (const [id,b] of glyphs) {
        if (!live.has(id)) {releaseGlyph(b);glyphs.delete(id);}
      }
      for (const b of message.added) {
        prepareGlyph(b,geometry);
        glyphs.set(b.id,b);
      }
      scene=message.order.map(id=>glyphs.get(id));
      moving=scene.some(b=>b.mode==='scroll' || b.mode==='reverse');
      revision=message.revision;
      lastPosition=NaN;
    }

    function paint(now) {
      const t=clock.read(now);
      if (t===lastPosition) return false;
      const {width,height,speed,laneHeight,ratio}=geometry;
      const w=Math.round(width*ratio),h=Math.round(height*ratio);
      if (surface.width!==w) surface.width=w;
      if (surface.height!==h) surface.height=h;
      context.clearRect(0,0,surface.width,surface.height);
      for (const b of scene) {
        if (t<b.time || t>=b.end) continue;
        const advance=(t-b.time)*speed;
        let x=(width-b.textWidth)/2;
        if (b.mode==='scroll') x=width+2-advance;
        else if (b.mode==='reverse') x=-b.textWidth-2+advance;
        if (x>width+b.pad || x+b.textWidth < -b.pad) continue;
        const y=4+b.row*laneHeight;
        if (b.image) {
          context.drawImage(b.image,(x-b.pad)*ratio,Math.round((y-b.pad)*ratio),b.drawWidth || b.image.width,b.image.height);
        } else {
          context.setTransform(ratio,0,0,ratio,0,0);
          paintText(context,b,geometry,x,Math.round(y*ratio)/ratio);
          context.setTransform(1,0,0,1,0,0);
        }
      }
      lastPosition=t;
      lastDrawAt=now;
      return true;
    }

    function animate(frameTime) {
      frame=0;
      paint(frameTime===undefined ? performance.now() : frameTime);
      if (moving && rate>0) frame=self.requestAnimationFrame(animate);
      if (reported!==revision) {reported=revision; self.postMessage(revision);}
    }

    self.onmessage=function(e) {
      const m=e.data;
      if (m.surface) {
        surface=m.surface; context=surface.getContext('2d');
        if (!context || typeof self.requestAnimationFrame!=='function') throw Error('Worker animation unavailable');
        return;
      }
      // Window and dedicated worker rAF timestamps have different origins.
      const sampleAt=m.stamp-performance.timeOrigin;
      // A queued buffering notice can arrive after a newer worker frame was drawn.
      const wall=m.temporaryHold && !m.reset ? Math.max(sampleAt,lastDrawAt) : sampleAt;
      clock.observe(m.time,wall,m.rate,m.reset,m.temporaryHold);
      rate=clock.velocity();
      if (m.order) install(m);
      // A burst of chat or clock updates must not insert extra poses between
      // display ticks. Pauses and empty scenes can commit their exact pose now.
      if (moving && rate>0) {
        if (!frame) frame=self.requestAnimationFrame(animate);
      } else {
        if (frame) {self.cancelAnimationFrame(frame);frame=0;}
        animate();
      }
    };
  }

  function start(canvas,ready,failed) {
    if (!window.Worker || !window.OffscreenCanvas || !canvas.transferControlToOffscreen ||
        typeof OffscreenCanvas.prototype.transferToImageBitmap!=='function' ||
        !Number.isFinite(performance.timeOrigin)) return null;
    const source='('+workerMain.toString()+')('+displayClock.toString()+');';
    const url=URL.createObjectURL(new Blob([source],{type:'text/javascript'}));
    let worker;
    try {
      worker=new Worker(url);
      worker.onmessage=e=>ready(e.data);
      worker.onerror=()=>failed();
      worker.onmessageerror=()=>failed();
      const surface=canvas.transferControlToOffscreen();
      worker.postMessage({surface},[surface]);
      return worker;
    } catch (unavailable) {
      if (worker) worker.terminate();
      return null;
    } finally {URL.revokeObjectURL(url);}
  }

  window.ReplayChatMotion={displayClock,start};
})();

