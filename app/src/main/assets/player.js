(function () {
  'use strict';
  var byId = function (id) { return document.getElementById(id); };
  var video = byId('video'), stage = byId('stage'), historyBox = byId('history'), seekBar = byId('seek');
  var nativeVideo = window.createNativeVideoFallback(video,stage);
  var decoderMode='auto', decoderFailure=null, decoderResume=null;
  try {
    var savedDecoder=localStorage.getItem('replay.decoderMode');
    if (['webview','system','software'].indexOf(savedDecoder)>=0) decoderMode=savedDecoder;
  } catch (unavailable) {}
  var subtitleStatus = byId('subtitleStatus'), onlineSubtitleStatus = byId('onlineSubtitleStatus');
  var captionTranslation=window.createReplayCaptionTranslation(captionTranslationChanged);
  var overlay = window.createOverlay(byId('overlay'));
  var names = {video:'', events:'', subs:''}, revisions = {events:0, subs:0};
  var localXmlSource = null;
  var subtitleSource='', subtitleFile='', offsetScope='';
  var importStatus = {events:'', subs:''};
  var records = [], cues = [], visibleRecords = [], filter = 'all';
  var historySource = null, historyFilter = '';
  var historyTerms = [], historyQueryValue = '', historyQueryWasFollowing = true;
  var eventActions=window.ReplayEventActions, currentDetailText='';
  var follows = true, available = -1, windowStart = -1, windowEnd = -1;
  var archiveOpen = false, tailCount = 0, browseAllWhenUnfollowed = true;
  var mediaUrl = '', preferredHeight = null, frame = 0, focusedEvent = null;
  var playbackSource = 'local', savedLocal = null, savedOnline = null, onlinePlayback = null;
  var previewAt = null;
  var playAfterImport = false, playAttempt = 0, mediaState = 'paused', lastProgressTime = 0;
  var bufferingTimer=0,lastOverlayAt=-Infinity,lastControlsAt=-Infinity;
  var overlaySeek=false;
  var pausedSeekTimer=0, frameProbe=null, pausedTarget=null;
  var pendingOpen = null;
  var preparationSequence=0, localPreparation=null;
  var presentation = 'normal', background = false, requestedPresentation = '', nativeRequest = '';
  var audioHandoff = null, nextAudioRequest = 0;
  var lastReportTime = 0, lastReportedState = '', lastReportedTitle = '';
  var estimatedRowHeight = 44, measuredHeights, heightTree, listWidth = -1, listLayout = '';
  var full = false, historyOpen = false, chromeTimer, toastTimer, sheetFocus;
  var options = {chat:true, sc:true, gift:true, guard:true, subtitles:true, subtitleOffset:0, scLeft:false, chatLayer:'cards'};
  var labels = {chat:'弹幕', sc:'SC', gift:'礼物', guard:'上舰', subtitles:'字幕'};
  var lastSecond = -1, nextRecord = Infinity, seekBuffer = '';

  function make(tag, className, value) {
    var el = document.createElement(tag);
    if (className) el.className = className;
    if (value !== undefined) el.textContent = value;
    return el;
  }
  function timeString(seconds) {
    var value = Math.floor(Math.max(0, seconds || 0));
    var h = Math.floor(value / 3600), m = Math.floor(value / 60) % 60, s = value % 60;
    var pad = function (n) { return (n < 10 ? '0' : '') + n; };
    return (h ? h + ':' : '') + pad(m) + ':' + pad(s);
  }
  function playhead() {
    if (previewAt!==null) return previewAt;
    if (audioHandoff && audioHandoff.pausedForAudio) {
      if (!audioHandoff.restore) return audioHandoff.time;
      return audioHandoff.restore.time;
    }
    if (pausedTarget!==null && (video.paused || frameProbe)) return pausedTarget;
    return video.currentTime || 0;
  }
  function say(message) {
    var snack = byId('snack');
    snack.dataset.message = message;
    snack.textContent = message; snack.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { snack.hidden = true; }, 4200);
  }
  var sheetScroll=byId('sheet'), sheetScrollHint=byId('sheetScrollHint');
  function updateSheetScrollHint() {
    sheetScrollHint.hidden=!full || byId('scrim').hidden ||
      sheetScroll.scrollHeight-sheetScroll.clientHeight-sheetScroll.scrollTop<=2;
  }
  sheetScroll.addEventListener('scroll',updateSheetScrollHint,{passive:true});
  window.addEventListener('resize',updateSheetScrollHint);
  if (window.ResizeObserver) {
    var sheetSizeObserver=new ResizeObserver(updateSheetScrollHint);
    sheetSizeObserver.observe(sheetScroll);
    sheetSizeObserver.observe(byId('presentationSheet'));
  }
  function sheets(name, title) {
    if (byId('scrim').hidden) sheetFocus = document.activeElement;
    ['file','layer','speed','detail','export','tasks','theme','downloads','presentation'].forEach(function (key) { byId(key + 'Sheet').hidden = key !== name; });
    var titleNode=byId('sheetTitle');
    if (name==='detail' && focusedEvent) titleNode.setAttribute('data-user-content','');
    else titleNode.removeAttribute('data-user-content');
    titleNode.textContent = title;
    byId('scrim').hidden = false;
    sheetScroll.scrollTop=0;
    byId('closeSheet').focus();
    updateSheetScrollHint();
    revealControls();
  }
  function closeSheet() {
    byId('scrim').hidden = true;
    updateSheetScrollHint();
    window.replayFullscreenLevels.open(false);
    if (sheetFocus && sheetFocus.focus) sheetFocus.focus();
    revealControls();
  }
  byId('closeSheet').onclick = closeSheet;
  byId('fileDone').onclick = closeSheet;
  byId('scrim').onclick = function (e) { if (e.target === this) closeSheet(); };
  byId('filesButton').onclick = function () { sheets('file','录播文件'); };
  byId('playbackFiles').onclick = byId('filesButton').onclick;
  byId('layers').onclick = function () { sheets('layer','画面叠层'); };
  function nativeOwnsAudio() {return !!audioHandoff && audioHandoff.pausedForAudio && !audioHandoff.restore;}
  function audioOnlyInBackground() {return nativeOwnsAudio() || (presentation==='audio' && background);}
  function nativePipAvailable() {
    return !!(window.PlayerWindow && PlayerWindow.canPictureInPicture && PlayerWindow.canPictureInPicture());
  }
  var audioStageLabels={
    connecting:'正在连接后台听音…',preparing:'正在读取纯音频…',prefetching:'正在预缓冲音频…',seeking:'正在接续播放进度…',
    starting:'正在启动后台听音…',stopping:'正在退出后台听音…'
  };
  function syncPlaybackControls() {
    var transfer=audioHandoff, stage='';
    if(playbackSource==='online' && presentation==='normal') {
      if(transfer && !transfer.restore)stage=transfer.exitRequested ? 'stopping' : transfer.stage;
      else if(requestedPresentation==='audio')stage='connecting';
    }
    var badge=byId('backgroundAudioStatus'), text=audioStageLabels[stage] || '';
    if(badge.textContent!==text)badge.textContent=text;
    badge.hidden=!text;
    // WebView pauses and unloads its video during handoff. The audio stage owns
    // the spinner until native playback succeeds, fails, or is cancelled.
    var button=byId('play'), preparingAudio=!!text, playing=mediaState==='playing' && !preparingAudio;
    var online=activeOnlinePlayback(), retrying=online && online.retrying;
    var waiting=mediaState==='waiting' || preparingAudio || retrying;
    button.classList.toggle('isPlaying',playing);
    button.classList.toggle('waiting',!!waiting);
    button.setAttribute('aria-label',stage==='stopping' ? '正在退出后台听音' :
      preparingAudio ? '正在准备后台听音，点击取消' :
      retrying ? '正在重新连接' : online && online.failure ? '重试播放' :
      playing ? '暂停' : waiting ? '正在准备播放，点击取消' : '播放');
  }
  window.replayBackgroundAudioStage=function(id,stage) {
    var transfer=audioHandoff;
    if(!transfer || !transfer.stage || transfer.id!==id || transfer.restore || transfer.exitRequested || transfer.source!=='online' ||
        !Object.prototype.hasOwnProperty.call(audioStageLabels,stage))return;
    transfer.stage=stage;
    syncPlaybackControls();
  };
  function syncPresentationButton() {
    var levels=full && window.replayFullscreenLevels.available();
    syncDecoderSelector();
    byId('presentationButton').hidden = !mediaUrl || previewAt!==null ||
      !(levels || nativeVideo.canSelect(mediaUrl) || (window.PlayerWindow && (PlayerWindow.startBackgroundAudio || PlayerWindow.startPictureInPicture)));
    byId('presentationButton').textContent = presentation==='audio' ? '后台听音中' : audioHandoff && !audioHandoff.restore && playbackSource!=='online' ?
      '正在切换听音…' : levels ? '播放设置 · 后台/小窗' : '后台 / 小窗';
    byId('presentationButton').title = levels ? '亮度、媒体音量、后台听音与小窗播放' : '后台听音与小窗播放';
    var transfer=audioHandoff;
    byId('normalPlayback').hidden=presentation==='normal' && !nativeRequest && !requestedPresentation &&
      !(transfer && (transfer.restore ? transfer.restore.held : !transfer.exitRequested));
    syncPlaybackControls();
  }
  function requestMode(mode) {
    if (audioHandoff) return;
    if (!mediaUrl || previewAt!==null || video.error) {say('请先打开可播放的录像');return;}
    closeSheet();
    requestedPresentation=mode;
    syncPlaybackControls();
    if ((mode==='audio' && playbackSource==='online') || (mediaState==='playing' && !video.paused)) enterRequestedPresentation();
    else play();
  }
  function enterRequestedPresentation() {
    var onlineAudio=requestedPresentation==='audio' && playbackSource==='online';
    if (!requestedPresentation || document.hidden || !mediaUrl || previewAt!==null || video.error ||
        (video.paused && !onlineAudio)) return;
    var mode=requestedPresentation;
    requestedPresentation='';
    reportMediaState(true);
    nativeRequest=mode;
    if (mode==='audio') {
      var time=onlineAudio && pendingOpen && video.readyState<1 ? pendingOpen.time : playhead();
      var transfer={id:++nextAudioRequest,url:mediaUrl,source:playbackSource,time:time,pausedForAudio:false,nativeDecoder:nativeVideo.active(),
        resumeOnAbort:!onlineAudio || !video.paused,restore:null,stage:'connecting'};
      audioHandoff=transfer;
      syncPresentationButton();
      var accepted=false;
      try {accepted=PlayerWindow.startBackgroundAudio(transfer.url,transfer.source==='online',names.video || AppLanguage.text('Bilirec 播放器'),transfer.time,activeSpeed,transfer.id);} catch (ignored) {}
      if (!accepted) {
        abortAudioHandoff(transfer.id);
        say('暂时无法开启后台听音，已返回视频播放器');
      } else if (onlineAudio) {
        transfer.pausedForAudio=true;
        pausedTarget=null;
        byId('play').disabled = false;
        video.pause();
        clearSeekBuffer();
        video.removeAttribute('src');
        video.load();
        playbackState('paused');
        stopAnimation();
      }
    } else if (!PlayerWindow.startPictureInPicture()) {
      nativeRequest='';say('系统暂时无法进入小窗，请检查画中画权限');
    }
  }
  function discardHandoff() {
    if (audioHandoff && audioHandoff.restore) clearTimeout(audioHandoff.restore.timer);
    audioHandoff=null;
    syncPlaybackControls();
  }
  window.replayPauseForAudio=function (id) {
    var transfer=audioHandoff;
    if (!transfer || transfer.id!==id || transfer.url!==mediaUrl || transfer.source!==playbackSource ||
        transfer.restore || previewAt!==null || (!transfer.pausedForAudio && (video.error || video.ended))) return null;
    if (!transfer.pausedForAudio) {
      transfer.time=playhead();
      transfer.pausedForAudio=true;
      video.pause();playbackState('paused');
    }
    return transfer.time;
  };
  function abortAudioHandoff(id,failed) {
    var transfer=audioHandoff;
    if (!transfer || transfer.id!==id) return;
    if (transfer.pausedForAudio) {
      restoreFromAudio(transfer.time,transfer.resumeOnAbort,transfer.url,!!failed && transfer.source==='online');
    }
    else {
      discardHandoff();nativeRequest='';
      syncPresentationButton();
    }
  }
  window.replayAbortAudioHandoff=abortAudioHandoff;
  function prepareAudioReturn(transfer) {
    var back=transfer.restore;
    back.reloaded=true; back.seekAttempts=0;
    byId('videoError').hidden=true;
    video.classList.remove('hasFrame'); byId('readyPoster').hidden=false;
    openDecoderSource(transfer.url,back.time,false,transfer.nativeDecoder);
  }
  function settleAudioReturn() {
    var transfer=audioHandoff, back=transfer && transfer.restore;
    if (!back || back.held || transfer.url!==mediaUrl || transfer.source!==playbackSource || previewAt!==null) return;
    if (document.hidden) return;
    if (video.readyState<1 || video.error || video.currentSrc!==video.src ||
        video.getAttribute('src')!==transfer.url) {
      if (!back.reloaded) prepareAudioReturn(transfer);
      return;
    }
    if (!isFinite(video.duration) || video.duration<=0) return;
    var target=Math.max(0,Math.min(video.duration,back.time));
    if (video.seeking) return;
    if (Math.abs(video.currentTime-target)>.08) {
      if (back.seekAttempts>=2) return;
      back.seekAttempts++;
      video.currentTime=target;
      if (video.seeking || Math.abs(video.currentTime-target)>.08) return;
    }
    // Legacy WebView may need a muted frame probe to finish a paused seek.
    // Keep the handoff until the target is confirmed before resuming audible playback.
    endFrameProbe(true);
    pausedTarget=null;
    discardHandoff();
    if (back.resume && target<video.duration-.03) {
      play();
    } else {
      showDecodedFrame();playbackState('paused');
    }
    reportMediaState(true);
  }
  function watchAudioReturn(transfer) {
    var back=transfer && transfer.restore;
    if (transfer!==audioHandoff || !back || back.held || back.timer || document.hidden) return;
    back.timer=setTimeout(function () {
      back.timer=0;
      if (transfer!==audioHandoff || document.hidden) return;
      settleAudioReturn();
      if (transfer!==audioHandoff) return;
      if (!back.reloaded) {
        prepareAudioReturn(transfer);watchAudioReturn(transfer);
      } else {
        discardHandoff();pausePlayback();
        say('这段录像暂时无法定位到听音进度，可拖动进度条继续播放');
      }
    },back.reloaded ? 45000 : 20000);
  }
  function restoreFromAudio(seconds,resume,expectedUrl,holdVideo,requestId) {
    var transfer=audioHandoff;
    if (!transfer || transfer.url!==mediaUrl || transfer.source!==playbackSource ||
        (expectedUrl && transfer.url!==expectedUrl) || (requestId!==undefined && transfer.id!==requestId) ||
        previewAt!==null) return;
    nativeRequest='';presentation='normal';background=false;
    var time=Number(seconds);
    var back=transfer.restore || {resume:true,reloaded:false,timer:0};
    clearTimeout(back.timer);back.timer=0;
    back.time=isFinite(time) && time>=0 ? time : transfer.time;
    back.resume=back.resume && !!resume;back.seekAttempts=0;back.held=!!holdVideo && !transfer.exitRequested;
    endFrameProbe(true);
    pausedTarget=null;pendingOpen=null;
    transfer.restore=back;
    video.pause(); syncPresentationButton(); playbackState(back.resume && !back.held ? 'waiting' : 'paused');
    settleAudioReturn();watchAudioReturn(transfer);
  }
  window.replayRestoreFromAudio=restoreFromAudio;
  function leavePresentation(discard) {
    requestedPresentation='';
    var owned=!!audioHandoff;
    if (discard) discardHandoff();
    if (presentation==='normal' && !nativeRequest && !owned) {syncPlaybackControls();return;}
    nativeRequest='';
    if (window.PlayerWindow && PlayerWindow.stopBackgroundPlayback) PlayerWindow.stopBackgroundPlayback();
    setPresentation('normal',false);
  }
  function setPresentation(mode,behind) {
    if (mode==='audio' && audioHandoff && audioHandoff.exitRequested) return;
    presentation=mode==='pip' || mode==='audio' ? mode : 'normal';
    if(presentation==='audio' && audioHandoff)audioHandoff.stage='';
    background=!!behind; nativeRequest='';
    document.body.classList.toggle('inPip',presentation==='pip');
    syncPresentationButton();
    if (audioOnlyInBackground()) {
      stopAnimation();
      return;
    }
    resizePlayer(); revealControls(); tick(true);
    scheduleAnimation();
  }
  window.replayPresentationChanged = setPresentation;
  window.replayMediaCommand = function (command) {
    if (nativeOwnsAudio()) return;
    if (command==='play') {
      if (mediaUrl && previewAt===null && !video.error && video.paused) play();
      else reportMediaState(true);
    } else if (command==='pause') pausePlayback();
    else if (command==='stop') {pausePlayback();leavePresentation();}
  };
  byId('presentationButton').onclick = function () {
    var supported=nativePipAvailable(), audio=byId('backgroundAudio'), pip=byId('pictureInPicture');
    audio.disabled=!!video.error || !(window.PlayerWindow && PlayerWindow.startBackgroundAudio);
    pip.disabled=!!video.error || !supported;
    byId('pipHint').textContent=supported ? '在其他应用上方观看视频和叠层。' : '此设备当前不支持系统画中画，可选择后台听音。';
    syncPresentationButton();
    window.replayFullscreenLevels.open(full);
    sheets('presentation',full && window.replayFullscreenLevels.available() ? '播放设置' : '后台与小窗播放');
  };
  byId('backgroundAudio').onclick=function(){requestMode('audio');};
  byId('pictureInPicture').onclick=function(){requestMode('pip');};
  byId('decoderMode').onchange=changeDecoderMode;
  byId('normalPlayback').onclick=function(){
    closeSheet();
    var transfer=audioHandoff;
    if (transfer && transfer.restore) {
      var back=transfer.restore;
      back.held=false;
      syncPresentationButton();
      if (back.resume) playbackState('waiting');
      settleAudioReturn();watchAudioReturn(transfer);
      return;
    }
    if (transfer) {
      if (transfer.exitRequested) return;
      transfer.exitRequested=true;
    }
    leavePresentation();
  };
  Object.keys(labels).forEach(function (key) {
    var button = make('button','checkRow'), mark = make('span','switch');
    mark.appendChild(make('b'));
    button.setAttribute('role','switch');
    button.setAttribute('aria-checked','true');
    button.appendChild(make('span','',labels[key]));
    button.appendChild(mark);
    button.onclick = function () {
      options[key] = !options[key];
      button.setAttribute('aria-checked',String(options[key]));
      applyOptions(options,true);
    };
    byId('checks').appendChild(button);
  });
  var chatLayerSelect=byId('chatLayer');
  ReplayLayerSettings.choices.forEach(function(choice){chatLayerSelect.add(new Option(choice[1],choice[0]));});
  chatLayerSelect.value=options.chatLayer;
  chatLayerSelect.onchange=function(){applyOptions({chatLayer:chatLayerSelect.value},true);};
  byId('swapSides').onclick = function () {applyOptions({scLeft:!options.scLeft},true);};
  var rates = [0.5,0.75,1,1.25,1.5,2,3], speed = 1, smoothSpeed = true;
  var speedPreference = 'replay.smoothHighSpeed';
  try {
    var savedSpeed = Number(window.PlayerWindow && PlayerWindow.getPreference ?
      PlayerWindow.getPreference('playbackRate') : localStorage.getItem('playbackRate'));
    if (savedSpeed >= .25 && savedSpeed <= 4) speed = savedSpeed;
    smoothSpeed = localStorage.getItem(speedPreference)!=='false';
  } catch (ignored) {}
  var activeSpeed=speed;
  function updateSpeedButton() {
    byId('speed').textContent=activeSpeed+'×';
    byId('speed').title=activeSpeed===speed ? '播放速度' : '实际 '+activeSpeed+'×，所选 '+speed+'×';
    byId('speed').setAttribute('aria-label',byId('speed').title);
  }
  function applyRate(rate) {
    if (!isFinite(rate) || rate < .25 || rate > 4) {say('播放速度可填 0.25 到 4 之间的数字'); return false;}
    try {video.playbackRate = rate;} catch (error) {say('这台设备不支持这个播放速度'); return false;}
    speed = activeSpeed = rate;
    resetSpeedStats();stopAnimation();scheduleAnimation();
    try {
      if (window.PlayerWindow && PlayerWindow.setPreference) PlayerWindow.setPreference('playbackRate',String(rate));
      else localStorage.setItem('playbackRate',String(rate));
    } catch (ignored) {}
    updateSpeedButton();customRate.value = rate;
    Array.prototype.forEach.call(byId('speedSheet').querySelectorAll('[data-rate]'),function (btn) {
      btn.classList.toggle('selected',Number(btn.getAttribute('data-rate')) === rate);
    });
    return true;
  }
  updateSpeedButton();
  byId('speed').onclick = function () { showSpeedStats();sheets('speed','播放速度'); };
  rates.forEach(function (rate) {
    var btn = make('button','speedChoice' + (rate === speed ? ' selected' : ''),rate + '×');
    btn.setAttribute('data-rate',rate);
    btn.onclick = function () { if (applyRate(rate)) closeSheet(); };
    byId('speedSheet').appendChild(btn);
  });
  var customRow = make('div','customRate'), customRate = make('input');
  customRate.type = 'number'; customRate.min = '.25'; customRate.max = '4'; customRate.step = 'any'; customRate.value = speed;
  customRate.setAttribute('aria-label','自定义倍速，0.25 到 4');
  customRow.appendChild(make('label','','自定义倍速')); customRow.appendChild(customRate);
  var useRate = make('button','quiet','应用'); customRow.appendChild(useRate); byId('speedSheet').appendChild(customRow);
  var smoothRow=make('label','checkRow'), smoothCheck=make('input');
  smoothCheck.type='checkbox';smoothCheck.checked=smoothSpeed;
  smoothRow.appendChild(make('span','','高倍速流畅优先'));
  smoothRow.appendChild(smoothCheck);
  var smoothHint=make('p','','超过 2× 且连续卡顿时，每次下调 0.1×，最低 2×。关闭后保持所选倍速。');
  byId('speedSheet').appendChild(smoothRow);byId('speedSheet').appendChild(smoothHint);
  smoothCheck.onchange=function(){
    smoothSpeed=smoothCheck.checked;
    try {localStorage.setItem(speedPreference,String(smoothSpeed));} catch(ignored) {}
    if(!smoothSpeed && activeSpeed!==speed)applyRate(speed);
    resetSpeedSample();lastSpeedStall=-Infinity;showSpeedStats();
  };
  var speedStats=make('p','shellMuted'), sampledUrl='', stalls=0, lastBuffer=null, firstFrames=null;
  var lastSpeedStall=-Infinity, speedSample=null, lowFrameWindows=0;
  speedStats.hidden=true;byId('speedSheet').appendChild(speedStats);
  function resetSpeedSample() {speedSample=null;lowFrameWindows=0;}
  function resetSpeedStats() {
    sampledUrl=mediaUrl;stalls=0;lastBuffer=null;lastSpeedStall=-Infinity;resetSpeedSample();
    firstFrames=speed>2 && video.getVideoPlaybackQuality ? video.getVideoPlaybackQuality() : null;
  }
  function showSpeedStats() {
    speedStats.hidden=!mediaUrl || previewAt!==null || speed<=2;
    if(speedStats.hidden)return;
    if(sampledUrl!==mediaUrl)resetSpeedStats();
    var speedLine=activeSpeed===speed ? AppLanguage.format('{0}× · 缓冲停顿 {1} 次',speed,stalls) :
      AppLanguage.format('所选 {0}×，当前 {1} · 缓冲停顿 {2} 次',speed,activeSpeed+'×',stalls);
    var parts=[speedLine];
    if(lastBuffer!==null)parts.push(AppLanguage.format('上次停顿时已缓冲 {0} 秒录像',lastBuffer.toFixed(1)));
    if(firstFrames && video.getVideoPlaybackQuality){
      var frames=video.getVideoPlaybackQuality(),total=frames.totalVideoFrames-firstFrames.totalVideoFrames;
      if(total>0)parts.push(AppLanguage.format('播放器报告丢帧 {0}',Math.max(0,frames.droppedVideoFrames-firstFrames.droppedVideoFrames)+' / '+total));
    }
    var text=parts.join(' · ');
    if(speedStats.textContent!==text)speedStats.textContent=text;
  }
  function canAdjustSpeed() {
    if (nativeVideo.active()) return false;
    return smoothSpeed && activeSpeed>2 && video.playbackRate===activeSpeed &&
      !video.paused && !video.seeking && !video.ended && !frameProbe && !document.hidden;
  }
  function useStableSpeed() {
    if(!canAdjustSpeed())return;
    var next=Math.max(2,Number((activeSpeed-0.1).toFixed(12)));
    try {video.playbackRate=next;} catch(ignored) {return;}
    activeSpeed=next;resetSpeedSample();lastSpeedStall=-Infinity;updateSpeedButton();
    say('卡顿时降低了倍速，当前 '+next+'×');
  }
  function sampleHighSpeed() {
    if(!canAdjustSpeed() || mediaState!=='playing' || !video.getVideoPlaybackQuality){
      if(speedSample)resetSpeedSample();
      return;
    }
    var now=performance.now(), elapsed=speedSample ? (now-speedSample.time)/1000 : 0;
    if(speedSample && elapsed<1.25)return;
    var quality=video.getVideoPlaybackQuality(), previous=speedSample;
    speedSample={time:now,mediaTime:video.currentTime,quality:quality};
    if(!previous || elapsed>4)return;
    var total=quality.totalVideoFrames-previous.quality.totalVideoFrames;
    var dropped=quality.droppedVideoFrames-previous.quality.droppedVideoFrames;
    var mediaAdvanced=video.currentTime-previous.mediaTime;
    // A high refresh mismatch can drop many source frames with smooth motion.
    // Adjust only when the displayed output rate is also persistently low.
    if(total>elapsed*48 && dropped>total*.65 && total-dropped<elapsed*30 &&
        mediaAdvanced>elapsed*activeSpeed*.65) lowFrameWindows++;
    else lowFrameWindows=0;
    if(lowFrameWindows>=2)useStableSpeed();
  }
  function recordBufferWait() {
    if(speed<=2 || (gesture && gesture.mode==='hold'))return;
    if(sampledUrl!==mediaUrl)resetSpeedStats();
    stalls++;lastBuffer=0;
    var ranges=ordinaryStream()?streamBuffer.ranges():video.buffered,t=video.currentTime;
    if(ordinaryStream())lastBuffer=null;
    else for(var i=0;i<ranges.length;i++){
      if(ranges.start(i)<=t && t<=ranges.end(i)){lastBuffer=ranges.end(i)-t;break;}
    }
    resetSpeedSample();
    var now=performance.now();
    if(now-lastSpeedStall<=10000 && canAdjustSpeed())useStableSpeed();
    else lastSpeedStall=now;
    if(!byId('speedSheet').hidden)showSpeedStats();
  }
  useRate.onclick = function () {if (applyRate(Number(customRate.value))) closeSheet();};
  customRate.onkeydown = function(e) {if (e.key === 'Enter') useRate.click();};

  function eventTag(record) {
    return record.type === 'sc' && record.price > 0 ? 'SC · ¥' + record.price : eventActions.fieldText(labels[record.type]);
  }
  function eventPosition(record) {
    return Math.max(0, record.time + (Number(options.chatOffset) || 0));
  }
  function countThrough(list,end) {
    var lo=0, hi=list.length;
    while (lo<hi) {
      var mid=(lo+hi)>>>1;
      if (eventPosition(list[mid])<=end) lo=mid+1; else hi=mid;
    }
    return lo;
  }
  function browsingAll() {
    return historyTerms.length>0 || !follows && (browseAllWhenUnfollowed || archiveOpen);
  }
  function historyText(value) {
    if (!historyTerms.length) return document.createTextNode(value);
    var text=make('span','',value);
    eventActions.highlight(text,historyTerms);
    return text;
  }
  function rowFor(index) {
    var e = visibleRecords[index], row = make('button','eventRow'), body = make('span','eventBody');
    if (e.type==='chat') row.classList.add('chatMessageFont');
    row.setAttribute('data-index',String(index));
    row.appendChild(make('time','',timeString(eventPosition(e))));
    var meta = make('span','eventMeta');
    meta.dataset.userContent='';
    if (browsingAll() && eventPosition(e)>video.duration+.001) meta.appendChild(make('span','pastEnd',AppLanguage.text('片尾后')));
    if (e.type !== 'chat') {
      var tag=make('span','tag ' + e.type);
      eventActions.interactionIcon(e.type,tag);
      tag.appendChild(historyText(eventActions.fieldText(labels[e.type])));
      if (e.type==='sc' && e.price>0) tag.appendChild(document.createTextNode(' · ¥'+e.price));
      meta.appendChild(tag);
    }
    if (e.user) {
      var author=make('span','eventAuthor');
      author.setAttribute('data-user-content','');
      author.appendChild(historyText(ReplayTraditional.display(e.user)));
      meta.appendChild(author);
    } else meta.appendChild(historyText(eventActions.fieldText('匿名用户')));
    meta.appendChild(document.createTextNode(' · UID '));
    meta.appendChild(historyText(e.uid || eventActions.fieldText('未知')));
    eventActions.senderBadges(e,meta,historyTerms);
    body.appendChild(meta);
    var message = make('span','eventText');
    if (e.type==='chat' && window.ReplayEmotes) {
      ReplayEmotes.runs(e.text,e).forEach(function(run) {
        if (typeof run==='string') message.appendChild(historyText(ReplayTraditional.display(run)));
        else {var image=run.image.cloneNode(false);image.className='historyEmote';image.alt='表情';message.appendChild(image);}
      });
    } else message.appendChild(historyText(eventActions.description(e)));
    body.appendChild(message);
    var translated=eventActions.translation(e,historyTerms);
    if (translated) {
      var translation=make('span','eventTranslation');
      translation.appendChild(historyText(translated));
      body.appendChild(translation);
    }
    if (!document.hidden && (e.type==='chat' || e.type==='sc') && !ReplayTraditional.active() && window.ReplayTranslate) ReplayTranslate.auto(e.text);
    row.appendChild(body); return row;
  }
  function recordAuthor(e) {
    return (ReplayTraditional.display(e.user) || eventActions.fieldText('匿名用户')) + ' · UID ' + (e.uid || eventActions.fieldText('未知'));
  }
  function resetRowHeights() {
    measuredHeights = new Float64Array(visibleRecords.length);
    heightTree = new Float64Array(visibleRecords.length+1);
    windowStart = -1;
  }
  // Prefix sums store only the difference from the estimate for measured rows.
  function rowTop(index) {
    var y = index*estimatedRowHeight;
    for (var i=index;i>0;i-=i & -i) y += heightTree[i];
    return y;
  }
  function measureRow(index,height) {
    var difference = height - (measuredHeights[index] || estimatedRowHeight);
    measuredHeights[index] = height;
    if (!difference) return;
    for (var i=index+1;i<heightTree.length;i+=i & -i) heightTree[i] += difference;
  }
  function rowAt(y) {
    var lo=0, hi=available;
    while (lo<hi) {
      var mid=(lo+hi)>>>1;
      if (rowTop(mid+1)<=y) lo=mid+1; else hi=mid;
    }
    return lo;
  }
  function drawRows(followingAppend) {
    var width=historyBox.clientWidth, height=historyBox.clientHeight;
    if (available<0 || !width || !height) return;
    if (!heightTree) resetRowHeights();
    var top=historyBox.scrollTop, anchor=rowAt(top), inset=top-rowTop(anchor);
    var layout=full ? 'full' : landscape() ? 'landscape' : 'portrait';
    if (listWidth!==width || listLayout!==layout) {
      listWidth=width; listLayout=layout; resetRowHeights();
      top=rowTop(anchor)+inset;
    }
    if (follows) top=Math.max(0,rowTop(available)-height);
    var firstVisible=rowAt(top), afterVisible=Math.min(available,rowAt(top+height)+1);
    for (var v=firstVisible;v<afterVisible;v++) eventActions.autoGift(visibleRecords[v]);
    var start=Math.max(0,firstVisible-3);
    var end=follows ? available : Math.min(available,afterVisible+3);
    if (windowStart!==start || windowEnd!==end) {
      var rows=byId('rows'), frag=document.createDocumentFragment();
      if(windowStart<0 || windowEnd<=start || end<=windowStart){
        rows.textContent='';windowStart=windowEnd=start;
      }
      while(windowStart<start){rows.removeChild(rows.firstChild);windowStart++;}
      while(windowEnd>end){rows.removeChild(rows.lastChild);windowEnd--;}
      var retainedStart=windowStart, retainedEnd=windowEnd;
      for(var i=start;i<windowStart;i++)frag.appendChild(rowFor(i));
      rows.insertBefore(frag,rows.firstChild);
      for(var i=windowEnd;i<end;i++)frag.appendChild(rowFor(i));
      rows.appendChild(frag);windowStart=start;windowEnd=end;
      // Translation and emote updates have their own height refresh paths.
      for (var j=0;j<rows.children.length;j++) {
        var index=start+j;
        if (followingAppend===true && index>=retainedStart && index<retainedEnd) continue;
        measureRow(index,rows.children[j].getBoundingClientRect().height);
      }
      rows.style.transform='translateY('+rowTop(start)+'px)';
    }
    byId('spacer').style.height=rowTop(available)+'px';
    // Keep a manually read entry in place as its neighbours acquire exact heights.
    var position=follows ? rowTop(available)-height : rowTop(anchor)+inset;
    if (Math.abs(historyBox.scrollTop-Math.max(0,position))>1) historyBox.scrollTop=Math.max(0,position);
  }
  function emptyState() {
    var has = names.events !== '', hasVideo = !!mediaUrl;
    var online = playbackSource === 'online';
    var loading = online && importStatus.events.indexOf('读取中') === 0;
    byId('listEmpty').hidden = available > 0;
    byId('emptyTitle').textContent = historyTerms.length ? '未找到符合条件的互动' : loading ? '正在读取弹幕与互动' : !has ? '还没有弹幕记录' : !visibleRecords.length ? '没有这类记录' :
      !hasVideo ? '请选择对应录像' : '还没播到第一条';
    byId('emptyHint').textContent = historyTerms.length ? '试试其他关键词或互动类型' : !has ? (online ? (loading ? '就绪后会随播放进度显示' : '这段录像暂无可显示的互动') : '打开录播站下载的 JSONL 或 XML 文件') :
      !visibleRecords.length ? (online ? '试试其他分类' : '试试其他分类，或选择另一份弹幕文件') :
      eventPosition(visibleRecords[0])<1 ? '开始播放后就会出现' :
      '第一条' + (filter === 'all' ? '互动' : labels[filter]) + '在 ' + timeString(eventPosition(visibleRecords[0]));
    byId('emptyAdd').hidden = has || playbackSource !== 'local';
  }
  function syncHistory(t, force) {
    if (browsingAll()) {
      if (!force && available===visibleRecords.length) return;
      available=visibleRecords.length;
      byId('counter').textContent=String(available);
      emptyState(); drawRows(); return;
    }
    t = t<0 ? -Infinity : t-(Number(options.chatOffset) || 0);
    if (!force && available >= 0 && t < nextRecord &&
        (available === 0 || visibleRecords[available - 1].time <= t)) return;
    var lo = 0, hi = mediaUrl ? visibleRecords.length : 0;
    while (lo < hi) {
      var mid = lo + Math.floor((hi-lo)/2);
      if (visibleRecords[mid].time <= t) lo = mid+1; else hi = mid;
    }
    nextRecord = lo < visibleRecords.length ? visibleRecords[lo].time : Infinity;
    if (available === lo && !force) return;
    var followingAppend=follows && !force && available>=0 && lo>available;
    var wasEmpty=available<=0;
    available = lo;
    byId('counter').textContent = String(lo);
    if (force || wasEmpty || !lo) emptyState();
    drawRows(followingAppend);
  }
  function setFollow(on) {
    if (on) archiveOpen=false;
    follows = on;
    windowStart=-1; nextRecord=-Infinity;
    updateArchiveControl();
    syncHistory(playhead(),true);
  }
  function setHistoryPreference(enabled) {
    if (browseAllWhenUnfollowed===enabled) return;
    browseAllWhenUnfollowed=enabled;
    setFollow(follows);
  }
  function updateArchiveControl() {
    var btn = byId('follow');
    btn.classList.toggle('following',follows);
    var status=follows ? '跟随中' : historyTerms.length ? '检索中' : '浏览中';
    var action=follows ? (browseAllWhenUnfollowed ? '浏览全部' : '暂停跟随') : '恢复跟随';
    btn.lastChild.textContent=status+' · 点击'+action;
    btn.title=btn.lastChild.textContent;
    byId('historyArchiveBar').hidden=!tailCount;
    byId('historyTailCount').textContent='片尾后还有 '+tailCount+' 条';
    byId('historyArchiveToggle').textContent=archiveOpen?'返回跟随':'查看片尾后记录';
    byId('historyArchiveToggle').setAttribute('aria-expanded',String(archiveOpen));
    byId('panel').classList.toggle('archiveReading',archiveOpen);
  }
  function scrollToArchiveTail() {
    var first=countThrough(visibleRecords,video.duration+.001);
    historyBox.scrollTop=first===visibleRecords.length?0:rowTop(first);
    drawRows();
  }
  byId('historyArchiveToggle').onclick=function () {
    if (archiveOpen) {setFollow(true); return;}
    if (!tailCount) return;
    archiveOpen=true; setFollow(false); updateArchiveControl();
    windowStart=-1;
    byId('filters').querySelector('[data-type="all"]').click();
  };
  byId('follow').onclick = function () {
    if (historyTerms.length) {setHistoryQuery('');setFollow(true);}
    else setFollow(!follows);
  };
  var touchY;
  historyBox.addEventListener('touchstart',function (e) { touchY = e.touches[0].clientY; },{passive:true});
  historyBox.addEventListener('touchmove',function (e) {
    if (follows && Math.abs(e.touches[0].clientY - touchY) > 4) setFollow(false);
  },{passive:true});
  historyBox.addEventListener('wheel',function () { if (follows) setFollow(false); },{passive:true});
  historyBox.addEventListener('keydown',function(e){if (/^(Arrow|Page|Home|End)/.test(e.key)) setFollow(false);});
  historyBox.onscroll = drawRows;
  byId('rows').onclick = function (ev) {
    var button = ev.target.closest('.eventRow');
    if (!button) return;
    focusedEvent = visibleRecords[Number(button.getAttribute('data-index'))];
    refreshEventDetail();
    sheets('detail',eventTag(focusedEvent));
  };
  function refreshEventDetail() {
    eventActions.autoGift(focusedEvent);
    var pastEnd = eventPosition(focusedEvent)>video.duration+.001;
    byId('detailJump').hidden = pastEnd || !isFinite(video.duration) || !mediaUrl;
    var meta = timeString(eventPosition(focusedEvent)) + '  ·  ' + recordAuthor(focusedEvent);
    if (focusedEvent.uidMatched) meta += ' '+AppLanguage.text('（来自本段同名互动）');
    var detailMeta=byId('detailMeta');
    detailMeta.dataset.userContent='';
    detailMeta.textContent = pastEnd ? AppLanguage.format('{0} · 片尾后，仅可查看记录',meta) : meta;
    eventActions.senderBadges(focusedEvent,detailMeta);
    byId('detailText').textContent = eventActions.description(focusedEvent);
    currentDetailText=focusedEvent.text;
    eventActions.actions(byId('detailTools'),focusedEvent);
  }
  document.addEventListener('replay-interaction-language-changed',function(){
    historySource=null;
    chooseFilter();
    if (focusedEvent && !byId('scrim').hidden && !byId('detailSheet').hidden) {
      refreshEventDetail();
      byId('sheetTitle').textContent=eventTag(focusedEvent);
    }
  });
  byId('timelineInfo').onclick = function () {
    focusedEvent=null;
    currentDetailText='';
    byId('detailTools').textContent='';
    byId('detailJump').hidden=true;
    var filename=make('span','',names.video);
    filename.setAttribute('data-user-content','');
    byId('detailMeta').textContent='';
    byId('detailMeta').appendChild(filename);
    byId('detailText').textContent=byId('fileTimeline').textContent;
    sheets('detail',AppLanguage.text('录像与配套文件时长'));
  };
  function updateTimelineNotice() {
    var duration=video.duration, lines=[];
    var count=0;
    if (duration>0 && isFinite(duration) && mediaUrl && previewAt===null) {
      count=records.length-countThrough(records,duration+.001);
      if (count) lines.push(AppLanguage.format('互动记录到 {0}，其中 {1} 条在片尾之后。',
        timeString(eventPosition(records[records.length-1])),count));
      var activeCues=cues;
      if (activeCues.length && activeCues[activeCues.length-1].end>duration+2)
        lines.push(AppLanguage.format('字幕记录到 {0}。',timeString(activeCues[activeCues.length-1].end)));
    }
    tailCount=count;
    if (!tailCount && archiveOpen) {
      archiveOpen=false;
      if (!browseAllWhenUnfollowed) setFollow(true);
    }
    windowStart=-1;
    updateArchiveControl();
    byId('timelineInfo').hidden=byId('fileTimeline').hidden=!lines.length;
    if (lines.length) {
      lines.unshift(AppLanguage.format('录像长 {0}。',timeString(duration)));
      lines.push(AppLanguage.text('播放和成片以录像时长为准，请核对是否还有其他分段。'));
    }
    var notice=lines.join(AppLanguage.current()==='en' ? ' ' : '');
    byId('fileTimeline').textContent=notice;
    if (!focusedEvent && !byId('scrim').hidden && !byId('detailSheet').hidden) {
      if (notice) {
        byId('sheetTitle').textContent=AppLanguage.text('录像与配套文件时长');
        byId('detailText').textContent=notice;
      } else closeSheet();
    }
  }
  document.addEventListener('replay-language-changed',updateTimelineNotice);
  byId('detailJump').onclick = function () {
    var target=focusedEvent ? eventPosition(focusedEvent) : null;
    if (target!==null && mediaUrl && isFinite(video.duration) && target<=video.duration+.001) {
      setFollow(true); commitSeek(target,true);
      play();
    }
    closeSheet();
  };
  function chooseFilter() {
    var key=filter+'\n'+historyQueryValue;
    if (historySource!==records || historyFilter!==key) {
      historySource=records; historyFilter=key;
      visibleRecords = filter==='all' && !historyTerms.length ? records : records.filter(function (e) {
        return (filter==='all' || e.type===filter) && eventActions.matches(e,historyTerms,'all');
      });
      resetRowHeights(); available = -1;
    }
    syncHistory(playhead(),true);
  }
  function setHistoryQuery(value) {
    var previous=historyTerms.length;
    historyQueryValue=value; historyTerms=eventActions.words(value);
    byId('historyQuery').value=value;
    byId('historyQueryClear').hidden=!value;
    if (!previous && historyTerms.length) {historyQueryWasFollowing=follows;setFollow(false);}
    else if (previous && !historyTerms.length) setFollow(historyQueryWasFollowing);
    historyBox.scrollTop=0; chooseFilter();
  }
  var historySearchTimer=0, historyInput=byId('historyQuery'), historyComposing=false, compositionEnter=false;
  byId('historySearchToggle').onclick=function(){
    var form=byId('historySearch'), opening=form.hidden;
    form.hidden=!opening;
    this.setAttribute('aria-expanded',String(opening));
    if (opening) byId('historyQuery').focus();
    else {
      clearTimeout(historySearchTimer);
      if (byId('historyQuery').value || historyQueryValue) setHistoryQuery('');
      this.focus();
    }
    windowStart=-1; drawRows();
  };
  function scheduleHistorySearch() {
    clearTimeout(historySearchTimer);
    if (!historyComposing) historySearchTimer=setTimeout(function(){setHistoryQuery(historyInput.value);},150);
  }
  function submitHistorySearch() {
    if (historyComposing || compositionEnter || document.activeElement!==historyInput) return;
    clearTimeout(historySearchTimer);
    if (historyInput.value!==historyQueryValue) setHistoryQuery(historyInput.value);
    historyInput.blur();
    if (window.PlayerWindow && PlayerWindow.hideKeyboard) PlayerWindow.hideKeyboard();
  }
  historyInput.addEventListener('compositionstart',function(){historyComposing=true;clearTimeout(historySearchTimer);});
  historyInput.addEventListener('compositionend',function(){historyComposing=false;scheduleHistorySearch();});
  historyInput.oninput=function(event){if (!event.isComposing) scheduleHistorySearch();};
  historyInput.onkeydown=function(event){
    if (event.key!=='Enter' && event.keyCode!==13) return;
    if (historyComposing || event.isComposing || event.keyCode===229) {
      // Let the IME accept the candidate. Its implicit form event can follow compositionend.
      compositionEnter=true;
      setTimeout(function(){compositionEnter=false;},0);
      return;
    }
    event.preventDefault();submitHistorySearch();
  };
  byId('historySearch').onsubmit=function(event){event.preventDefault();submitHistorySearch();};
  historyInput.addEventListener('search',function(){if (historyInput.value) submitHistorySearch();});
  byId('historyQueryClear').onclick=function(){clearTimeout(historySearchTimer);setHistoryQuery('');byId('historyQuery').focus();};
  var translationRefresh=0;
  var dirtyTranslations=new Set(), allTranslationsDirty=false;
  if (window.ReplayTranslate) ReplayTranslate.subscribe(function(text){
    if (focusedEvent && (!text || currentDetailText===text)) {
      var box=byId('detailTools').querySelector('.eventTranslation');
      var output=eventActions.translation(focusedEvent);
      if (box) {box.textContent=output;box.hidden=!output;}
      if (box && focusedEvent.type==='gift') byId('detailText').textContent=eventActions.description(focusedEvent);
    }
    if (text) dirtyTranslations.add(text);
    else allTranslationsDirty=true;
    if (translationRefresh) return;
    translationRefresh=setTimeout(function(){
      translationRefresh=0;
      if (historyTerms.length) {historyFilter='';chooseFilter();}
      else if (windowStart>=0) {
        var rows=byId('rows'), changed=false;
        for (var i=windowStart;i<windowEnd;i++) {
          if (!allTranslationsDirty && !dirtyTranslations.has(visibleRecords[i].text)) continue;
          rows.replaceChild(rowFor(i),rows.children[i-windowStart]);
          changed=true;
        }
        if (changed) {
          for (var j=0;j<rows.children.length;j++) measureRow(windowStart+j,rows.children[j].getBoundingClientRect().height);
          drawRows();
        }
      }
      dirtyTranslations.clear();allTranslationsDirty=false;
    },120);
  });
  byId('filters').onclick = function (e) {
    var btn = e.target.closest('button');
    if (!btn || !btn.hasAttribute('data-type')) return;
    var anchor = !follows && available>0 ? visibleRecords[Math.min(available-1,rowAt(historyBox.scrollTop))] : null;
    filter = btn.getAttribute('data-type');
    Array.prototype.forEach.call(this.querySelectorAll('[data-type]'),function (b) {
      b.classList.toggle('on',b === btn);
      b.setAttribute('aria-pressed',String(b === btn));
    });
    chooseFilter();
    if (archiveOpen) scrollToArchiveTail();
    else if (!follows) {
      var index = anchor ? Math.max(0,countThrough(visibleRecords,eventPosition(anchor))-1) : 0;
      historyBox.scrollTop=rowTop(Math.min(index,Math.max(0,available-1)));
      drawRows();
    }
  };

  function setSeekBuffer(background) {
    if (seekBuffer === background) return;
    seekBuffer = background;
    if (background) seekBar.style.setProperty('--seek-buffered-ranges',background);
    else seekBar.style.removeProperty('--seek-buffered-ranges');
  }
  function clearSeekBuffer() {setSeekBuffer('');}
  function ordinaryStream(){
    var online=activeOnlinePlayback();
    return !!(online && online.recording && onlinePageVisible() && !byId('onlinePlayer').hidden &&
      mediaUrl && /^http:\/\/127\.0\.0\.1:\d+\/replay-stream\//.test(mediaUrl));
  }
  var streamBuffer=window.createReplayBuffer(video,ordinaryStream,function(){
    var online=activeOnlinePlayback();
    return ordinaryStream() && !nativeVideo.active() && !video.paused && !video.seeking && !video.error &&
      !video.ended && video.readyState>=1 && video.currentTime>.05 && mediaState==='waiting' &&
      !pendingOpen && !playAfterImport && !frameProbe && !decoderResume && !audioHandoff &&
      !gesture && online.wantsPlay && !online.retrying && !online.failure && previewAt===null;
  },updateSeekBuffer,nativeVideo,adaptAv1,function(){return mediaState==='waiting';},function(){
    var online=activeOnlinePlayback();
    if(mediaState==='playing' && online && online.wantsPlay && !online.retrying && !online.failure &&
        !gesture && !pendingOpen && !playAfterImport && !frameProbe && !decoderResume && !audioHandoff &&
        previewAt===null && !document.hidden && !video.paused && !video.ended && !video.seeking && !video.error){
      recordBufferWait();
      playbackState('waiting');
    }
  });
  function effectiveDecoder(){
    var online=activeOnlinePlayback();
    return online && online.sessionDecoder || decoderMode;
  }
  function chooseForThisVideo(mode){
    var online=activeOnlinePlayback();
    if(!online || !ordinaryStream() || audioHandoff || previewAt!==null)return;
    syncDecoderSelector();
    var select=byId('decoderMode');
    if(select.disabled || (mode==='software' && !nativeVideo.canSelect(mediaUrl)))return;
    select.value=mode;
    changeDecoderMode(true);
  }
  byId('trySoftware').onclick=function(){chooseForThisVideo('software');};
  byId('retryWebView').onclick=function(){chooseForThisVideo('webview');};
  byId('dismissDecoder').onclick=function(){byId('av1Help').hidden=true;};
  byId('slowWebView').onclick=function(){chooseForThisVideo('webview');};
  function decoderAdvice(software){
    byId('softwareAdvice').hidden=byId('slowWebView').hidden=!software;
    byId('av1Advice').hidden=byId('trySoftware').hidden=software;
    byId('av1Help').hidden=false;
  }
  function recoverSoftwareSeek(){
    var job=nativeVideo.seekIntent(), online=activeOnlinePlayback();
    if(!job || !online || !ordinaryStream() || online.retrying || audioHandoff ||
        previewAt!==null || document.hidden || nativeVideo.decoder()!=='software')return false;
    chooseForThisVideo('webview');
    if(nativeVideo.active())return false;
    say('软件解码跳转未完成，已切换到 WebView。');
    return true;
  }
  video.addEventListener('replaysoftseekslow',function(){
    if(ordinaryStream() && !audioHandoff && previewAt===null){
      decoderAdvice(true);
      byId('softwareAdvice').textContent='软件解码跳转较慢，超时将自动切换到 WebView。';
    }
  });
  video.addEventListener('replaysoftseektimeout',recoverSoftwareSeek);
  video.addEventListener('replaysoftseekclear',function(){
    byId('av1Help').hidden=true;
    byId('softwareAdvice').textContent='软件解码等待较久，可以改用 WebView。';
  });
  function adaptAv1(automatic){
    if(automatic==='slow'){
      var entry=activeOnlinePlayback();
      if(entry && entry.wantsPlay && !entry.failure && !entry.retrying && !audioHandoff){
        decoderAdvice(true);
      }
      return;
    }
    var online=activeOnlinePlayback();
    if(!ordinaryStream() || !online.wantsPlay || online.softTried || online.failure ||
        online.retrying || document.hidden || video.paused || video.seeking || video.error ||
        video.ended || pendingOpen || playAfterImport || frameProbe || gesture || audioHandoff ||
        previewAt!==null || nativeVideo.decoder()==='software' || !nativeVideo.canSelect(mediaUrl))return;
    if(!automatic || effectiveDecoder()!=='auto' || nativeVideo.active()){
      if(!online.av1Offered){
        online.av1Offered=true;
        decoderAdvice(false);
      }
      return;
    }
    switchAv1Automatically();
  }
  function switchAv1Automatically(){
    var online=activeOnlinePlayback();
    if(!ordinaryStream() || effectiveDecoder()!=='auto' || !online.wantsPlay || online.softTried ||
        online.retrying || online.failure || document.hidden || video.paused || video.seeking ||
        video.error || video.ended || pendingOpen || playAfterImport || frameProbe || gesture ||
        decoderResume || audioHandoff || previewAt!==null || nativeVideo.active() ||
        !nativeVideo.canSelect(mediaUrl))return;
    var time=video.currentTime;
    if(!(time>.05 && video.duration-time>2))return;
    byId('av1Help').hidden=true;
    online.softTried=online.adaptive=true;
    online.softAt=time;
    if(!nativeVideo.start(mediaUrl,time,true,activeSpeed,'software')){online.adaptive=false;return;}
    video.classList.remove('hasFrame');
    byId('readyPoster').hidden=false;
    playbackState('waiting');
    syncDecoderSelector();
    say('正在启用软件解码…');
  }
  function updateSeekBuffer() {
    if (playbackSource!=='online' || !canSeek() || video.readyState<1 || !video.hasAttribute('src')) {
      clearSeekBuffer();
      return;
    }
    var duration=video.duration, ranges=ordinaryStream()?streamBuffer.ranges():video.buffered, stops=[];
    // Seeking or buffer eviction can leave gaps between playable spans.
    for (var i=0;i<ranges.length;i++) {
      var start=Math.max(0,ranges.start(i)), end=Math.min(duration,ranges.end(i));
      if (!(end>start)) continue;
      var left=Math.round(start/duration*100000)/1000+'%', right=Math.round(end/duration*100000)/1000+'%';
      stops.push('transparent '+left,'var(--seek-buffer) '+left,'var(--seek-buffer) '+right,'transparent '+right);
    }
    setSeekBuffer(stops.length ? 'linear-gradient(to right,'+stops.join(',')+')' : '');
  }
  function tick(force) {
    if (audioOnlyInBackground()) return;
    var t = playhead(), d = video.duration;
    var shown = gesture && gesture.mode === 'seek' ? gesture.target : t;
    var now=performance.now(), fast=speed>2 && !video.paused && !video.seeking && mediaState==='playing';
    // The drawing worker runs at display refresh. Only its media samples need
    // throttling. A WebView drawing on the main canvas gets every display tick.
    if (mediaUrl && !video.error && (force || overlaySeek ||
        (streamBuffer.pressure()?now-lastOverlayAt>=40:!fast || !overlay.separateDrawing() || now-lastOverlayAt>=32))) {
      var expectedAdvance=fast && !force ? Math.min(600,now-lastOverlayAt)*video.playbackRate/1000+.08 : 0;
      var motionRate=mediaState==='playing' && !video.paused && !video.seeking &&
        !document.hidden ? video.playbackRate : 0;
      overlay.render(t,expectedAdvance,fast,motionRate,video.paused && !frameProbe,overlaySeek);
      overlaySeek=false;lastOverlayAt=now;
    }
    if (presentation==='pip') return;
    if (!force && !(gesture && gesture.mode==='seek') && now-lastControlsAt<100) return;
    lastControlsAt=now;
    var shownSecond=Math.floor(shown);
    if (force || shownSecond!==lastSecond) {
      var label=timeString(shown);
      byId('now').textContent=label;
      seekBar.setAttribute('aria-valuetext',label);
      lastSecond=shownSecond;
    }
    if (isFinite(d) && d>0) {
      var progress=shown/d;
      seekBar.value=progress*1000;
      seekBar.style.setProperty('--progress',progress*100+'%');
    }
    if (force || !full || historyOpen) syncHistory(t,force===true);
  }
  function animate() {
    frame = 0; tick(false);
    scheduleAnimation();
  }
  function stopAnimation() {
    if(!frame)return;
    cancelAnimationFrame(frame);
    frame=0;
  }
  function scheduleAnimation() {
    if(frame || mediaState!=='playing' || video.paused || video.ended || audioOnlyInBackground())return;
    if (!overlay.hasVisibleData()) return;
    frame=requestAnimationFrame(animate);
  }
  function activeOnlinePlayback() {return playbackSource==='online' ? onlinePlayback : null;}
  function onlinePageVisible() {return !window.isOnlinePageVisible || window.isOnlinePageVisible();}
  function resumeOnlinePlayback() {
    var online=activeOnlinePlayback();
    if (!online || !online.wantsPlay || online.failure || audioHandoff || !mediaUrl ||
        !video.paused || video.error || previewAt!==null || document.hidden || !onlinePageVisible()) return;
    if (pendingOpen) playbackState('waiting');
    else play();
  }
  function play() {
    endFrameProbe(false);
    if (audioHandoff && (nativeOwnsAudio() || audioHandoff.restore)) {
      if (audioHandoff.restore) {
        var transfer=audioHandoff;
        transfer.restore.held=false;
        transfer.restore.resume=true;
        settleAudioReturn();
        watchAudioReturn(transfer);
      }
      return;
    }
    if (!mediaUrl || previewAt !== null || video.error) return;
    var online=activeOnlinePlayback();
    if (online) online.wantsPlay=true;
    if (pausedTarget!==null) {
      var target=pausedTarget; pausedTarget=null;
      if (Math.abs(video.currentTime-target)>.2) video.currentTime=target;
    }
    var attempt = ++playAttempt;
    syncCaptionTranslation();
    if (captionTranslation.start()) {
      playAfterImport=true;
      playbackState('waiting');
      updateSubtitleStatus();
      return;
    }
    var readingMessage='正在读取弹幕，完成后自动播放';
    if (importStatus.events.indexOf('读取中')===0 || window.ReplayEmotes && ReplayEmotes.pending()) {
      playAfterImport=true;
      playbackState('waiting');
      if (window.ReplayEmotes && ReplayEmotes.pending()) byId('waitEmotes').hidden=false;
      else say(readingMessage);
      return;
    }
    if (playAfterImport && byId('snack').dataset.message===readingMessage) byId('snack').hidden=true;
    playAfterImport=false;
    byId('waitEmotes').hidden=true;
    playbackState('waiting');
    var promise = video.play();
    if (promise && promise.catch) promise.catch(function (e) {
      if (attempt !== playAttempt) return;
      requestedPresentation='';
      if (online && e.name!=='AbortError') online.wantsPlay=false;
      syncPlaybackControls();
      playbackState('paused');
      if (e.name !== 'AbortError') say('播放失败，请检查视频编码或重新选择录像');
    });
  }
  function pausePlayback(keepOnlineIntent) {
    decoderResume=null;
    var online=activeOnlinePlayback();
    if (online && !keepOnlineIntent) online.wantsPlay=false;
    endFrameProbe(true);
    if (audioHandoff && !audioHandoff.pausedForAudio) leavePresentation(true);
    if (audioHandoff && audioHandoff.restore) audioHandoff.restore.resume=false;
    ++playAttempt; playAfterImport = false; requestedPresentation='';
    captionTranslation.pause();
    updateSubtitleStatus();
    syncPlaybackControls();
    byId('waitEmotes').hidden = true;
    video.pause(); playbackState('paused');
  }
  function togglePlay() {
    var online=activeOnlinePlayback();
    if (online && online.failure) {retryOnlinePlayback();return;}
    if (presentation==='normal' && audioHandoff && !audioHandoff.restore && audioHandoff.source==='online') {
      if (!audioHandoff.exitRequested) leavePresentation();
      return;
    }
    if (mediaState==='waiting' || playAfterImport || (!video.paused && !frameProbe)) pausePlayback(); else play();
  }
  function endFrameProbe(pause) {
    clearTimeout(pausedSeekTimer);pausedSeekTimer=0;
    var probe=frameProbe;
    if (!probe) return;
    frameProbe=null;clearTimeout(probe.timeout);
    if (pause) video.pause();
    video.muted=probe.muted;
    video.playbackRate=probe.rate;
  }
  function completePausedSeek() {
    clearTimeout(pausedSeekTimer);
    if (nativeVideo.active() || decoderResume) return;
    if (!video.paused || !video.seeking || document.hidden || previewAt!==null || !mediaUrl || frameProbe || nativeOwnsAudio()) return;
    // A paused seek normally completes by itself. Some Android decoders only produce
    // the requested frame after starting. Keep sound and transport paused until it lands.
    pausedSeekTimer=setTimeout(function(){
      pausedSeekTimer=0;
      if (decoderResume || !video.paused || !video.seeking || document.hidden || video.error || previewAt!==null || !mediaUrl || nativeOwnsAudio()) return;
      var probe={muted:video.muted,rate:video.playbackRate};
      frameProbe=probe;video.muted=true;
      // Limit the distance travelled while the old decoder acknowledges pause().
      try {video.playbackRate=.0625;} catch (ignored) {}
      probe.timeout=setTimeout(function(){if(frameProbe===probe)endFrameProbe(true);},30000);
      var decoding=video.play();
      if (decoding && decoding.catch) decoding.catch(function(){if(frameProbe===probe)endFrameProbe(true);});
    },800);
  }
  function showDecodedFrame() {
    if (!nativeVideo.firstFrame()) return;
    if (!mediaUrl || previewAt!==null || video.error || video.readyState<2 || video.seeking) return;
    video.classList.add('hasFrame'); byId('readyPoster').hidden = true;
  }
  function reportMediaState(force) {
    if (audioHandoff || !window.PlayerWindow || !PlayerWindow.reportMediaState) return;
    var state=!mediaUrl || previewAt!==null ? 'empty' : video.error ? 'error' : video.ended ? 'ended' :
      mediaState==='waiting' ? 'buffering' : mediaState==='playing' && !video.paused ? 'playing' : 'paused';
    var title=state==='empty' ? '' : names.video || AppLanguage.text('Bilirec 播放器'), now=Date.now();
    if (!force && state===lastReportedState && title===lastReportedTitle &&
        (state!=='playing' || now-lastReportTime<5000)) return;
    lastReportedState=state; lastReportedTitle=title; lastReportTime=now;
    PlayerWindow.reportMediaState(state,title,playhead(),isFinite(video.duration) ? video.duration : 0,
      video.playbackRate || 1,video.videoWidth || 0,video.videoHeight || 0);
  }
  function playbackState(state) {
    clearTimeout(bufferingTimer);bufferingTimer=0;
    if (frameProbe && state!=='paused') return;
    var playing = state==='playing', waiting = state==='waiting';
    if (playing && (video.paused || video.ended || video.seeking || video.error || video.readyState<2 || previewAt!==null)) return;
    if (playing) {
      showDecodedFrame();
      setPlaybackStarted(true);
    }
    mediaState = state;
    syncPlaybackControls();
    byId('readyHint').textContent = waiting ? (playAfterImport ? '正在准备弹幕，完成后播放' : '正在载入录像…') : '双击播放 · 左右滑动快进快退 · 长按 2×';
    if (window.PlayerWindow) PlayerWindow.playing(playing);
    if (!playing) {stopAnimation();resetSpeedSample();}
    if (state==='paused')lastSpeedStall=-Infinity;
    if (playing) scheduleAnimation();
    tick(true);
    if (!audioOnlyInBackground()) revealControls();
    reportMediaState(false);
    if (playing) enterRequestedPresentation();
  }
  function revealControls() {
    document.body.classList.remove('hideControls');
    fitCaptionToControls();
    clearTimeout(chromeTimer);
    if (full && mediaState==='playing' && byId('scrim').hidden) chromeTimer = setTimeout(function () {
      document.body.classList.add('hideControls');
      fitCaptionToControls();
    },3000);
  }
  function fitCaptionToControls() {
    var pixels=0;
    if (full && presentation!=='pip' && !document.body.classList.contains('hideControls')) {
      pixels=Math.max(0,byId('overlay').getBoundingClientRect().bottom-byId('transport').getBoundingClientRect().top);
    }
    overlay.setControlInset(pixels);
  }
  function setFull(on) {
    if (full!==on) endGesture(true);
    full = on;
    document.body.classList.toggle('full',on);
    if (!on) {
      window.replayFullscreenLevels.open(false);
      window.replayFullscreenLevels.end(true);
    }
    syncPresentationButton();
    byId('fullscreenBack').hidden = !on;
    byId('full').title = on ? '退出全屏' : '全屏';
    byId('full').setAttribute('aria-label',on ? '退出全屏' : '全屏');
    if (window.PlayerWindow) PlayerWindow.fullscreen(on);
    revealControls(); resizePlayer();
    requestAnimationFrame(resizePlayer);
  }
  function setHistoryOpen(on) {
    historyOpen = on;
    document.body.classList.toggle('historyOpen',on);
    byId('historyToggle').setAttribute('aria-expanded',String(on));
    byId('historyToggle').setAttribute('aria-label',on ? '收起右侧弹幕区' : '展开右侧弹幕区');
    revealControls(); resizePlayer();
  }
  byId('historyToggle').onclick = function () {setHistoryOpen(!historyOpen);};
  byId('closeHistory').onclick = function () {setHistoryOpen(false);byId('historyToggle').focus();};
  byId('full').onclick = function () { setFull(!full); };
  byId('fullscreenBack').onclick = function () { setFull(false); byId('full').focus(); };
  byId('play').onclick = togglePlay;
  byId('skipStageEmotes').onclick=function(){byId('emoteAction').click();};
  var tapZone = byId('tapZone'), holdTimer = 0, gesture = null, pendingTap = null;
  var ignoreMouseUntil = 0;
  byId('resetCaption').onclick = function () {applyOptions({subtitleX:.5,subtitleY:.96},true);say('字幕已恢复到底部居中');};
  function cancelTap() {
    if (pendingTap) clearTimeout(pendingTap.timer);
    pendingTap = null;
  }
  function toggleControls() {
    if (document.body.classList.contains('hideControls')) revealControls();
    else {
      clearTimeout(chromeTimer);
      document.body.classList.add('hideControls');
      fitCaptionToControls();
    }
  }
  function tap(x,y) {
    if (pendingTap && Date.now()-pendingTap.at <= 300 &&
        Math.abs(x-pendingTap.x)<44 && Math.abs(y-pendingTap.y)<44) {
      cancelTap(); togglePlay(); revealControls(); return;
    }
    cancelTap();
    pendingTap = {at:Date.now(),x:x,y:y,timer:setTimeout(function () {
      pendingTap = null; toggleControls();
    },300)};
  }
  function canSeek() {return !!mediaUrl && previewAt === null && !video.error && isFinite(video.duration) && video.duration>0;}
  function disableSeeking(disabled) {
    byId('seek').disabled = byId('back5').disabled = byId('ahead5').disabled = disabled;
  }
  function clampTime(t) {return Math.min(video.duration,Math.max(0,t));}
  function commitSeek(t,keepBrowsing) {
    if (nativeOwnsAudio() || !canSeek()) return;
    if (audioHandoff && audioHandoff.restore) {
      audioHandoff.restore.time=t; audioHandoff.restore.seekAttempts=0; settleAudioReturn(); return;
    }
    var paused=(video.paused) || !!frameProbe, target=clampTime(t);
    endFrameProbe(true);
    pausedTarget=paused ? target : null;
    video.currentTime = target;
    if (!keepBrowsing || follows) setFollow(true);
    tick(true); revealControls();
  }
  byId('back5').onclick = function () {commitSeek(playhead()-5);};
  byId('ahead5').onclick = function () {commitSeek(playhead()+5);};
  function startGesture(x,y,touch) {
    if (gesture) endGesture(true);
    if (!mediaUrl || previewAt !== null) return;
    var line = byId('overlay').querySelector('.br-caption span'), box = line && line.getBoundingClientRect();
    var caption = box && box.width>0 && x>=box.left-5 && x<=box.right+5 && y>=box.top-5 && y<=box.bottom+5;
    gesture = {x:x,y:y,mode:'tap',caption:caption,touch:touch,wasPaused:video.paused || !!frameProbe,startTime:playhead()};
    if (caption) {
      var host = byId('overlay').getBoundingClientRect(), bounds = line.parentNode.getBoundingClientRect();
      gesture.anchorX = ((bounds.left+bounds.right)/2-host.left)/host.width;
      gesture.anchorY = (bounds.bottom-host.top)/host.height;
    }
    if (caption) return;
    holdTimer = setTimeout(function () {
      if (!gesture || gesture.mode!=='tap' || video.ended || video.readyState<1) return;
      cancelTap(); gesture.mode = 'hold';
      endFrameProbe(true);video.playbackRate = 2; byId('holdSpeed').hidden = false;
      if (video.paused || frameProbe) play();
    },420);
  }
  function moveGesture(x,y) {
    if (!gesture) return;
    var dx=x-gesture.x, dy=y-gesture.y;
    if (gesture.mode==='tap') {
      if (Math.max(Math.abs(dx),Math.abs(dy))<9) return;
      clearTimeout(holdTimer); cancelTap();
      if (gesture.caption) gesture.mode = 'caption';
      else if (Math.abs(dx)>Math.abs(dy)*1.2 && canSeek()) gesture.mode = 'seek';
      else if (full && presentation==='normal' && gesture.touch && Math.abs(dy)>Math.abs(dx)*1.2 &&
          window.replayFullscreenLevels.begin(gesture.x,stage.getBoundingClientRect())) gesture.mode = 'level';
      else gesture.mode = 'ignore';
    }
    if (gesture.mode==='caption') {
      var box = byId('overlay').getBoundingClientRect();
      if (!box.width || !box.height) return;
      options.subtitleX = Math.min(.96,Math.max(.04,gesture.anchorX+dx/box.width));
      options.subtitleY = Math.min(.98,Math.max(.10,gesture.anchorY+dy/box.height));
      overlay.positionCaption(options.subtitleX,options.subtitleY);
    } else if (gesture.mode==='seek') {
      var seconds = dx / Math.max(1,stage.clientWidth) * Math.min(120,video.duration);
      gesture.target = clampTime(gesture.startTime+seconds);
      var moved = Math.round(gesture.target-gesture.startTime);
      byId('seekFeedback').textContent = timeString(gesture.target)+'  ('+(moved>=0?'+':'−')+Math.abs(moved)+' 秒)';
      byId('seekFeedback').hidden = false;
      tick(false);
    } else if (gesture.mode==='level') window.replayFullscreenLevels.move(dy);
  }
  function endGesture(cancelled) {
    clearTimeout(holdTimer);
    if (cancelled) cancelTap();
    if (!gesture) return;
    var last = gesture;
    gesture = null;
    if (last.mode==='hold') {
      video.playbackRate = activeSpeed;
      byId('holdSpeed').hidden = true;
      if (last.wasPaused) pausePlayback();
    } else if (last.mode==='caption') {
      applyOptions(options,true);
    } else if (last.mode==='seek') {
      byId('seekFeedback').hidden = true;
      if (cancelled) tick(true);
      else commitSeek(last.target);
    } else if (last.mode==='level') window.replayFullscreenLevels.end(cancelled);
    else if (last.mode==='tap' && !cancelled) tap(last.x,last.y);
  }
  tapZone.addEventListener('touchstart',function(e) {
    if (e.touches.length===1) startGesture(e.touches[0].clientX,e.touches[0].clientY,true);
    else endGesture(true);
  },false);
  tapZone.addEventListener('touchmove',function(e) {
    if (gesture && e.touches.length===1) {e.preventDefault();moveGesture(e.touches[0].clientX,e.touches[0].clientY);}
  },{passive:false});
  tapZone.addEventListener('touchend',function(e) {
    if (gesture && e.changedTouches.length) moveGesture(e.changedTouches[0].clientX,e.changedTouches[0].clientY);
    e.preventDefault(); ignoreMouseUntil=Date.now()+600; endGesture(false);
  },false);
  tapZone.addEventListener('touchcancel',function(){endGesture(true);});
  tapZone.oncontextmenu = function(e){e.preventDefault();};
  tapZone.onmousedown = function(e){if(e.button===0 && Date.now()>=ignoreMouseUntil) startGesture(e.clientX,e.clientY);};
  window.addEventListener('mousemove',function(e){if(Date.now()>=ignoreMouseUntil)moveGesture(e.clientX,e.clientY);});
  window.addEventListener('mouseup',function(e){if(e.button===0 && gesture && Date.now()>=ignoreMouseUntil){moveGesture(e.clientX,e.clientY);endGesture(false);}});
  window.addEventListener('blur',function(){endGesture(true);});
  document.addEventListener('visibilitychange',function(){if(document.hidden) {endGesture(true);endFrameProbe(true);}});
  tapZone.onclick = function(e){if(e.detail===0 && Date.now()>=ignoreMouseUntil)toggleControls();};
  byId('seek').oninput = function () {
    commitSeek(this.value / 1000 * video.duration);
  };
  ['progress','loadeddata','durationchange','timeupdate','seeking','seeked'].forEach(function (event) {
    video.addEventListener(event,updateSeekBuffer);
  });
  ['loadstart','emptied','error'].forEach(function (event) {
    video.addEventListener(event,clearSeekBuffer);
  });
  video.addEventListener('play',function(){if(!video.paused) playbackState('waiting');});
  video.addEventListener('playing',function(){
    if (audioHandoff && audioHandoff.restore) {settleAudioReturn();return;}
    if(mediaState==='playing'){
      clearTimeout(bufferingTimer);bufferingTimer=0;scheduleAnimation();return;
    }
    playbackState('playing');
  });
  function waitForData() {
    if(video.paused || video.ended || video.error || mediaState==='waiting')return;
    if(video.seeking || mediaState!=='playing'){playbackState('waiting');return;}
    if(bufferingTimer)return;
    var at=video.currentTime;
    bufferingTimer=setTimeout(function confirmWait(){
      bufferingTimer=0;
      if(video.paused || video.ended || video.error || mediaState!=='playing')return;
      if(video.currentTime>at+.01){
        if(video.readyState<3){at=video.currentTime;bufferingTimer=setTimeout(confirmWait,300);}
        return;
      }
      recordBufferWait();playbackState('waiting');
    },300);
  }
  video.addEventListener('waiting',waitForData);
  video.addEventListener('stalled',function(){if(video.readyState<3)waitForData();});
  video.addEventListener('seeking',function(){
    overlaySeek=true;
    resetSpeedSample();lastSpeedStall=-Infinity;
    if (video.paused && !decoderResume && !frameProbe && !audioHandoff) pausedTarget=video.currentTime;
    lastProgressTime=video.currentTime;waitForData();tick(false);completePausedSeek();
  });
  video.addEventListener('seeked',function(){
    if (!video.seeking) endFrameProbe(true);
    lastProgressTime=video.currentTime; showDecodedFrame(); tick(true); reportMediaState(true);
    settleAudioReturn();resumeDecoderSwitch();
  });
  video.addEventListener('canplay',function(){
    if (nativeVideo.active()) showDecodedFrame();
    settleAudioReturn();resumeDecoderSwitch();
  });
  video.addEventListener('ratechange',function(){
    scheduleAnimation();reportMediaState(true);
  });
  video.addEventListener('loadeddata',function(){
    if (nativeVideo.active()) {showDecodedFrame();tick(true);}
  });
  video.addEventListener('timeupdate',function(){
    if (decoderResume && !pendingOpen && !video.paused && !video.seeking &&
        video.currentTime>decoderResume.time+.12) decoderResume=null;
    if (effectiveDecoder()==='auto' && nativeVideo.observe() && switchNativeDecoder()) return;
    if (audioHandoff && audioHandoff.restore) settleAudioReturn();
    if (mediaState==='waiting' && !video.paused && !video.seeking && video.readyState>=3 &&
        video.currentTime>lastProgressTime+.01) playbackState('playing');
    lastProgressTime=video.currentTime; sampleHighSpeed();tick(false);scheduleAnimation();reportMediaState(false);
    if(!byId('speedSheet').hidden)showSpeedStats();
  });
  video.addEventListener('pause',function(){
    if (decoderResume && !video.error && !video.ended) return;
    if (audioHandoff && audioHandoff.restore && audioHandoff.restore.resume && !audioHandoff.restore.held) return;
    if (video.paused && !playAfterImport) playbackState('paused');
  });
  video.addEventListener('ended',function(){
    if (!video.ended || audioHandoff) return;
    var online=activeOnlinePlayback();
    if (online) online.wantsPlay=false;
    playbackState('paused');leavePresentation();
  });
  video.ondurationchange = function () {
    updateTimelineNotice();
    if (previewAt !== null) return;
    byId('end').textContent = timeString(isFinite(video.duration) ? video.duration : 0);
    disableSeeking(!canSeek());
  };
  video.onloadedmetadata = function () {
    if (previewAt!==null || !mediaUrl || video.error || video.readyState<1) return;
    video.playbackRate = activeSpeed;
    resetSpeedStats();
    byId('play').disabled = false; video.ondurationchange(); resizePlayer(); tick(true);
    syncPresentationButton(); reportMediaState(true);
    if (audioHandoff && audioHandoff.restore) {settleAudioReturn();return;}
    var entry = pendingOpen;
    pendingOpen = null;
    if (entry) {
      if (entry.time>0 && isFinite(video.duration)) {
        if (!entry.nativePositioned) video.currentTime = Math.min(entry.time,video.duration);
        if (entry.time>video.duration+.25) say('这条记录在所选录像的片尾之后，请核对录像分段。');
      }
      if (!decoderResume && playbackSource==='local' && entry.start && entry.playAttempt===playAttempt &&
          !document.hidden && !byId('localPage').hidden) play();
    }
    if (decoderResume) resumeDecoderSwitch();
    else resumeOnlinePlayback();
  };
  function showVideoFailure(message) {
    var online=activeOnlinePlayback(), retry=byId('retryOnlineVideo');
    byId('videoErrorText').textContent=message;
    byId('videoError').hidden=false;
    byId('readyPoster').hidden=true;
    byId('av1Help').hidden=true;
    byId('retryWebView').hidden=!(online && !online.retrying && nativeVideo.decoder()==='software' && ordinaryStream());
    retry.hidden=!online;
    retry.disabled=!!(online && online.retrying);
    retry.textContent=retry.disabled ? '正在重新连接…' : '重试播放';
    byId('play').disabled=!online || retry.disabled;
    disableSeeking(true);
    syncPresentationButton();
    revealControls();
  }
  function retryOnlinePlayback() {
    var online=activeOnlinePlayback();
    if (!online || !online.failure || online.retrying) return;
    var time=online.failure.time, recording=online.recording;
    online.retrying=true;
    online.wantsPlay=true;
    showVideoFailure('正在重新连接这段录像…');
    var refresh=recording && recording.path && recording.sourceId && window.replayStationRequest;
    var request=refresh ? refresh('play',{path:recording.path,sourceId:recording.sourceId},null,15000) :
      Promise.resolve({url:mediaUrl});
    request.then(function (result) {
      if (onlinePlayback!==online) return;
      if (!result || !/^https?:[/][/]/i.test(result.url || '')) throw new Error('未取得录像地址');
      online.retrying=false;
      online.failure=null;
      if (activeOnlinePlayback()===online) loadVideo(result.url,time,online.wantsPlay,true);
      else if (savedOnline) {
        savedOnline.url=result.url;
        savedOnline.time=time;
      }
    }).catch(function (error) {
      if (onlinePlayback!==online) return;
      online.retrying=false;
      online.wantsPlay=false;
      online.failure={time:time,message:'重试连接失败。'+(error.message || '请再试一次。')};
      if (activeOnlinePlayback()===online) showVideoFailure(online.failure.message);
    });
  }
  byId('retryOnlineVideo').onclick=retryOnlinePlayback;
  function syncDecoderSelector() {
    var select=byId('decoderMode'), state=byId('decoderState'), online=activeOnlinePlayback();
    var available=nativeVideo.canSelect(mediaUrl);
    select.value=effectiveDecoder();
    select.disabled=!!audioHandoff || !mediaUrl || !!(online && online.retrying);
    select.options[2].disabled=select.options[3].disabled=!available;
    var failed=!!video.error || !!(online && online.failure);
    var label=audioHandoff ? '正在切换播放模式' :
      failed ? '播放失败，可改用其他解码方式' :
      !nativeVideo.active() && !available && (effectiveDecoder()==='system' || effectiveDecoder()==='software') ? '此录像当前使用 WebView 播放' :
      nativeVideo.decoder()==='software' ? '当前使用软件解码' :
      nativeVideo.decoder()==='system' ? '当前使用系统解码' : '当前使用 WebView 播放';
    if (state.dataset.status!==label) {
      state.dataset.status=label;
      state.textContent=label;
    }
  }
  function openDecoderSource(url,time,playing,restoreNative) {
    var pinned=effectiveDecoder()==='system' || effectiveDecoder()==='software';
    if ((pinned || (restoreNative && effectiveDecoder()==='auto')) && nativeVideo.canSelect(url) &&
        nativeVideo.start(url,time || 0,!!playing,activeSpeed,effectiveDecoder())) {
      if (pendingOpen) pendingOpen.nativePositioned=true;
      return;
    }
    var muted=video.muted;
    video.preload=ordinaryStream()?'auto':'metadata';
    video.src=url;
    video.load();
    video.muted=muted;
  }
  function resumeDecoderSwitch() {
    if (!decoderResume || decoderResume.url!==mediaUrl || pendingOpen || audioHandoff ||
        previewAt!==null || document.hidden || nativeVideo.active() || video.error ||
        video.ended || video.readyState<1 || !video.paused || playAfterImport) return;
    if (playbackSource==='online' ? !onlinePageVisible() : byId('localPage').hidden) return;
    pausedTarget=null;
    play();
  }
  function decoderPlaybackIntent() {
    var online=activeOnlinePlayback();
    var run=pendingOpen ? pendingOpen.start && pendingOpen.playAttempt===playAttempt :
      playAfterImport || (!frameProbe && (!video.paused || mediaState==='playing' || mediaState==='waiting')) || !!(online && online.wantsPlay);
    var time=pendingOpen ? pendingOpen.time : online && online.failure ? online.failure.time : playhead();
    if (!time && video.error) time=lastProgressTime || 0;
    if ((!pendingOpen || !pendingOpen.time) && nativeVideo.replayOpening(time)) time=0;
    return {time:time,start:!!run};
  }
  function changeDecoderMode(temporary) {
    var select=byId('decoderMode'), mode=select.value, online=activeOnlinePlayback();
    if (select.disabled || (mode===effectiveDecoder() && !(temporary===true && nativeVideo.active() && mode==='webview')) || !mediaUrl || previewAt!==null ||
        ['auto','webview','system','software'].indexOf(mode)<0) return;
    var intent=decoderFailure || decoderPlaybackIntent();
    if (decoderResume) intent.start=true;
    var failed=!!video.error || !!(online && online.failure);
    if(temporary===true && online && !failed && !pendingOpen && video.currentTime>0)intent.time=video.currentTime;
    if(temporary===true && failed && online && online.failure)
      intent={time:online.failure.time,start:true};
    var seekJob=nativeVideo.seekIntent();
    if(seekJob && online && mode==='webview'){
      intent={time:seekJob.time,start:seekJob.start};
      online.softTried=true;
    }
    byId('av1Help').hidden=true;
    if(online){
      online.adaptive=false;
      online.sessionDecoder=temporary===true?mode:null;
      if(mode==='software')online.softTried=true;
    }
    if(temporary!==true){
      decoderMode=mode;
      try { localStorage.setItem('replay.decoderMode',mode); } catch (unavailable) {}
    }
    if (!failed && !nativeVideo.active() && (mode==='auto' || mode==='webview')) {
      syncDecoderSelector();
      return;
    }
    if (online) {
      online.failure=null;
      online.wantsPlay=intent.start;
    }
    decoderFailure=null;
    decoderResume=intent.start && (mode==='auto' || mode==='webview') ? {url:mediaUrl,time:intent.time} : null;
    endFrameProbe(true);
    pausedTarget=null;
    pendingOpen={time:intent.time,start:intent.start,playAttempt:++playAttempt};
    overlaySeek=true;
    byId('videoError').hidden=true;
    byId('readyPoster').hidden=false;
    video.classList.remove('hasFrame');
    openDecoderSource(mediaUrl,intent.time,intent.start && !playAfterImport && !document.hidden);
    playbackState(intent.start ? 'waiting' : 'paused');
    syncPresentationButton();
  }
  function switchNativeDecoder() {
    if (!mediaUrl || previewAt!==null || audioHandoff || !nativeVideo.canStart(mediaUrl)) return false;
    var run=!pendingOpen && (!video.paused || (mediaState==='waiting' && !playAfterImport));
    var time=pendingOpen ? pendingOpen.time : playhead();
    if ((!pendingOpen || !pendingOpen.time) && nativeVideo.replayOpening(time)) time=0;
    endFrameProbe(true);
    video.classList.remove('hasFrame');
    byId('readyPoster').hidden=false;
    if (!nativeVideo.start(mediaUrl,time,run,activeSpeed)) return false;
    decoderResume=null;
    if (pendingOpen && nativeVideo.canSelect(mediaUrl)) pendingOpen.nativePositioned=true;
    if (run) playbackState('waiting');
    syncDecoderSelector();
    say('正在切换到系统解码…');
    return true;
  }
  video.addEventListener('replaydecoderchange',function(){
    if (nativeVideo.decoder()!=='software' || video.error) return;
    video.classList.remove('hasFrame');
    byId('readyPoster').hidden=false;
    syncDecoderSelector();
    say('正在启用软件解码…');
  });
  video.onerror = function () {
    if (previewAt !== null || !mediaUrl || !video.error || nativeOwnsAudio()) return;
    if(recoverSoftwareSeek())return;
    var adaptive=activeOnlinePlayback();
    // Android can cancel even the loopback GET on a network change. Reopen
    // the same local ticket only when the MP4 header and playback time remain.
    if(adaptive && adaptive.wantsPlay && !nativeVideo.active() && video.error.code===2 &&
        !pendingOpen && !adaptive.failure && !adaptive.retrying && ordinaryStream()){
      var localTime=video.currentTime || lastProgressTime || 0;
      if(streamBuffer.canReopen(localTime) && (!adaptive.reopenedAt || Date.now()-adaptive.reopenedAt>15000)){
        adaptive.reopenedAt=Date.now();
        loadVideo(mediaUrl,localTime,true,true);
        return;
      }
    }
    if(adaptive && adaptive.adaptive && effectiveDecoder()==='auto' && nativeVideo.decoder()==='software'){
      adaptive.adaptive=false;
      var resumeAt=nativeVideo.firstFrame()?video.currentTime:adaptive.softAt;
      loadVideo(mediaUrl,resumeAt,adaptive.wantsPlay,true);
      return;
    }
    var decoderError=video.error.code===3 || video.error.code===4;
    if (effectiveDecoder()==='auto' && decoderError && switchNativeDecoder()) return;
    decoderFailure=decoderPlaybackIntent();
    var reason=video.error.reason || '';
    var softFailure=/^software_audio/.test(reason)?'软件解码的音轨准备或播放失败。':
      /^software_video_(range|read|packet|source)/.test(reason)?'软件解码读取录像数据失败。':
      reason==='software_video_timeout'?'软件解码等待画面超时。':
      reason==='software_video_track'?'软件解码无法打开视频轨道。':'软件解码无法显示这段录像的画面。';
    var systemFailure=nativeVideo.decoder()==='software' ? softFailure :
      nativeVideo.active() ? '系统解码无法显示这段录像的画面。请检查设备是否支持该视频编码。' : '';
    var online=activeOnlinePlayback();
    if (online && online.failure) return;
    if (online) {
      online.failure={time:pendingOpen ? pendingOpen.time : playhead() || lastProgressTime || 0,
        message:systemFailure || '在线录像读取失败。可从中断处重试，或返回列表下载后播放。'};
    } else setPlaybackStarted(false);
    pendingOpen=null;
    pausePlayback();
    leavePresentation(true);
    video.classList.remove('hasFrame');
    var outputFailed = (video.error.code === 3 || video.error.code === 4) && video.duration > 0;
    showVideoFailure(systemFailure || (online ? online.failure.message : outputFailed ?
      '已读取录像信息，但系统播放器未能播放音视频。请检查声音输出设备后重试，并确认手机支持这段录像的编码。' :
      '这段录像无法播放，请确认设备支持录像的编码，或通过「打开文件」选择其他录像。'));
    if (full && !online) setFull(false);
  };
  function updateLabels() {
    byId('quickSubs').hidden = playbackSource !== 'local';
    byId('quickSubs').textContent = names.subs ? '更换字幕' : '添加字幕';
    byId('videoLabel').textContent = names.video || '选择 MP4、FLV、fMP4、TS 等录像';
    byId('eventsLabel').textContent = importStatus.events || (names.events ? names.events + ' · ' + records.length + ' 条' : '选择 JSONL 或 XML');
    byId('subsLabel').textContent = importStatus.subs || (names.subs ? names.subs + ' · ' + cues.length + ' 条' : '选择 VTT 或 SRT');
    byId('clearEvents').hidden = !names.events;
    byId('clearSubs').hidden = !names.subs;
    updateSubtitleStatus();
  }
  function updateSubtitleStatus() {
    var job=captionTranslation.current(),phase=job && job.phase;
    var showProgress=phase==='working' || (phase==='reading' && playAfterImport);
    var progressText=phase==='working' ? AppLanguage.format('正在翻译字幕 · {0}/{1}',job.done,job.total) : '正在读取字幕…';
    byId('captionPrep').hidden=!showProgress;
    if (showProgress) byId('captionPrepStatus').textContent=progressText;
    var text = !options.subtitles || !cues.length ? '当前无字幕' : phase==='failed' ? '字幕翻译失败 · 使用原文' :
      phase==='translated' ? '当前字幕：已翻译' : '当前字幕：已加载';
    var label = playbackSource==='online' ? onlineSubtitleStatus : subtitleStatus;
    if (label.textContent!==text) label.textContent = text;
    byId('retryCaptionsLocal').hidden=playbackSource!=='local' || phase!=='failed';
    byId('retryCaptionsOnline').hidden=playbackSource!=='online' || phase!=='failed';
  }
  function syncCaptionTranslation() {
    return captionTranslation.select(subtitleSource,cues,importStatus.subs.indexOf('读取中')===0,options.subtitles);
  }
  function shownCues() {
    var job=captionTranslation.current();
    return job && job.raw===cues ? job.display : cues;
  }
  function captionTranslationChanged(ready) {
    updateSubtitleStatus();
    if (ready) {
      overlay.setCaptions(shownCues());
      tick(true);
      resumeRequestedPlay();
    }
  }
  byId('skipCaptionPrep').onclick=captionTranslation.skip;
  byId('retryCaptionsOnline').onclick=byId('retryCaptionsLocal').onclick=captionTranslation.retry;
  function refreshCaptionLanguage() {
    if (!syncCaptionTranslation()) return;
    if (!video.paused && !video.ended) captionTranslation.start();
    captionTranslationChanged(true);
  }
  document.addEventListener('replay-interaction-language-changed',refreshCaptionLanguage);
  if (window.ReplayTranslate) ReplayTranslate.subscribe(function(text) {
    if (text===null) refreshCaptionLanguage();
  });
  function fileIdentity(file) {
    return JSON.stringify([file.name,file.size,file.lastModified]);
  }
  function syncSubtitleOffset() {
    var scope = subtitleSource && cues.length ?
      'subtitleOffset.'+JSON.stringify([subtitleSource,'companion:'+subtitleFile]) : '';
    if (scope===offsetScope) return;
    var value=0;
    if (scope) {
      try {value=Number(localStorage.getItem(scope));} catch (error) {}
    }
    offsetScope=scope;
    options.subtitleOffset=Number.isFinite(value) && Math.abs(value)<=30 ? value : 0;
    overlay.setOptions({subtitleOffset:options.subtitleOffset});
    if (window.replayShowSubtitleOffset) window.replayShowSubtitleOffset(options.subtitleOffset);
  }
  function saveSubtitleOffset(value) {
    if (!offsetScope) return;
    try {
      if (value) localStorage.setItem(offsetScope,String(value));
      else localStorage.removeItem(offsetScope);
    } catch (error) {}
  }
  function dataChanged() {
    syncCaptionTranslation();
    if (!video.paused && !video.ended) captionTranslation.start();
    syncSubtitleOffset();
    updateLabels(); updateTimelineNotice(); if(window.ReplayEmotes) ReplayEmotes.prepare(records);
    overlay.setData(records,shownCues()); chooseFilter(); tick(true);
    byId('waitEmotes').hidden=!(playAfterImport && window.ReplayEmotes && ReplayEmotes.pending());
    resumeRequestedPlay();
  }
  function resumeRequestedPlay() {
    if (activeOnlinePlayback() && presentation==='normal' && !onlinePageVisible()) return;
    if(playAfterImport && (!document.hidden || presentation==='audio' || presentation==='pip') &&
        importStatus.events.indexOf('读取中')!==0 && (!window.ReplayEmotes || !ReplayEmotes.pending())) play();
  }
  window.replayEmotesChanged=function(ready){
    byId('waitEmotes').hidden=!(playAfterImport && window.ReplayEmotes && ReplayEmotes.pending());
    overlay.refreshChat(); windowStart=-1; drawRows(); tick(true);
    if(ready) resumeRequestedPlay();
  };
  window.replayStartTextPreview=function(){if(mediaUrl && video.paused && previewAt===null)play();};
  document.addEventListener('visibilitychange',function(){
    if(!document.hidden){settleAudioReturn();watchAudioReturn(audioHandoff);resumeRequestedPlay();resumeOnlinePlayback();}
  });
  function clearSlot(kind) {
    revisions[kind]++;
    importStatus[kind] = '';
    names[kind] = '';
    if (kind === 'events') {
      records = [];
      if (playbackSource === 'local') localXmlSource = null;
    } else {cues = []; subtitleFile='';}
  }
  byId('clearEvents').onclick = function () { clearSlot('events'); dataChanged(); };
  byId('clearSubs').onclick = function () {
    clearSlot('subs');
    dataChanged();
  };
  function setPlaybackStarted(started) {
    if (document.body.classList.contains('playbackStarted')===started) return;
    document.body.classList.toggle('playbackStarted',started);
    requestAnimationFrame(resizePlayer);
  }
  function loadVideo(url,time,start,started) {
    setPlaybackStarted(!!started);
    endFrameProbe(true);
    pausedTarget=null;
    leavePresentation(true);
    pausePlayback(true); lastProgressTime=0; video.classList.remove('hasFrame');
    endGesture(true); revealControls();
    previewAt = null;
    byId('previewSuspended').hidden = true;
    mediaUrl = url;
    activeSpeed=speed;updateSpeedButton();
    pendingOpen = {time:time || 0,start:!!start,playAttempt:playAttempt};
    byId('play').disabled = !start && !activeOnlinePlayback(); disableSeeking(true);
    byId('seek').value = 0; byId('seek').style.setProperty('--progress','0%');
    byId('videoError').hidden = byId('poster').hidden = true;
    byId('tapZone').hidden = false;
    if (names.video) ReplayTraditional.setName(byId('readyName'),names.video);
    else {
      delete byId('readyName').dataset.traditionalName;
      byId('readyName').removeAttribute('data-user-content');
      byId('readyName').textContent='Bilirec 播放器';
    }
    byId('readyPoster').hidden = false;
    byId('end').textContent = '00:00';
    clearSeekBuffer();
    decoderFailure=null;
    openDecoderSource(url,pendingOpen.time);
    syncPresentationButton(); reportMediaState(true);
    if (start) playbackState('waiting');
  }
  function drawPreparationStatus() {
    var show=!!localPreparation && playbackSource==='local' && !mediaUrl;
    byId('flvStatus').hidden=!show;
    if (!show) return;
    byId('poster').hidden=true;
    byId('flvLabel').textContent=localPreparation.error || '正在本机准备 '+(localPreparation.format==='fmp4' ? 'fMP4' : localPreparation.format.toUpperCase())+
      (localPreparation.percent>0 ? ' · '+localPreparation.percent+'%' : '…')+'，完成后即可播放。';
    byId('flvRetry').hidden=!localPreparation.error;
  }
  function prepareLocalRecording(format,autoplay,time) {
    var id=++preparationSequence;
    localPreparation={id:id,format:format,start:autoplay,time:time || 0,percent:0,error:''};
    drawPreparationStatus();
    var method = format==='ts' ? 'prepareTs' : format==='fmp4' ? 'prepareFmp4' : 'prepareFlv';
    if (!window.PlayerWindow || !PlayerWindow[method] || !PlayerWindow[method](id)) {
      window.replayFlvUpdate(id,-1,'','请通过安卓版的文件选择器重新打开这份录像。');
    }
  }
  window.replayFlvUpdate=function(id,percent,url,error) {
    if (!localPreparation || id!==localPreparation.id) return;
    if (!error && url && /^http:\/\/127\.0\.0\.1:\d+\/replay-local\/[a-f0-9]{36}\.mp4$/.test(url)) {
      var start=localPreparation.start && !byId('localPage').hidden && !document.hidden, time=localPreparation.time;
      localPreparation=null; drawPreparationStatus();
      if (playbackSource==='local') loadVideo(url,time,start);
      else if (savedLocal) {savedLocal.url=url; savedLocal.time=time; savedLocal.start=false;}
      return;
    }
    localPreparation.error=error || (url ? '无法打开准备好的录像，请重试。' : '');
    localPreparation.percent=percent;
    drawPreparationStatus();
  };
  byId('flvRetry').onclick=function(){if(localPreparation)prepareLocalRecording(localPreparation.format,localPreparation.start,localPreparation.time);};
  byId('flvCancel').onclick=function(){
    if (localPreparation && window.PlayerWindow && PlayerWindow.cancelFlv) PlayerWindow.cancelFlv(localPreparation.id);
    localPreparation=null; names.video=''; byId('poster').hidden=false;
    updateLabels(); drawPreparationStatus();
  };
  function openVideo(file, index, format) {
    localPreparation=null; drawPreparationStatus();
    if (mediaUrl || names.video) {
      video.pause();
      if (/^blob:/.test(mediaUrl)) URL.revokeObjectURL(mediaUrl);
      clearSlot('events'); clearSlot('subs');
    }
    names.video = file.name;
    subtitleSource='file:'+fileIdentity(file);
    if (window.PlayerWindow && PlayerWindow.selectLocalVideo) PlayerWindow.selectLocalVideo(index);
    if (needsPreparation(format)) {
      restore({url:'',subtitleSource:subtitleSource,subtitleFile:subtitleFile,names:names,records:records,cues:cues,status:importStatus});
      prepareLocalRecording(format,false,0);
    } else loadVideo(URL.createObjectURL(file),0,false);
    setFollow(true); dataChanged();
  }
  function readCompanion(kind,file,xmlToken) {
    var version = ++revisions[kind], reader = new FileReader();
    var source = playbackSource;
    importStatus[kind] = '读取中… ' + file.name;
    updateLabels();
    function failed(message) {
      if (playAfterImport) pausePlayback();
      importStatus[kind] = file.name + '：' + message + (names[kind] ? ' 当前仍使用 ' + names[kind] : '');
      updateLabels();
      sheets('file','录播文件');
      say(message);
    }
    reader.onload = function () {
      if (version !== revisions[kind] || source !== playbackSource) return;
      try {
        var data = kind === 'events' ? BilirecFiles.parseEvents(reader.result,file.name) :
          BilirecFiles.parseSubtitles(reader.result,file.name);
        if (kind === 'events') {
          records = data;
          if (/^\s*</.test(reader.result)) localXmlSource = {kind:'xml'};
          else localXmlSource = xmlToken ? {kind:'local',token:xmlToken,name:file.name} : null;
        } else {cues = data; subtitleFile=fileIdentity(file);}
        importStatus[kind] = data.skippedRows ? file.name + ' · ' + data.length + ' 条，跳过 ' + data.skippedRows + ' 条无效记录' : '';
        names[kind] = file.name;
        dataChanged();
        say('已载入' + (kind === 'events' ? '互动 ' : '字幕 ') + data.length + ' 条');
      } catch (e) {
        failed(e.message || '文件格式无法识别');
      }
    };
    reader.onerror = function () {
      if (version === revisions[kind] && source === playbackSource) failed('无法读取所选文件');
    };
    reader.readAsText(file,'UTF-8');
  }
  function needsPreparation(format) {
    return format==='flv' || format==='ts' || format==='fmp4';
  }
  function fileKind(file) {
    if (/\.(jsonl|xml)$/i.test(file.name)) return 'events';
    if (/\.(vtt|srt)$/i.test(file.name)) return 'subs';
    if (/\.flv$/i.test(file.name) || /^(?:video|application)\/(?:x-)?flv$/i.test(file.type)) return 'flv';
    if (/\.fmp4$/i.test(file.name)) return 'fmp4';
    if (/\.ts$/i.test(file.name) || /^video\/mp2t$/i.test(file.type)) return 'ts';
    if (/\.(mp4|m4v|webm|mov|mkv|3gp|3gpp)$/i.test(file.name) || /^video\//i.test(file.type)) return 'video';
    return '';
  }
  function detectFile(file) {
    var known = fileKind(file);
    if (known) return Promise.resolve(known);
    return new Promise(function(resolve) {
      var reader = new FileReader();
      reader.onerror = function(){resolve('');};
      reader.onload = function(){
        var text = String(reader.result).replace(/^\uFEFF/,'').trim();
        if (text.slice(0,4)==='FLV\x01') resolve('flv');
        else if (text.slice(4,8)==='ftyp') resolve('video');
        else if (/^WEBVTT(?:\s|$)|\d\d:\d\d[.,]\d{1,3}\s*-->/.test(text)) resolve('subs');
        else if (/^\s*\{[^\n]*"type"\s*:|^(?:<\?xml[^>]*>\s*)?<i(?:\s|>)/.test(text)) resolve('events');
        else resolve('');
      };
      reader.readAsText(file.slice(0,8192));
    });
  }
  var selectionRevision=0, resolvingEventSelection=false;
  function captureXmlToken(file,index) {
    var kind=fileKind(file);
    if ((kind && kind!=='events') || /\.xml$/i.test(file.name)) return '';
    if (!window.PlayerWindow || !PlayerWindow.xmlInputToken) return '';
    return PlayerWindow.xmlInputToken(index);
  }
  function receive(input,kind) {
    var choices = Array.prototype.slice.call(input.files);
    input.value = '';
    if (!choices.length) return;
    if (choices.length > 3) {say('每次最多载入一段录像、一份弹幕和一份字幕');return;}
    var revision=++selectionRevision;
    resolvingEventSelection=kind!=='subs';
    var xmlTokens = kind==='events' || kind==='bundle' ? choices.map(captureXmlToken) : [];
    Promise.all(choices.map(detectFile)).then(function(detected) {
      if (revision!==selectionRevision || playbackSource!=='local') return;
      resolvingEventSelection=false;
      assignFiles(choices,detected,kind,xmlTokens);
    });
  }
  function assignFiles(choices,detected,kind,xmlTokens) {
    var assigned = {}, conflict = false;
    choices.forEach(function (file,index) {
      var actual = needsPreparation(detected[index]) ? 'video' : detected[index], key = kind === 'bundle' ? actual : kind;
      if (!key || (kind !== 'bundle' && actual && actual !== kind) || assigned[key]) conflict = true;
      else assigned[key] = file;
    });
    if (conflict) {
      var expected={video:'请选择本机可以播放的录像文件',events:'弹幕请选择 JSONL 或 XML 文件',subs:'字幕请选择 VTT 或 SRT 文件'};
      say(expected[kind] || '每次请选择一段录像，搭配一份 JSONL 或 XML 和一份 VTT 或 SRT');
      return;
    }
    if (assigned.video) {
      var index=choices.indexOf(assigned.video);
      openVideo(assigned.video,index,detected[index]);
    }
    if (assigned.events) readCompanion('events',assigned.events,xmlTokens[choices.indexOf(assigned.events)]);
    if (assigned.subs) readCompanion('subs',assigned.subs);
  }
  ['bundle','video','events','subs'].forEach(function (kind) {
    var input = byId(kind+'Input');
    input.onchange = function () { receive(input,kind); };
  });
  function picker(button,input,folder) { byId(button).onclick = function () {
    if (window.PlayerWindow && PlayerWindow.nextPickerFolder) PlayerWindow.nextPickerFolder(!!folder);
    byId(input+'Input').click();
  }; }
  byId('openStart').onclick = byId('filesButton').onclick;
  if (window.PlayerWindow && PlayerWindow.nextPickerFolder) byId('pickFolder').hidden = false;
  picker('pickFolder','bundle',true); picker('pickBundle','bundle'); picker('pickVideo','video'); picker('quickSubs','subs');
  picker('pickEvents','events'); picker('pickSubs','subs'); picker('emptyAdd','events');

  function landscape() { return window.matchMedia('(orientation:landscape) and (min-aspect-ratio:6/5)').matches; }
  function resizePlayer() {
    if (audioOnlyInBackground()) return;
    if (presentation!=='pip' && !full && !landscape()) {
      var max = Math.max(108,byId('layout').clientHeight - byId('transport').offsetHeight - 148);
      var desired = preferredHeight === null ? window.innerWidth * 9 / 16 : preferredHeight;
      stage.style.height = Math.round(Math.min(max,Math.max(100,desired))) + 'px';
    }
    var sw = stage.clientWidth, sh = stage.clientHeight, w = sw, h = sh;
    var dims=[video.videoWidth,video.videoHeight];
    if (dims[0] && dims[1]) {
      var factor = Math.min(sw / dims[0], sh / dims[1]);
      w = dims[0] * factor; h = dims[1] * factor;
    }
    var host = byId('overlay');
    host.style.width = w+'px'; host.style.height = h+'px';
    host.style.left = (sw-w)/2+'px'; host.style.top = (sh-h)/2+'px';
    overlay.resize(); fitCaptionToControls();nativeVideo.syncBox();
    if (presentation!=='pip') syncHistory(playhead(),true);
  }
  var drag = null, handle = byId('handle');
  function startDrag(y) { if (!landscape()) drag = {y:y,height:stage.offsetHeight}; }
  function moveDrag(y) {
    if (!drag) return;
    preferredHeight = drag.height + y - drag.y;
    resizePlayer(); preferredHeight = stage.offsetHeight;
  }
  handle.addEventListener('touchstart',function(e) {startDrag(e.touches[0].clientY);},{passive:true});
  handle.addEventListener('touchmove',function(e) {
    if (drag) {e.preventDefault();moveDrag(e.touches[0].clientY);}
  },{passive:false});
  handle.addEventListener('touchend',function(){drag=null;});
  handle.addEventListener('touchcancel',function(){drag=null;});
  handle.onmousedown = function (e) {e.preventDefault();startDrag(e.clientY);};
  window.addEventListener('mousemove',function(e){moveDrag(e.clientY);});
  window.addEventListener('mouseup',function(){drag=null;});
  handle.onkeydown = function(e) {
    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
      e.preventDefault(); preferredHeight = stage.offsetHeight + (e.key === 'ArrowUp' ? -20 : 20); resizePlayer();
    }
  };
  window.addEventListener('resize',resizePlayer);
  window.addEventListener('replayfontchange',function(){listWidth=-1;drawRows();});
  video.addEventListener('resize',resizePlayer);
  window.handleAndroidBack = function () {
    if (window.AppLanguage && AppLanguage.back()) return true;
    if (window.ReplayFirstRunGuide && ReplayFirstRunGuide.back()) return true;
    if (!byId('scrim').hidden) {closeSheet(); return true;}
    if (full && historyOpen) {setHistoryOpen(false);return true;}
    if (full) {setFull(false); return true;}
    if (window.handleShellBack && window.handleShellBack()) return true;
    return false;
  };
  document.addEventListener('keydown',function(e) {
    if (e.key === 'Escape' && window.handleAndroidBack()) e.preventDefault();
  });
  function applyOptions(values, save) {
    if ('chatOnTop' in values || 'chatLayer' in values || 'noticeBottomInset' in values) {
      values=Object.assign({},values);
      if ('chatOnTop' in values || 'chatLayer' in values) values.chatLayer=ReplayLayerSettings.chatLayer(values);
      delete values.chatOnTop;
      if ('noticeBottomInset' in values) values.noticeBottomInset=ReplayLayerSettings.noticeBottom(values.noticeBottomInset);
    }
    if(values.subtitleOffset!==undefined && save)saveSubtitleOffset(Number(values.subtitleOffset));
    var offsetChanged = values.chatOffset !== undefined && options.chatOffset !== values.chatOffset;
    if (offsetChanged) windowStart = -1;
    Object.keys(values).forEach(function (key) {options[key] = values[key];});
    if (offsetChanged) updateTimelineNotice();
    if (values.subtitles!==undefined) refreshCaptionLanguage();
    Array.prototype.forEach.call(byId('checks').children,function (button,index) {
      button.setAttribute('aria-checked',String(options[Object.keys(labels)[index]]));
    });
    chatLayerSelect.value=options.chatLayer;
    byId('swapSides').setAttribute('aria-checked',String(!!options.scLeft));
    byId('sideOrder').textContent = options.scLeft ? '左侧 SC · 右侧礼物' : '左侧礼物 · 右侧 SC';
    overlay.setOptions(options); tick(true);
    if(values.subtitleOffset!==undefined && window.replayShowSubtitleOffset)
      window.replayShowSubtitleOffset(options.subtitleOffset);
    if (save && window.persistReplayOptions) window.persistReplayOptions(options);
  }
  function snapshot() {
    var online=activeOnlinePlayback();
    var time=online && online.failure ? online.failure.time :
      online && pendingOpen ? pendingOpen.time : playhead();
    return {url:mediaUrl,time:time,started:document.body.classList.contains('playbackStarted'),suspended:previewAt !== null,names:names,records:records,cues:cues,status:importStatus,subtitleSource:subtitleSource,subtitleFile:subtitleFile};
  }
  function holdPreview(time) {
    setPlaybackStarted(false);
    leavePresentation(true);
    pausePlayback(); video.classList.remove('hasFrame');
    pendingOpen = null;
    endGesture(true); revealControls(); byId('readyPoster').hidden = true;
    previewAt = time;
    clearSeekBuffer();
    video.removeAttribute('src'); video.load();
    byId('poster').hidden = byId('videoError').hidden = byId('tapZone').hidden = true;
    byId('previewSuspended').hidden = false;
    byId('play').disabled = true; disableSeeking(true);
    tick(true); syncPresentationButton(); reportMediaState(true);
  }
  function suspendPreview() {
    if (mediaUrl && previewAt === null) holdPreview(playhead());
  }
  function resumePreview() {
    if (previewAt === null) return;
    var state = snapshot();
    state.suspended = false;
    restore(state);
  }
  byId('resumePreview').onclick = resumePreview;
  function restore(state) {
    pausePlayback(true);
    var online=activeOnlinePlayback();
    subtitleSource=state && state.subtitleSource || '';subtitleFile=state && state.subtitleFile || '';
    names = state ? state.names : {video:'', events:'', subs:''};
    records = state ? state.records : [];
    cues = state ? state.cues : [];
    importStatus = state ? state.status : {events:'', subs:''};
    decoderFailure=null;
    if (state && state.url && online && online.failure) {
      mediaUrl=state.url;
      previewAt=null;pendingOpen=null;pausedTarget=null;lastProgressTime=state.time;
      setPlaybackStarted(!!state.started);
      clearSeekBuffer();
      video.classList.remove('hasFrame');
      video.removeAttribute('src');video.load();
      byId('poster').hidden=byId('previewSuspended').hidden=true;
      byId('now').textContent=timeString(state.time);
      showVideoFailure(online.retrying ? '正在重新连接这段录像…' : online.failure.message);
    } else if (state && state.url && state.suspended) {
      mediaUrl = state.url;
      holdPreview(state.time);
    } else if (state && state.url) {
      loadVideo(state.url,state.time,online ? online.wantsPlay : state.start,state.started);
    } else {
      leavePresentation(true);
      endGesture(true); revealControls(); byId('readyPoster').hidden = true;
      previewAt = null;
      setPlaybackStarted(false);
      mediaUrl = ''; activeSpeed=speed;updateSpeedButton();pendingOpen=null; video.classList.remove('hasFrame');
      clearSeekBuffer();
      video.removeAttribute('src'); video.load();
      byId('videoError').hidden = byId('tapZone').hidden = byId('previewSuspended').hidden = true;
      byId('poster').hidden = false;
      byId('play').disabled = true; disableSeeking(true);
      byId('seek').value = 0; byId('seek').style.setProperty('--progress','0%');
      byId('end').textContent = '00:00';
      syncPresentationButton(); reportMediaState(true);
    }
    setFollow(true); dataChanged(); resizePlayer();
  }
  window.replaySource = function (source) {
    if (source === playbackSource) return;
    selectionRevision++;
    resolvingEventSelection=false;
    if (playbackSource === 'local') {
      savedLocal = snapshot();
      ['events','subs'].forEach(function (kind) {
        if (savedLocal.status[kind].indexOf('读取中') === 0) savedLocal.status[kind] = '';
      });
    } else savedOnline = snapshot();
    revisions.events++; revisions.subs++;
    playbackSource = source;
    restore(source === 'local' ? savedLocal : savedOnline);
    drawPreparationStatus();
  };
  window.replayOpenOnline = function (entry) {
    if (!entry || !/^https?:\/\//i.test(entry.url || '')) return false;
    var state = {url:entry.url,subtitleSource:'online:'+entry.url,time:entry.time || 0,start:!!entry.start,names:{video:entry.title || '',events:entry.events ? '站源弹幕' : '',subs:entry.cues ? '站源字幕' : ''},
      records:entry.events || [],cues:entry.cues || [],status:{events:entry.loadingEvents ? '读取中…' : '',subs:entry.loadingSubs ? '读取中…' : ''}};
    byId('av1Help').hidden=true;
    onlinePlayback={recording:entry.recording,dataUrl:entry.url,wantsPlay:!!entry.start,failure:null,retrying:false};
    savedOnline=state;
    if (window.showOnlinePlayer) window.showOnlinePlayer(true,entry.title);
    if (playbackSource==='online') restore(state);
    else if (onlinePageVisible()) window.replaySource('online');
    if(window.replayDownloadPlayback) window.replayDownloadPlayback(entry.recording || null);
    return true;
  };
  window.replayOnlineData = function (url, events, incomingCues) {
    var active=!!activeOnlinePlayback();
    var state=active ? snapshot() : savedOnline;
    if (!onlinePlayback || !state || (state.url!==url && onlinePlayback.dataUrl!==url)) return;
    if (events!==undefined) {
      state.records=events || [];
      state.names.events=state.records.length ? '站源弹幕' : '';
      state.status.events='';
    }
    if (incomingCues!==undefined) {
      state.cues=incomingCues || [];
      state.names.subs=state.cues.length ? '站源字幕' : '';
      state.status.subs='';
    }
    if (active) {
      records=state.records; cues=state.cues;
      dataChanged();
    }
  };
  window.replayOpenDownloaded = function (entry) {
    if (!entry) return false;
    var format=String(entry.format || '').toLowerCase();
    if (!needsPreparation(format)) format=fileKind({name:entry.title || '',type:''});
    var prepare=needsPreparation(format);
    if (!prepare && !/^http:\/\/127\.0\.0\.1:\d+\/replay-local\//.test(entry.url || '')) return false;
    if (window.PlayerWindow && PlayerWindow.selectDownloadedVideo && !PlayerWindow.selectDownloadedVideo(entry.uri)) {
      say('已下载文件暂不可用，请重新下载。');
      return false;
    }
    if (window.replayGoLocal) window.replayGoLocal();
    window.replaySource('local');
    localPreparation=null; drawPreparationStatus();
    if (/^blob:/.test(mediaUrl)) URL.revokeObjectURL(mediaUrl);
    selectionRevision++;
    resolvingEventSelection=false;
    revisions.events++; revisions.subs++;
    localXmlSource = entry.eventFormat==='jsonl' ? {kind:'download',token:entry.uri,name:entry.title} :
      entry.eventFormat==='xml' ? {kind:'xml'} : null;
    restore({url:prepare ? '' : entry.url,subtitleSource:'download:'+entry.uri,time:entry.time || 0,start:entry.start===true,names:{video:entry.title,events:entry.events && entry.events.length ? '已下载弹幕' : '',
      subs:entry.cues && entry.cues.length ? '已下载字幕' : ''},records:entry.events || [],cues:entry.cues || [],
      status:{events:'',subs:''}});
    if (prepare) prepareLocalRecording(format,entry.start===true,entry.time);
    closeSheet();
    return true;
  };
  window.replayCloseOnline = function () {
    onlinePlayback = savedOnline = null;
    if(window.replayDownloadPlayback) window.replayDownloadPlayback(null);
    if (playbackSource === 'online') restore(null);
    if (window.showOnlinePlayer) window.showOnlinePlayer(false);
    if (window.replayStationPlaybackEnded) window.replayStationPlaybackEnded();
  };
  window.replayPlayer = {
    xmlSource:function () {
      if (playbackSource==='local' && (resolvingEventSelection || importStatus.events.indexOf('读取中…')===0))
        return {kind:'loading'};
      var videoName=playbackSource==='local' ? names.video : savedLocal && savedLocal.names.video;
      if (localXmlSource && localXmlSource.kind==='local' && videoName)
        return Object.assign({},localXmlSource,{name:videoName});
      return localXmlSource;
    },
    historyPreference:setHistoryPreference,
    options:applyOptions, currentOptions:function () {return Object.assign({},options);},
    canAdjustSubtitleOffset:function(){return !!offsetScope;},
    exportData:function () {
      if (playbackSource !== 'local' || !mediaUrl) return null;
      var waiting = importStatus.events.indexOf('读取中') === 0 || importStatus.subs.indexOf('读取中') === 0;
      return {source:names.video,events:records,cues:shownCues(),options:Object.assign({},options),waiting:waiting};
    },
    sheets:sheets,closeSheet:closeSheet,resize:resizePlayer,pause:pausePlayback,
    pauseForTab:function(){pausePlayback(true);},resumeOnlinePlayback:resumeOnlinePlayback,say:say,
    suspendPreview:suspendPreview,resumePreview:resumePreview
  };
  resizePlayer(); updateLabels(); chooseFilter();
}());
