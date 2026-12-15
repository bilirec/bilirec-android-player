(function () {
  'use strict';

  window.createNativeVideoFallback = function (video, stage) {
    var bridge = window.PlayerWindow;
    if (!bridge || typeof bridge.nativeVideoOpen !== 'function') return {
      active:function () { return false; },
      seekIntent:function () {return null;},
      decoder:function () { return ''; },
      firstFrame:function () { return true; },
      canStart:function () { return false; },
      canSelect:function () { return false; },
      start:function () { return false; },
      observe:function () { return false; },
      syncBox:function () {},
      replayOpening:function () { return false; }
    };

    var props = {}, nextId = 0, current = null, maxProjection=.35;
    var noFrameFrom = null, noFrameLast = null, seenPicture = false, startedAtOffset = false;
    var events = ('loadstart emptied loadedmetadata loadeddata durationchange canplay canplaythrough '+
      'play playing pause waiting stalled timeupdate seeking seeked ended error progress ratechange resize').split(' ');

    function builtin(name) {
      for (var p = Object.getPrototypeOf(video); p; p = Object.getPrototypeOf(p)) {
        var descriptor = Object.getOwnPropertyDescriptor(p, name);
        if (descriptor) return descriptor;
      }
      return {};
    }

    function resetObservation() {
      noFrameFrom = noFrameLast = null;
      seenPicture = false;
      startedAtOffset = false;
    }

    function showSurface(show) {
      document.body.classList.toggle('nativeVideoSurface', show);
    }

    function clearSeek(session) {
      var job=session && session.seekJob;
      if (!job) return;
      clearTimeout(job.send);
      clearTimeout(job.notice);
      clearTimeout(job.expire);
      session.seekJob=null;
      signal('replaysoftseekclear');
    }
    // This clock runs in the page even if Android stops sending callbacks.
    // Coalesce slider input, but update the displayed position immediately.
    function scheduleSeek(session,time) {
      clearSeek(session);
      var job=session.seekJob={time:time,start:!session.paused,ack:false};
      job.send=setTimeout(function(){
        if(current===session && session.seekJob===job){
          job.send=0;
          bridge.nativeVideoSeek(session.id,time);
        }
      },160);
      job.notice=setTimeout(function(){
        if(current===session && session.seekJob===job)signal('replaysoftseekslow');
      },3000);
      job.expire=setTimeout(function(){
        if(current===session && session.seekJob===job)signal('replaysoftseektimeout');
      },12000);
    }
    function close() {
      clearSeek(current);
      var old = current;
      current = null;
      showSurface(false);
      resetObservation();
      if (old) bridge.nativeVideoClose(old.id);
    }

    function box() {
      if (!current || current.error) return;
      var bounds = stage.getBoundingClientRect(), dpr = window.devicePixelRatio || 1;
      var visible = bounds.width > 0 && bounds.height > 0 &&
        bounds.right > 0 && bounds.bottom > 0 && bounds.left < innerWidth && bounds.top < innerHeight;
      var rect = visible ? [
        Math.round(bounds.left*dpr), Math.round(bounds.top*dpr),
        Math.round(bounds.right*dpr)-Math.round(bounds.left*dpr),
        Math.round(bounds.bottom*dpr)-Math.round(bounds.top*dpr)
      ] : [0,0,0,0];
      var key = String(rect);
      if (key===current.box) return;
      current.box=key;
      bridge.nativeVideoBox(current.id,rect[0],rect[1],rect[2],rect[3]);
    }

    function signal(name) {
      video.dispatchEvent(new Event(name));
    }

    function clock(session) {
      if (session.clockAt===null) return session.currentTime;
      var advance=Math.max(0,Math.min(maxProjection,(performance.now()-session.clockAt)/1000));
      var projected=session.currentTime+advance*session.playbackRate;
      if (session.duration>0) projected=Math.min(session.duration,projected);
      session.clockFloor=Math.max(session.clockFloor,projected);
      return session.clockFloor;
    }

    function dispatch(id, raw) {
      var session = current;
      if (!session || session.id!==id) return;
      var state;
      try { state = typeof raw==='string' ? JSON.parse(raw) : raw; }
      catch (ignored) { return; }
      if (!state || typeof state!=='object') return;
      var type = state.type || state.event;
      if (events.indexOf(type)<0) return;
      var job=session.seekJob;
      if(job && type!=='error'){
        if(job.send)return;
        // Queued callbacks from the previous position cannot complete a new seek.
        if(!job.ack){
          if(type!=='seeking' || !(Math.abs(state.currentTime-job.time)<.25))return;
          job.ack=true;
        }
        if(type==='ended' || (!state.seeking && state.firstFrame &&
            ((type==='seeked' && state.paused) || (type==='timeupdate' && state.playing &&
              state.currentTime>job.time+.06))))clearSeek(session);
      }
      session.skipped=state.skipped;
      if(state.videoCodec)session.codec=state.videoCodec;
      var decoderChanged=state.decoder==='software' && session.decoder!=='software';
      if (decoderChanged) {
        session.decoder='software';
        session.firstFrame=false;
        showSurface(false);
      }
      ['currentTime','duration','videoWidth','videoHeight','readyState','bufferedEnd'].forEach(function (name) {
        if (typeof state[name]==='number' && isFinite(state[name]) && state[name]>=0) session[name]=state[name];
      });
      ['seeking','paused','ended'].forEach(function (name) {
        if (typeof state[name]==='boolean') session[name]=state[name];
      });
      if (type==='ratechange' && typeof state.rate==='number' && isFinite(state.rate) && state.rate>0)
        session.playbackRate=state.rate;
      if (state.firstFrame || type==='loadeddata') {
        session.firstFrame=true;
        showSurface(true);
      }
      if (type==='error') {
        session.error={code:Number(state.error)||3,reason:state.errorReason||''};
        session.paused=true;
        showSurface(false);
      }
      var advances=state.playing===true && !session.paused && !session.seeking &&
        !session.ended && !session.error && type!=='waiting';
      var drift=maxProjection*session.playbackRate+.06;
      if (!advances || session.clockAt===null || session.clockFloor-session.currentTime>drift)
        session.clockFloor=session.currentTime;
      session.clockAt=advances ? performance.now() : null;
      box();
      if (decoderChanged) signal('replaydecoderchange');
      signal(type);
    }
    window.replayNativeVideoState = dispatch;

    var buffered = {
      get length() { return current && current.bufferedEnd>0 ? 1 : 0; },
      start:function () { return 0; },
      end:function () { return current ? current.bufferedEnd : 0; }
    };
    ['currentSrc','currentTime','duration','videoWidth','videoHeight','readyState',
     'paused','seeking','ended','error','buffered','playbackRate','muted','src'].forEach(function (name) {
      var descriptor = builtin(name);
      var property = { configurable:true, get:function () {
        if (!current) return descriptor.get.call(video);
        if (name==='src' || name==='currentSrc') return current.url;
        if (name==='currentTime') return clock(current);
        if (name==='buffered') return buffered;
        return current[name];
      }};
      if (descriptor.set) property.set=function (value) {
        if (name==='src') {
          close();
          descriptor.set.call(video,value);
        } else if (!current) {
          if (name==='currentTime' && Number(value)>.05) startedAtOffset=true;
          descriptor.set.call(video,value);
        } else if (name==='currentTime') {
          value=Number(value);
          if (!isFinite(value) || value<0 || current.error ||
              (current.readyState>0 && !current.seeking && Math.abs(value-current.currentTime)<.015)) return;
          if (value>.05) current.startedAtOffset=true;
          current.currentTime=value;
          current.clockAt=null;
          current.clockFloor=value;
          current.seeking=true;
          if(current.decoder==='software' && /^http:\/\/127\.0\.0\.1:\d+\/replay-stream\//.test(current.url))
            scheduleSeek(current,value);
          else bridge.nativeVideoSeek(current.id,value);
          signal('seeking');
        } else if (name==='playbackRate') {
          value=Number(value);
          if (isFinite(value) && value>0 && current.playbackRate!==value) {
            current.playbackRate=value;
            bridge.nativeVideoRate(current.id,value);
            signal('ratechange');
          }
        } else if (name==='muted') {
          current.muted=!!value;
          bridge.nativeVideoMuted(current.id,!!value);
        }
      };
      props[name]=property;
    });
    Object.defineProperties(video,props);

    var webPlay = video.play.bind(video), webPause = video.pause.bind(video), webLoad = video.load.bind(video);
    var attr = video.getAttribute.bind(video), has = video.hasAttribute.bind(video), remove = video.removeAttribute.bind(video);
    var webQuality = typeof video.getVideoPlaybackQuality==='function' ? video.getVideoPlaybackQuality.bind(video) : null;
    video.play=function () {
      if (!current) return webPlay();
      if (current.error) return Promise.reject(new Error('Native video could not start'));
      if (!current.paused && !current.ended) return Promise.resolve();
      current.ended=false;
      current.paused=false;
      if(current.seekJob)current.seekJob.start=true;
      bridge.nativeVideoPlay(current.id);
      signal('play');
      return Promise.resolve();
    };
    video.pause=function () {
      if (!current) return webPause();
      if (current.paused) return;
      current.currentTime=clock(current);
      current.clockAt=null;
      current.paused=true;
      if(current.seekJob)current.seekJob.start=false;
      bridge.nativeVideoPause(current.id);
      signal('pause');
    };
    video.load=function () { close(); return webLoad(); };
    video.removeAttribute=function (name) {
      if (String(name).toLowerCase()==='src') close();
      return remove(name);
    };
    video.getAttribute=function (name) {
      return current && String(name).toLowerCase()==='src' ? current.url : attr(name);
    };
    video.hasAttribute=function (name) {
      return !!(current && String(name).toLowerCase()==='src') || has(name);
    };
    if (webQuality) video.getVideoPlaybackQuality=function () {
      return current ? {totalVideoFrames:0,droppedVideoFrames:0} : webQuality();
    };
    events.forEach(function (name) {
      // A reset or an old decoder may emit DOM events after the native session starts.
      video.addEventListener(name,function (event) {
        if (current && event.isTrusted) event.stopImmediatePropagation();
        if (!current && (name==='seeking' || name==='waiting' || name==='pause'))
          noFrameFrom=noFrameLast=null;
      },true);
    });
    window.addEventListener('resize',box);
    window.addEventListener('scroll',box,true);

    function supportedSource(url) {
      return /^(?:blob:|http:\/\/127\.0\.0\.1:\d+\/)/i.test(url);
    }

    function canStart(url) { return !current && supportedSource(url); }
    function canSelect(url) { return supportedSource(url) && typeof bridge.nativeVideoOpenMode==='function'; }

    function start(url, time, playing, rate, mode) {
      mode=mode || 'auto';
      if (!supportedSource(url) || (mode!=='auto' && !canSelect(url))) return false;
      var id=++nextId, muted=video.muted;
      if (current) close();
      current={id:id,url:url,startedAtOffset:time>.05,decoder:mode==='software' ? 'software' : 'system',currentTime:0,duration:NaN,videoWidth:0,videoHeight:0,readyState:0,
        paused:true,seeking:false,ended:false,error:null,bufferedEnd:0,playbackRate:1,muted:muted,firstFrame:false,
        clockAt:null,clockFloor:0};
      webPause();
      remove('src');
      webLoad();
      if (canSelect(url)) {
        current.currentTime=current.clockFloor=time || 0;
        current.paused=!playing;
        current.playbackRate=rate || 1;
        bridge.nativeVideoOpenMode(id,url,mode,current.currentTime,!!playing,current.playbackRate,muted);
        box();
        return true;
      }
      bridge.nativeVideoOpen(id,url);
      box();
      video.playbackRate=rate || 1;
      if (muted) video.muted=true;
      if (time>0) video.currentTime=time;
      if (playing) video.play();
      return true;
    }

    function outputFrames() {
      var quality=webQuality && webQuality(), count=quality && quality.totalVideoFrames;
      return typeof count==='number' ? count : video.webkitDecodedFrameCount;
    }

    function replayOpening(time) {
      if (current) return !current.startedAtOffset && !current.firstFrame && time<=2.5;
      if (startedAtOffset || seenPicture || time>2.5) return false;
      var count=outputFrames();
      return typeof count==='number' ? count===0 : !video.videoWidth;
    }

    function observe() {
      if (current || seenPicture || video.paused || video.seeking || video.ended ||
          video.error || document.hidden || video.readyState<2) return false;
      var count=outputFrames();
      if (count>0) {
        seenPicture=true;
        return false;
      }
      if (typeof count!=='number' && video.videoWidth>0) return false;
      var time=video.currentTime;
      if (noFrameFrom===null || time<noFrameLast || time-noFrameLast>1.5) noFrameFrom=time;
      noFrameLast=time;
      return time-noFrameFrom>=1.25;
    }

    return {
      canStart:canStart, canSelect:canSelect, start:start, observe:observe, syncBox:box, replayOpening:replayOpening,
      active:function () { return !!current; },
      seekIntent:function () {return current && current.seekJob;},
      codec:function () {return current && current.codec;},
      skipped:function () { return current && current.skipped; },
      decoder:function () { return current ? current.decoder : ''; },
      firstFrame:function () { return !current || current.firstFrame; }
    };
  };
})();
