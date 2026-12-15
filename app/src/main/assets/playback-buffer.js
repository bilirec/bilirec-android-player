// Ordinary station playback only. Keep the original URL for native decoding,
// background audio and PiP. The time index comes from the same transfer.
(function(){
  'use strict';
  window.createReplayBuffer=function(video,active,canRecover,redraw,native,adapt,waiting,freeze){
    var button=document.getElementById('onlineBufferSpeed'), info=document.getElementById('bufferDetails');
    var bridge=window.PlayerWindow, timer=0, url='', state=null, previous=null, speed=null;
    var softSince=0, movingAt=0, position=-1, still=0, lastTime=0, bad=0, before=null, wasWaiting=false;
    var drops=0, initialDrops=0, busyUntil=0;
    function label(value){return window.AppLanguage?AppLanguage.text(value):value;}
    function dropped(){
      try{return video.getVideoPlaybackQuality().droppedVideoFrames||0;}catch(e){return 0;}
    }
    function reset(){
      document.getElementById('av1Help').hidden=true;
      softSince=0;state=previous=speed=null;movingAt=0;position=-1;still=0;lastTime=0;before=null;bad=drops=0;
      initialDrops=dropped();busyUntil=0;wasWaiting=false;
      info.hidden=true;button.setAttribute('aria-expanded','false');
    }
    function verified(){
      return state && state[1]>=0 && state[2]>=state[1] && url===video.getAttribute('src');
    }
    function ranges(){
      var spans=video.buffered,duration=video.duration;
      if(!verified() || !isFinite(duration))return waiting()?{length:0}:spans;
      if(waiting() && !state[5])return {length:0};
      // Only show the current transfer. After a seek, never color an unread gap.
      var left=state[1],right=state[5]?duration:Math.min(duration,state[2]);
      return {length:right>left?1:0,start:function(){return left;},end:function(){return right;}};
    }
    function ahead(){
      var r=ranges(),t=video.currentTime;
      for(var i=0;i<r.length;i++)if(r.start(i)<=t+.01 && t<=r.end(i))return r.end(i)-t;
      return 0;
    }
    function readyAv1(){
      var t=video.currentTime;
      return verified() && state[8] && t>.05 && video.duration-t>1 &&
        (state[5] || (!state[6] && !state[7] && state[1]<=t && state[2]-t>=3));
    }
    function inspect(now){
      // Observe the playback clock, never conclude a stall from transfer speed.
      // Some WebView versions stop advancing without dispatching "waiting".
      if(video.paused || video.ended || video.seeking || video.error || document.hidden ||
          Math.abs(video.currentTime-position)>.015 || !movingAt){
        movingAt=now;position=video.currentTime;
      }else if(!waiting() && now-movingAt>=1200)freeze();
      if(native.active()){
        before=null;bad=0;busyUntil=0;
        if(native.decoder()==='software'){
          if(native.seekIntent()){softSince=0;return;}
          if(!video.paused && !video.error && !video.ended && (waiting() || video.seeking)){
            if(!softSince)softSince=now;
            if(softSince>0 && now-softSince>=8000){softSince=-1;adapt('slow');}
          }else{
            softSince=0;
            document.getElementById('av1Help').hidden=true;
          }
        }else{
          softSince=0;
          if(readyAv1() && waiting() && now-movingAt>=1500)adapt(false);
        }
        return;
      }
      softSince=0;
      var t=video.currentTime,q;
      try{q=video.getVideoPlaybackQuality();}catch(e){q=null;}
      if(q){
        if(q.droppedVideoFrames<initialDrops)initialDrops=0;
        drops=q.droppedVideoFrames-initialDrops;
      }
      if(video.paused || video.seeking || video.ended || video.error || document.hidden){
        before=null;bad=0;wasWaiting=false;return;
      }
      // Require sustained degradation, not an isolated drop, seek or display refresh mismatch.
      if(!before || !q)before=q && {at:now,total:q.totalVideoFrames,lost:drops};
      else if(now-before.at>=400){
        var lost=drops-before.lost, total=q.totalVideoFrames-before.total;
        var elapsed=(now-before.at)/1000;
        if(lost>=3)busyUntil=now+5000;
        if(lost>=4 && lost>=total*.20 && total-lost<25*elapsed && elapsed<2)bad++;
        else bad=0;
        before={at:now,total:q.totalVideoFrames,lost:drops};
      }
      if(!canRecover() || Math.abs(t-lastTime)>.015)wasWaiting=false;
      else if(!wasWaiting){still=now;wasWaiting=true;}
      lastTime=t;
      // Re-seeking the same time can force decoding an entire GOP again.
      // Automatic handoff stays limited to the original in-memory case.
      // Offer a per-recording choice for pinned decoders and longer streams.
      if(readyAv1() && (bad>=2 || (wasWaiting && now-still>=1500)))
        adapt(!!(state[5] && state[9] && !state[7] && !state[6] && (bad>=2 || now<busyUntil)));
    }
    function show(){
      var value=speed===null?'—':speed>=1000000?(speed/1000000).toFixed(1)+' MB/s':
        (speed/1000).toFixed(speed>=10000 || speed===0?0:1)+' KB/s';
      var text=label('缓冲速度 '+value);
      var stalled=waiting() && !video.paused && !video.seeking && !video.ended;
      var complete=state && state[5];
      var preparing=native.decoder()==='software' && !native.firstFrame() && !video.paused && !video.error;
      var status=preparing?label('正在准备软件解码'):video.error?label('播放错误'):video.seeking?label('正在跳转'):video.paused?label('已暂停'):
        stalled && state && state[6]?label('正在续读'):
        stalled && state && state[7]?label('读取中断'):
        stalled && complete?label('等待解码或渲染'):
        stalled && state && state[3]>700?label('等待站源数据'):
        stalled?label('等待可播放数据'):label('播放中');
      if(stalled || preparing)text=status;
      else if(state && (state[6] || state[7]) && !video.paused)text=label('使用缓存播放');
      else if(complete)text=label('已读取至片尾');
      if(button.textContent!==text)button.textContent=text;
      if(info.hidden)return;
      var parts=[status], codec=(native.active() && native.codec()) || (state && state[11]);
      if(codec)parts.push(codec);
      if(complete)parts.push(label('已读取至片尾'));
      else if(!stalled && verified())parts.push(label('已预读')+' '+ahead().toFixed(1)+' s');
      else if(!stalled)parts.push(label('缓冲时长未知'));
      if(!stalled && state && state[6])parts.push(label('正在续读'));
      if(!complete)parts.push(label('接收速度')+' '+value);
      parts.push(label('成功续读')+' '+(state?state[4]:0));
      if(!native.active() || drops)parts.push('WebView '+label('丢帧')+' '+drops);
      if(native.active()){
        var skipped=native.skipped();
        parts.push(label(native.decoder()==='software'?'软件解码':'系统解码')+' '+label('丢帧')+' '+
          (skipped>=0?skipped:label('未报告')));
      }
      var detail=parts.join(' · ');
      if(info.textContent!==detail)info.textContent=detail;
    }
    function sample(){
      if(!bridge || !url || document.hidden)return;
      if(!active() || url!==video.getAttribute('src')){refresh();return;}
      var raw,bytes=-1,now=performance.now();
      try{
        raw=bridge.onlineBufferState && bridge.onlineBufferState(url,video.currentTime||0);
        state=raw?JSON.parse(raw):null;
        bytes=state?state[0]:Number(bridge.onlineReceivedBytes(url));
      }catch(e){state=null;}
      if(!Number.isFinite(bytes) || bytes<0){speed=previous=null;}
      else if(!previous || bytes<previous.bytes){previous={at:now,bytes:bytes};speed=null;}
      else if(now-previous.at>=900){
        speed=(bytes-previous.bytes)*1000/(now-previous.at);
        previous={at:now,bytes:bytes};
      }
      // Do not keep showing the previous transfer rate during local replay.
      if(state && (state[7] || state[10]>=900))speed=0;
      inspect(now);
      if(!document.body.classList.contains('full'))show();
      redraw();
    }
    function refresh(){
      var u=active() && video.getAttribute('src') || '';
      if(!bridge || !bridge.onlineReceivedBytes)u='';
      if(u!==url){
        url=u;reset();button.hidden=!url;
        if(url)button.textContent=label('缓冲速度 —');
      }
      clearInterval(timer);timer=0;
      if(url && !document.hidden && bridge){
        sample();timer=setInterval(sample,500);
      }else{movingAt=0;before=null;bad=0;previous=null;still=0;wasWaiting=false;}
    }
    button.onclick=function(){
      info.hidden=!info.hidden;button.setAttribute('aria-expanded',String(!info.hidden));show();
    };
    var observer=new MutationObserver(refresh);
    [document.getElementById('onlinePlayer'),document.getElementById('onlineTabPage')].forEach(function(el){
      observer.observe(el,{attributeFilter:['hidden']});
    });
    observer.observe(video,{attributeFilter:['src']});
    ['loadstart','loadedmetadata','emptied','replaydecoderchange'].forEach(function(ev){video.addEventListener(ev,refresh);});
    ['pause','seeking','playing','ended'].forEach(function(ev){
      video.addEventListener(ev,function(){movingAt=0;still=0;wasWaiting=false;lastTime=video.currentTime;
        if(ev==='ended')document.getElementById('av1Help').hidden=true;
        if(ev!=='playing'){before=null;bad=0;busyUntil=0;}});
    });
    document.addEventListener('visibilitychange',refresh);
    window.addEventListener('pagehide',function(){clearInterval(timer);timer=0;});
    window.addEventListener('pageshow',refresh);
    function canReopen(time){
      return verified() && state[1]===0 && time>=0 && state[2]>time+1;
    }
    return {canReopen:canReopen,ranges:ranges,refresh:refresh,pressure:function(){return !!url && performance.now()<busyUntil;}};
  };
})();
