(function () {
  'use strict';
  var nextRequest = 0, pending = Object.create(null), stations = [];
  var jobs = [], latest = '', polling = false, timer = 0, listError = '', renderKey = '';
  var known = false, refreshAgain = false, byRecording = new Map(), localRaw = new Map();
  var attachments = new Map();
  var onlineRecording = null, cancelling = new Set();
  var video = document.getElementById('video'), exitOnline = document.getElementById('exitOnline');
  var playbackCancel = create(exitOnline.parentNode,'button','取消下载','quiet');
  playbackCancel.id = 'cancelOnlineDownload';
  playbackCancel.type = 'button';
  playbackCancel.hidden = true;
  exitOnline.parentNode.insertBefore(playbackCancel,exitOnline);

  window.replayDownloadResult = function (id, raw) {
    var callback = pending[id];
    if (!callback) return;
    delete pending[id];
    clearTimeout(callback.timer);
    try {
      var message = JSON.parse(raw);
      if (message.ok) callback.resolve(message.data);
      else callback.reject(new Error(message.error));
    } catch (error) { callback.reject(error); }
  };

  function request(action, payload) {
    return new Promise(function (resolve,reject) {
      if (!window.DownloadBridge) {
        reject(new Error('请在 Android 应用中下载录像'));
        return;
      }
      var id = ++nextRequest;
      var expiry = setTimeout(function () {
        delete pending[id];
        reject(new Error('本地下载服务暂未响应'));
      },15000);
      pending[id] = {resolve:resolve,reject:reject,timer:expiry};
      try { DownloadBridge.request(id,action,JSON.stringify(payload || {})); }
      catch (error) {
        clearTimeout(expiry);
        delete pending[id];
        reject(error);
      }
    });
  }

  function text(key) { return window.AppLanguage.text(key); }
  function feedback(raw) {
    if (!raw) return '';
    var missing = /^视频已保存，(.+)。点「继续下载」补齐附件$/.exec(raw);
    if (missing) return AppLanguage.format('视频已保存，{0}。点「继续下载」补齐附件', feedback(missing[1]));
    var cleanup = '部分本次创建的文件无法清理，请查看所选目录。';
    if (raw.endsWith(' ' + cleanup)) return text(raw.slice(0,-cleanup.length-1)) + ' ' + text(cleanup);
    // The native downloader stores warnings in the source language so old jobs can be relocalized.
    var warnings = raw.split('，');
    if (warnings.length > 1 && warnings.every(function(part) {
      return /^(弹幕获取失败|字幕获取失败|弹幕未能保存|字幕未能保存|无法读取本地弹幕|无法读取本地字幕)$/.test(part);
    })) return warnings.map(text).join(' · ');
    return text(raw);
  }
  function notify(raw) {
    if (window.replayPlayer) window.replayPlayer.say(feedback(raw));
  }

  function active(job) { return job.state === 'queued' || job.state === 'running'; }
  function canCancel(job) { return !!job && (active(job) || job.state === 'paused'); }

  function recordingKey(row) { return JSON.stringify([row.sourceId,row.path]); }
  function updatePlaybackCancel() {
    var job = onlineRecording && byRecording.get(recordingKey(onlineRecording));
    playbackCancel.hidden = !canCancel(job) || !video.paused || video.ended || !!video.error || video.readyState < 1;
    playbackCancel.disabled = !!job && cancelling.has(job.id);
  }
  ['play','pause','loadedmetadata','emptied','ended','error'].forEach(function(event) {
    video.addEventListener(event,updatePlaybackCancel);
  });
  window.replayDownloadPlayback = function(row) {
    onlineRecording = row && row.sourceId && row.path ? {sourceId:row.sourceId,path:row.path} : null;
    updatePlaybackCancel();
    if (onlineRecording && !polling && !timer) planPoll(0);
  };
  playbackCancel.onclick = function() {
    if (onlineRecording && !playbackCancel.hidden) cancelDownload(byRecording.get(recordingKey(onlineRecording)));
  };

  function displayBytes(bytes) {
    var mb = bytes / (1024 * 1024);
    return mb >= 1024 ? (mb / 1024).toFixed(2) + ' GB' : mb.toFixed(mb < 10 ? 1 : 0) + ' MB';
  }

  function progress(job) {
    return job.size ? Math.min(99,Math.floor(100 * job.bytes / job.size)) + '%' : displayBytes(job.bytes || 0);
  }

  function recordingStem(row) {return JSON.stringify([row.sourceId,row.path.replace(/\.(?:mp4|flv|fmp4|ts)$/i,'')]);}
  function rawFormat(path) {
    var match=/\.(flv|fmp4|ts)$/i.exec(path);
    return match ? (match[1].toLowerCase()==='fmp4' ? 'fMP4' : match[1].toUpperCase()) : '';
  }
  function jobFor(entry) {
    return entry.existingRaw ? localRaw.get(recordingStem(entry.row)) : byRecording.get(recordingKey(entry.row));
  }
  function attachmentKey(row) { return JSON.stringify([row.sourceId,row.path,row.size || 0]); }
  function inspectAttachments(row) {
    var key=attachmentKey(row), state={events:'checking',subs:'checking'};
    attachments.set(key,state);
    if (attachments.size>128) attachments.delete(attachments.keys().next().value);
    updateButtons();
    ['events','subs'].forEach(function(slot) {
      window.replayCheckSidecar(row,slot).then(function(result) {
        state[slot]=result;
        if (attachments.get(key)===state) updateButtons();
      });
    });
  }
  function attachmentNote(entry,job) {
    var probe=entry.existingRaw ? null : attachments.get(attachmentKey(entry.row));
    if (!probe && !(job && job.state==='ready')) return '';
    function info(slot,saved) {
      if (job && job.state==='ready' && job[saved]===true) return '已保存';
      if (probe) return {present:'有',absent:'无',unknown:'暂未确认',checking:'查询中…'}[probe[slot]];
      return job[saved]===false && !job.warning ? '无' : '暂未确认';
    }
    return AppLanguage.format('弹幕：{0}　·　字幕：{1}',text(info('events','hasEvents')),text(info('subs','hasCues')));
  }

  function displayLabel(job) {
    if (!job) return '下载到本地';
    if (job.state === 'ready') return '已下载 · 本地播放';
    if (job.state === 'queued') return '排队中 · 暂停';
    if (job.state === 'running') return '下载 ' + progress(job) + ' · 暂停';
    if (job.state === 'error') return '下载失败 · 重试';
    return '已暂停 · 继续下载';
  }
  function syncEntry(entry) {
    var job = jobFor(entry), local = job && job.state === 'ready';
    var label = known ? displayLabel(job) : listError ? '重查本地状态' : '正在读取本地状态';
    var format = rawFormat(entry.existingRaw && job ? job.path : entry.row.name);
    if (format && local) label='已下载 '+format+' · 本地播放';
    else if (format && !job && known) label='下载 '+format+' 到本地';
    label = text(label);
    entry.element.textContent = label;
    entry.element.classList.toggle('station-downloaded',!!local);
    entry.element.hidden = entry.existingRaw ? !local : known && !entry.online && !job;
    entry.element.disabled = entry.waiting || (!!job && cancelling.has(job.id)) || (!known && !listError) ||
      (known && !entry.online && !local && !(job && active(job)));
    entry.element.setAttribute('aria-label',label+' '+entry.row.name);
    entry.element.title = job && job.error ? feedback(job.error) : label;
    entry.cancel.hidden = entry.existingRaw || !job || job.state !== 'paused';
    entry.cancel.disabled = !!job && (entry.waiting || cancelling.has(job.id));
    entry.cancel.setAttribute('aria-label', AppLanguage.format('取消下载 {0}', entry.row.name));
    var note=attachmentNote(entry,job);
    if (entry.note.textContent!==note) entry.note.textContent=note;
    entry.note.hidden=entry.element.hidden || !note;
  }

  function updateButtons() {
    stations = stations.filter(function (entry) { return document.documentElement.contains(entry.element); });
    stations.forEach(syncEntry);
    updatePlaybackCancel();
  }

  function cancelDownload(job) {
    if (!canCancel(job) || cancelling.has(job.id)) return;
    if (!window.confirm('取消下载\n确定取消「'+(job.name || '录像')+'」的下载？将删除本次已下载的文件和下载记录。')) return;
    cancelling.add(job.id);
    if (latest===job.id) latest='';
    updateButtons();
    request('cancelDownload',{id:job.id}).then(function(){
      jobs=jobs.filter(function(item){return item.id!==job.id;});
      var key=recordingKey(job);
      if (byRecording.get(key) && byRecording.get(key).id===job.id) byRecording.delete(key);
      notify('下载已取消。');
    }).catch(function(error){notify(error.message);}).then(function(){
      cancelling.delete(job.id);
      updateButtons();
      poll();
    });
  }

  function open(job,start) {
    return request('open',{id:job.id}).then(function (data) {
      var events = [], cues = [], eventFormat = '', warning = data.warning || '';
      try {
        if (data.events) {
          var format = /^\s*</.test(data.events) ? 'xml' : 'jsonl';
          events = window.BilirecFiles.parseEvents(data.events,'互动.'+format);
          eventFormat = format;
        }
      } catch (error) { warning = '录像已下载，弹幕文件无法解析'; }
      try {
        if (data.cues) cues = window.BilirecFiles.parseSubtitles(data.cues,'字幕.vtt');
      } catch (error) { warning = '录像已下载，字幕文件无法解析'; }
      if (!window.replayOpenDownloaded) throw new Error('本地播放器尚未就绪');
      if (window.replayPlayer) window.replayPlayer.closeSheet();
      if (!window.replayOpenDownloaded({url:data.url,uri:data.uri,title:data.title,format:data.format || 'mp4',
          events:events,eventFormat:eventFormat,cues:cues,start:!!start}))
        throw new Error('暂时无法打开已下载录像，请在本地页重试');
      if (warning) notify(warning);
    });
  }
  function play(job,start) {
    return open(job,start).catch(function(error){notify(error.message);});
  }

  function onCommand(action, params, desired) {
    return request(action,params).then(function (job) {
      if (job.state === 'ready' && desired) return play(job,true);
      if (job.id && desired) {
        latest = job.id;
        notify('已加入下载队列');
      }
      poll();
    }).catch(function (error) { notify(error.message); });
  }

  window.replayAddDownloadButton = function (rowElement,row,online,existingRaw) {
    if (!row.sourceId) return;
    var button = document.createElement('button');
    button.type = 'button';
    button.className = existingRaw ? 'quiet station-local-raw' : 'quiet station-download-button';
    var note = document.createElement('p');
    note.className = 'station-attachments';
    note.setAttribute('aria-live','polite');
    var cancel = document.createElement('button');
    cancel.type = 'button'; cancel.className = 'quiet'; cancel.textContent = '取消下载';
    var entry = {element:button,cancel:cancel,note:note,row:row,online:online!==false,existingRaw:!!existingRaw,waiting:false};
    syncEntry(entry);
    stations.push(entry);
    rowElement.appendChild(button);
    if (!existingRaw) {
      rowElement.appendChild(cancel);
      cancel.onclick=function(){cancelDownload(jobFor(entry));};
    }
    rowElement.appendChild(note);
    button.addEventListener('click',function () {
      var job = jobFor(entry);
      if (entry.waiting || (job && cancelling.has(job.id))) return;
      if (!known) { poll(); return; }
      var local = job && job.state === 'ready';
      if (!local && !entry.online && !(job && active(job))) return;
      entry.waiting = true;
      button.disabled = true;
      var command;
      if (local) command = play(job,true);
      else if (job && active(job)) {
        if (job.id===latest) latest='';
        command=onCommand('pause',{id:job.id},false);
      } else {
        inspectAttachments(row);
        command = job ? onCommand('resume',{id:job.id},true) : onCommand('enqueue',row,true);
      }
      command.then(function () {
        entry.waiting = false;
        updateButtons();
      });
    });
    if (!timer && !polling) planPoll(0);
  };

  function create(parent,tag,text,className) {
    var element = document.createElement(tag);
    if (text) element.textContent = text;
    if (className) element.className = className;
    parent.appendChild(element);
    return element;
  }

  function button(parent,label,handler) {
    var action = create(parent,'button',label,'quiet');
    action.type = 'button'; action.onclick = handler;
  }

  function sheetVisible() {
    var host = document.getElementById('downloadsPage'), sheet = document.getElementById('downloadsSheet');
    return host && sheet && !sheet.hidden && !document.getElementById('scrim').hidden;
  }

  function renderLibrary() {
    if (!sheetVisible()) return;
    var key = JSON.stringify(jobs) + listError;
    if (key === renderKey) return;
    renderKey = key;
    var host = document.getElementById('downloadsPage');
    host.textContent = '';
    if (jobs.length) create(host,'p','录像使用任务创建时的保存位置。配套弹幕和字幕可随录像在应用内打开。','shellMuted');
    if (listError) create(host,'p',feedback(listError),'shellMuted');
    else if (!jobs.length) create(host,'p','还没有本地下载。可以在在线播放列表选择「下载到本地」。','shellMuted');
    jobs.forEach(function (job) {
      var card = create(host,'section','','settingGroup');
      create(card,'strong',job.name).setAttribute('data-user-content','');
      var state = job.state === 'ready' ? ('已下载 · ' + displayBytes(job.bytes)) :
        job.state === 'running' ? ('正在下载 · ' + progress(job)) :
        job.state === 'queued' ? '已加入队列' :
        job.state === 'error' ? (job.error || '下载失败，可以重试') : ('已暂停 · ' + displayBytes(job.bytes));
      create(card,'p',feedback(state),'shellMuted');
      if (job.outputLocation) create(card,'p',job.outputLocation,'shellMuted').setAttribute('data-user-content','');
      if (job.state === 'ready') create(card,'p',job.warning ? feedback(job.warning) : [job.hasEvents ? '已保存弹幕' : '该段无弹幕',
        job.hasCues ? '已保存字幕' : '该段无字幕'].map(text).join(' · '),'shellMuted');
      var action = create(card,'div','','sheetButtons');
      if (job.state === 'ready') {
        button(action,'打开录像',function () { play(job); });
        if(job.copyState==='copying') {
          create(card,'p','正在另存 · '+(job.copyPercent || 0)+'%','shellMuted');
          button(action,'取消另存',function(){onCommand('cancelCopy',{id:job.id},false);});
        } else if(window.PlayerWindow && PlayerWindow.saveDownloadedFiles) {
          button(action,'另存原片和配套文件',function(){PlayerWindow.saveDownloadedFiles(job.id);});
          if(job.copyMessage) create(card,'p',feedback(job.copyMessage),'shellMuted');
        }
      }
      else if (active(job)) button(action,'暂停',function () {
        if (latest === job.id) latest = '';
        onCommand('pause',{id:job.id},false);
      });
      else button(action,'继续下载',function () { onCommand('resume',{id:job.id},true); });
      if (!active(job) && job.copyState!=='copying') button(action,'移除',function () {
        if (window.confirm('移除已下载录像\n将移除「'+(job.name || '录像')+'」的下载文件、已缓存的配套文件和这条下载记录。')) {
          if (latest === job.id) latest = '';
          onCommand('discard',{id:job.id},false);
        }
      });
    });
  }

  function planPoll(delay) {
    clearTimeout(timer);
    timer = setTimeout(poll,delay);
  }
  function poll() {
    if (polling) {refreshAgain=true;return;}
    clearTimeout(timer);
    timer = 0;
    if (!window.DownloadBridge) { renderLibrary(); return; }
    polling = true;
    request('list').then(function (list) {
      jobs = list;
      known = true; byRecording.clear(); localRaw.clear();
      jobs.forEach(function(job) {
        var key=recordingKey(job);
        if (!byRecording.has(key) || job.state==='ready') byRecording.set(key,job);
        if (job.state==='ready' && rawFormat(job.path)) localRaw.set(recordingStem(job),job);
      });
      listError = '';
      updateButtons();
      if (latest) {
        var ready = jobs.find(function (job) { return job.id === latest && job.state === 'ready'; });
        if (ready) { latest = ''; notify('录像已保存，可在本地页的「已下载录像」中播放或压制'); }
        else {
          var failed = jobs.find(function (job) { return job.id === latest && job.state === 'error'; });
          if (failed) { latest = ''; notify(failed.error || '下载失败。可在已下载录像中重试'); }
        }
      }
      renderLibrary();
    }).catch(function (error) {
      listError = error.message;
      updateButtons();
      renderLibrary();
    }).then(function () {
      polling = false;
      if (refreshAgain) {refreshAgain=false;planPoll(0);}
      else if (!document.hidden && (latest || jobs.some(active) || sheetVisible())) planPoll(1000);
    });
  }

  window.replayShowDownloads = function () {
    renderKey = '';
    window.replayPlayer.sheets('downloads','已下载录像');
    renderLibrary();
    poll();
  };
  window.replayRefreshDownloadState=poll;
  document.addEventListener('replay-language-changed',function() {
    renderKey='';
    updateButtons();
    renderLibrary();
  });
  document.addEventListener('visibilitychange',function(){
    if (!document.hidden && (sheetVisible() || stations.length || latest || jobs.some(active))) poll();
  });
}());
