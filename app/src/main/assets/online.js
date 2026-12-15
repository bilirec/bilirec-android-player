(function () {
  'use strict';
  var seq = 0, pending = Object.create(null);
  window.stationNativeResult = function (id, raw) {
    var resolve = pending[id];
    delete pending[id];
    if (resolve) {
      var result;
      try {result=JSON.parse(raw);} catch (error) {result={ok:false,error:'站源返回了无法读取的结果'};}
      resolve(result);
    }
  };

  function request(action, args, scope, timeout) {
    return new Promise(function (resolve, reject) {
      if (!window.StationBridge) {
        reject(new Error('请在安卓版内使用在线站源'));
        return;
      }
      var id = ++seq;
      if (scope && scope.cancelled) {reject(new Error('已取消'));return;}
      var timer;
      function dispose() {
        clearTimeout(timer);
        delete pending[id];
        if (scope) scope.requests.delete(cancel);
      }
      function cancel(reason) {
        dispose();
        if (action.indexOf('search')===0 && StationBridge.cancelSearch) StationBridge.cancelSearch(id);
        reject(new Error(reason || '已取消'));
      }
      if (scope) scope.requests.add(cancel);
      if (timeout) timer=setTimeout(function(){cancel('站源请求超时');},timeout);
      pending[id] = function (result) {
        dispose();
        if (result.ok) resolve(result.data);
        else {
          var error = new Error(result.error);
          error.savedConfig = result.savedConfig;
          error.temporary = !!result.temporary;
          error.connectionFailure = result.connectionFailure === undefined ? error.temporary : result.connectionFailure;
          reject(error);
        }
      };
      try {
        window.StationBridge.request(id, action, JSON.stringify(args || {}));
      } catch (e) {
        dispose();
        reject(new Error('暂时无法打开安卓站源服务'));
      }
    });
  }
  window.replayStationRequest=request;
  window.replayCheckSidecar = function (row,slot) {
    return request('sidecarPresence',{sourceId:row.sourceId,path:row.path,slot:slot}).then(function(result){
      return result.state === 'present' || result.state === 'absent' ? result.state : 'unknown';
    },function(){return 'unknown';});
  };

  var page = document.getElementById('onlinePage');
  if (!page) return;
  var section = document.createElement('section');
  section.className = 'station';
  section.innerHTML =
    '<div class="station-heading"><div><h2>录播站</h2><p id="stationWhere"></p></div>' +
    '<button type="button" id="stationConfigToggle" class="quiet">更换站源</button></div>' +
    '<form id="stationConfig" class="station-card" hidden>' +
    '<label>录播站 API 地址<input type="text" inputmode="url" required id="stationAddress" maxlength="1000" placeholder="vtb.bilirec.org" autocomplete="off" spellcheck="false"></label>' +
    '<label>主播名或完整文件夹（可选）<input id="stationRoom" maxlength="180" autocomplete="off"></label>' +
    '<div class="station-creds">' +
    '<label>录播站账号<input id="stationUser" maxlength="256" autocomplete="off" placeholder="公开站留空"></label>' +
    '<label>录播站密码<input id="stationPassword" type="password" maxlength="2048" autocomplete="off" placeholder="公开站留空"></label></div>' +
    '<p class="station-note" id="stationNotice"></p>' +
    '<button type="submit" class="primary" id="stationSave">保存并连接</button></form>' +
    '<p id="stationMessage" class="station-message" role="status" aria-live="polite"></p>' +
    '<button type="button" id="stationRetry" class="quiet" hidden>重新连接</button>' +
    '<div id="stationControls" class="station-controls" hidden>' +
    '<label>主播文件夹<select id="stationFolder" aria-label="主播文件夹"></select></label>' +
    '<button type="button" id="stationLatest" class="quiet">最新一天</button>' +
    '<button type="button" id="stationRefresh" class="quiet">刷新</button>' +
    '<div class="station-calendar"><div class="station-month-nav">' +
    '<button id="stationPrev" type="button" aria-label="上个月">‹</button>' +
    '<label class="station-month-title"><strong id="stationMonthLabel"></strong>' +
    '<input id="stationMonth" type="month" aria-label="跳到指定年月"></label>' +
    '<button id="stationNext" type="button" aria-label="下个月">›</button></div>' +
    '<div class="station-week" aria-hidden="true"></div>' +
    '<div id="stationDays" class="station-days" role="group" aria-label="有录像的日期"></div>' +
    '<p id="stationMonthCount" class="station-month-count"></p></div></div>' +
    '<h3 id="stationListTitle" hidden></h3><p id="stationIncomplete" class="station-note" hidden></p>' +
    '<p id="stationWaiting" class="station-note" hidden></p>' +
    '<ol id="stationFiles" class="station-files"></ol>';
  page.appendChild(section);

  function element(id) { return document.getElementById(id); }
  function text(label) {return window.AppLanguage ? AppLanguage.text(label) : label;}
  function formatDate(date, options) {
    return new Intl.DateTimeFormat(document.documentElement.lang || 'zh-CN',options).format(date);
  }
  function paintWeekdays() {
    var weekdays=section.querySelector('.station-week');
    weekdays.textContent='';
    for (var offset=0;offset<7;offset++) {
      var label=document.createElement('span');
      label.textContent=formatDate(new Date(2024,5,16+offset),{weekday:'short'});
      weekdays.appendChild(label);
    }
  }
  paintWeekdays();


  var where = element('stationWhere'), configForm = element('stationConfig');
  var toggle = element('stationConfigToggle');
  var address = element('stationAddress'), room = element('stationRoom');
  var account = element('stationUser'), password = element('stationPassword');
  var notice = element('stationNotice');
  var save = element('stationSave'), status = element('stationMessage');
  var controls = element('stationControls'), folder = element('stationFolder'), retry = element('stationRetry');
  var files = element('stationFiles'), days = element('stationDays'), monthInput = element('stationMonth');
  var monthCount = element('stationMonthCount'), listTitle = element('stationListTitle'), waitingNote = element('stationWaiting');
  var station = null, initialized = false, generation = 0, playingGeneration = 0;
  var busy = false, failed = false, draft = false, connected = false;
  var selected = '', month = '', rows = [], pollTimer = 0, hasPending = false;
  var incomplete = element('stationIncomplete'), skipEvents = element('stationSkipEvents');
  var playbackFeedback = element('onlinePlaybackFeedback'), playbackNote = element('onlinePlaybackNote');
  var skipTimer = 0, previousPlayButton = null, listScroll = 0;
  var durationCache = new Map(), dayCandidate = null, durationBusy = false, durationTimer = 0;
  var cache = [], cacheKey = 'station-calendar-v1';
  try { cache = JSON.parse(localStorage.getItem(cacheKey)) || []; } catch (ignored) {}
  if (!Array.isArray(cache)) cache = [];

  function cachedMatch(entry) {
    return entry.sourceId === station.sourceId && entry.room === station.room;
  }
  function remember(result,latest) {
    if (!station.sourceId) return;
    var snapshot = {sourceId:station.sourceId,room:station.room,folder:folder.value,
      folders:Array.prototype.map.call(folder.options,function(o) { return {name:o.dataset.traditionalName,path:o.value}; }),
      result:result,latest:latest,at:Date.now()};
    cache = [snapshot].concat(cache.filter(function (e) {
      if (!cachedMatch(e) || e.folder !== folder.value) return true;
      if (latest) e.latest = false;
      if (!latest && e.latest && e.result.month === result.month) snapshot.latest = true;
      return e.result.month !== result.month;
    })).slice(0,8);
    try { localStorage.setItem(cacheKey,JSON.stringify(cache)); } catch (ignored) {}
  }

  var lastMessage = [], playbackKeys = [];
  function message(raw, faulty, template) {
    lastMessage = [raw, faulty, template];
    var detail = text(raw || '');
    status.textContent = template ? AppLanguage.format(template, detail.replace(/[.。]$/,'')) : detail;
    status.classList.toggle('station-error', !!faulty);
  }
  function playbackMessage(keys) {
    playbackKeys = Array.isArray(keys) ? keys : keys ? [keys] : [];
    playbackNote.textContent = playbackKeys.map(text).join(' · ');
    playbackFeedback.hidden = playbackKeys.length === 0 && skipEvents.hidden;
  }
  function showForm(show) {
    configForm.hidden = !show;
    toggle.textContent = show ? '收起设置' : '更换站源';
    toggle.setAttribute('aria-expanded', String(show));
  }
  function fill(config) {
    station = config;
    address.value = config.address;
    room.value = config.room;
    account.value = config.user;
    password.value = '';
    password.placeholder = config.hasPassword ? '已保存，留空继续使用' : '公开站留空';
    where.textContent = [config.room,config.address].filter(Boolean).join(' · ');
    if (!config.address) where.textContent = '尚未配置录播站';
    notice.textContent = '请输入 Bilirec 后端地址。只填数字 IP 或 localhost 时默认用 HTTP 8080 端口。需要登录的站源可填写账号和密码。';
    draft = false;
  }
  toggle.onclick = function () { showForm(configForm.hidden); };
  configForm.addEventListener('input', function () { draft = true; });
  address.oninput = function () {
    if (station && address.value !== station.address) {
      password.value = '';
      password.placeholder = '公开站留空';
    }
  };

  function clearResults() {
    files.textContent = '';
    listTitle.hidden = waitingNote.hidden = incomplete.hidden = true;
    dayCandidate = null; clearTimeout(durationTimer);
    rows = []; hasPending = false;
    clearTimeout(pollTimer);
  }
  function setBusy(on) {
    busy = on;
    save.disabled = on;
    retry.disabled = on;
    controls.setAttribute('aria-busy', String(on));
    folder.disabled = on;
    ['stationPrev','stationNext','stationLatest','stationRefresh','stationMonth'].forEach(function(id) {
      element(id).disabled = on;
    });
  }
  function fillFolders(entries,remembered) {
    folder.textContent = '';
    entries.forEach(function (entry) {
      var option = document.createElement('option');
      ReplayTraditional.setName(option,entry.name); option.value = entry.path;
      folder.appendChild(option);
      if (entry.path === remembered || !remembered && entry.name === station.room) option.selected = true;
    });
    controls.hidden = false;
  }
  function connect(action, values) {
    var turn = ++generation;
    ++playingGeneration;
    skipEvents.hidden = true;
    if (action === 'save') {
      if (window.replayCloseOnline) window.replayCloseOnline();
    }
    connected = false;
    failed = false;
    retry.hidden = true;
    setBusy(true);
    var snapshot = action === 'connect' && cache.find(function(e) { return cachedMatch(e) && e.latest; });
    if (snapshot) {
      fillFolders(snapshot.folders,snapshot.folder);
      displayMonth(snapshot.result,selected);
      message('正在连接，先显示上次读取的录像日历…');
    } else {
      controls.hidden = true; clearResults(); month = selected = '';
      message('正在连接录播站…');
    }
    request(action, values).then(function (result) {
      if (turn !== generation) return;
      connected = true;
      fill(result.config);
      fillFolders(result.folders,action === 'save' ? '' : folder.value);
      showForm(false);
      browse('',false);
    }).catch(function (error) {
      if (turn !== generation) return;
      if (error.savedConfig) fill(error.savedConfig);
      setBusy(false);
      failed = true;
      retry.hidden = false;
      if (snapshot) {
        message(error.message,true,'{0}。当前显示上次同步的日历，已下载录像可直接本地播放。');
        if (!error.temporary) showForm(true);
      } else {
        clearResults(); controls.hidden = true;
        message(error.message,true,'{0}。可重新连接或更换站源。');
        showForm(!error.temporary);
      }
    });
  }
  configForm.onsubmit = function (event) {
    event.preventDefault();
    if (busy) return;
    var endpoint = address.value.trim();
    if (!endpoint) {address.focus();return;}
    var bridge = window.StationBridge;
    if (bridge && typeof bridge.normalizeAddress === 'function') {
      endpoint = bridge.normalizeAddress(endpoint) || endpoint;
    }
    if (account.value.trim() && /^http:\/\//i.test(endpoint) &&
        !window.confirm('这个地址使用 HTTP，密码将以明文传输。继续连接？')) return;
    draft = false;
    connect('save', {builtIn:false, address:endpoint, room:room.value,
      user:account.value, password:password.value});
    password.value = '';
  };

  function pad(n) { return n < 10 ? '0' + n : String(n); }
  function today() {
    var d = new Date();
    return String(d.getFullYear()) + pad(d.getMonth()+1) + pad(d.getDate());
  }
  function size(value) {
    if (!value || value < 1) return '';
    var mb = value / (1024 * 1024);
    return mb < 1024 ? mb.toFixed(mb < 10 ? 1 : 0) + ' MB' : (mb / 1024).toFixed(2) + ' GB';
  }
  function pendingRow(row) { return row.waiting || row.recording || !/\.mp4$/i.test(row.name); }
  function safeRow(row) {
    return row && typeof row.name === 'string' && typeof row.path === 'string' &&
      /\.(mp4|flv|fmp4|ts)$/i.test(row.name) && !/\.(jsonl|xml|vtt|srt|ass|ssa|json|lrc|txt)\.(flv|mp4|fmp4|ts)$/i.test(row.name) &&
      row.name === row.path.slice(row.path.lastIndexOf('/') + 1) && !row.is_dir;
  }
  function addFile(row,index) {
    var waiting = pendingRow(row), rawOnly = !/\.mp4$/i.test(row.name);
    var li = document.createElement('li'), button = document.createElement('button');
    button.type = 'button'; button.className = 'station-play-button quiet';
    button.textContent = waiting ? '等待转换为 MP4' : '在线播放';
    button.setAttribute('aria-label',text(button.textContent)+' '+ReplayTraditional.display(row.name));
    var details = document.createElement('div'), title = document.createElement('strong');
    ReplayTraditional.setName(title,row.name); title.title = row.name;
    details.appendChild(title);
    var meta = document.createElement('small');
    meta.textContent = ['第 ' + (index + 1) + ' 段',row.recording ? '录制中' : rawOnly ? '仅本地播放' : waiting ? '等待 MP4' : '',size(row.size)]
      .filter(Boolean).map(text).join(' · ');
    details.appendChild(meta);
    var timing=document.createElement('small');
    timing.className='station-timing'; details.appendChild(timing);
    var actions = document.createElement('div');
    actions.className = 'station-file-actions';
    li.appendChild(details); li.appendChild(actions); actions.appendChild(button);
    button.hidden = rawOnly;
    button.disabled = !connected || waiting;
    if (waiting) li.className = 'station-pending';
    button.onclick = function () { if (connected && !waiting) play(row,button); };
    if (window.replayAddDownloadButton) {
      var rawFiles = Array.isArray(row.rawFiles) ? row.rawFiles :
        row.flv ? [row.flv] : /\.mp4$/i.test(row.name) ? [] : [row];
      if (!waiting) window.replayAddDownloadButton(actions,row,connected);
      rawFiles.forEach(function(raw) {
        if (safeRow(raw) && /\.(flv|fmp4|ts)$/i.test(raw.name) && raw.sourceId === row.sourceId &&
            raw.path.replace(/\.[^.]+$/,'') === row.path.replace(/\.[^.]+$/,''))
          window.replayAddDownloadButton(actions,raw,connected && !raw.recording);
      });
      if (!rawFiles.length) window.replayAddDownloadButton(actions,row,false,true);
    }
    files.appendChild(li);
  }
  function displayMonth(result,day) {
    rows = (result.items || []).filter(function(row) {
      return safeRow(row) && (!row.sourceId || row.sourceId===station.sourceId);
    }).map(function(row) {
      return row.sourceId ? row : Object.assign({},row,{sourceId:station.sourceId});
    });
    month = result.month || today().slice(0,6);
    var counts = Object.create(null);
    rows.forEach(function (row) {
      var key = (row.timestamp || '').slice(0,8);
      counts[key] = (counts[key] || 0) + 1;
    });
    var keys = Object.keys(counts).sort();
    selected = day && day.slice(0,6) === month && counts[day] ? day : keys[keys.length-1] || '';
    var year = Number(month.slice(0,4)), mm = Number(month.slice(4));
    monthInput.value = month.slice(0,4) + '-' + month.slice(4);
    element('stationMonthLabel').textContent = formatDate(new Date(year,mm-1,1),{year:'numeric',month:'long'});
    monthCount.textContent = '本月有录像 ' + keys.filter(Boolean).length + ' 天';
    var length = new Date(year,mm,0).getDate(), offset = new Date(year,mm-1,1).getDay();
    var fragment = document.createDocumentFragment(), now = today();
    for (var i=0; i<offset; i++) fragment.appendChild(document.createElement('span'));
    for (var n=1; n<=length; n++) {
      var key = month + pad(n), count = counts[key] || 0;
      var button = document.createElement('button'), detail = document.createElement('small');
      button.type = 'button'; button.setAttribute('data-date',key);
      button.textContent = String(n); button.disabled = !count;
      detail.textContent = count ? count + '段' : '—';
      button.appendChild(detail);
      var date=formatDate(new Date(year,mm-1,n),{month:'long',day:'numeric'});
      var summary=count ? count+' 段录播' : '无录像';
      var dayState=key === now ? ['今天',summary] : [summary];
      if (window.AppLanguage) dayState=dayState.map(AppLanguage.text);
      button.setAttribute('aria-label',[date].concat(dayState).join(' · '));
      button.setAttribute('aria-pressed',String(key === selected));
      if (key === now) button.className = 'station-today';
      fragment.appendChild(button);
    }
    days.textContent = ''; days.appendChild(fragment);
    renderDay();
  }
  function renderDay() {
    var found = rows.filter(function(row) { return (row.timestamp || '').slice(0,8) === selected; });
    files.textContent = ''; found.forEach(addFile);
    listTitle.hidden = false;
    if (selected) {
      var date=formatDate(new Date(+selected.slice(0,4),+selected.slice(4,6)-1,+selected.slice(6)),{month:'long',day:'numeric'});
      var count=found.length+' 段录播';
      listTitle.textContent=date+' · '+(window.AppLanguage ? AppLanguage.text(count) : count);
    } else listTitle.textContent=found.length ? AppLanguage.format('未标注录制日期 · {0}',text(found.length+' 段录播')) : '这个月还没有录像';
    hasPending = found.some(pendingRow);
    waitingNote.hidden = !hasPending;
    waitingNote.textContent = '仅 MP4 支持在线播放。录制完成的 FLV、fMP4 和 TS 可下载后本地播放。本页每 20 秒检查一次。';
    dayCandidate=found;
    clearTimeout(durationTimer);
    incomplete.hidden=true;
    checkDayDuration();
    if(window.ReplayMerge)ReplayMerge.render(files,found,connected,play,pendingRow);
    scheduleRefresh();
  }
  // Interpret the station's calendar stamps as wall clocks, independently of device DST.
  function wall(row) {
    var s=row.timestamp || '', m=/^(\d{4})(\d\d)(\d\d)_([01]\d|2[0-3])([0-5]\d)([0-5]\d)$/.exec(s);
    if (!m || +m[2]<1 || +m[2]>12 || +m[3]<1 || +m[3]>new Date(Date.UTC(+m[1],+m[2],0)).getUTCDate()) return null;
    return Date.UTC(+m[1],+m[2]-1,+m[3],+m[4],+m[5],+m[6])/1000;
  }
  function clock(s) {
    s=Math.round(s);
    return pad(Math.floor(s/3600))+':'+pad(Math.floor(s/60)%60)+':'+pad(s%60);
  }
  function label(str) {return window.AppLanguage ? AppLanguage.text(str) : str;}
  function timingKey(row) {return JSON.stringify([row.sourceId,row.path,row.size]);}
  function checkDayDuration() {
    if (!dayCandidate || !dayCandidate.length) return;
    var pending=null, missing=false, gaps=[], overlaps=[], previous=null, tolerance=60;
    var cards=files.querySelectorAll('.station-timing');
    dayCandidate.forEach(function(row,i) {
      var key=timingKey(row), known=durationCache.get(key), start=wall(row);
      var seconds=Number(row.seconds || row.durationSeconds) || (known && known.seconds);
      if (!(seconds>0 && seconds<31536000) || pendingRow(row)) seconds=0;
      var need=!seconds && !pendingRow(row) && row.size>0 && (!known || known.until<=Date.now());
      if (need && !pending) pending=row;
      var end=start!==null && seconds ? Math.round(start+seconds) : null;
      var endText=end===null ? '—' : new Date(end*1000).toISOString().slice(Math.floor(start/86400)===Math.floor(end/86400)?11:5,19).replace('T',' ');
      var meta=label('开录时间')+' '+(start===null?'—':clock(start%86400))+' · '+label('时长')+' '+(seconds?clock(seconds):need&&connected?'…':'—')+' · '+label('停录时间')+' '+endText;
      if (cards[i] && cards[i].textContent!==meta) cards[i].textContent=meta;
      if (start===null || !seconds) missing=true;
      if (i && start!==null && previous!==null) {
        var delta=start-previous, pair='#'+i+' → #'+(i+1)+' ';
        if(delta>tolerance) gaps.push(pair+label('间隔')+' '+clock(delta));
        if(delta < -tolerance) overlaps.push(pair+label('重叠')+' '+clock(-delta));
      }
      previous=end;
    });
    var summary=[];
    if (dayCandidate.length>1) {
      if(gaps.length) summary.push(label('录制可能不完整'));
      else if(missing) summary.push(label(pending && connected?'正在核对各段时长':'时间信息不足，暂无法判断完整性'));
      else summary.push(label('录制完整（相邻间隔不超过 60 秒）'));
      summary=summary.concat(gaps,overlaps);
      if(missing && gaps.length)summary.push(label('部分时长待确认'));
    } else if (!missing && previous-wall(dayCandidate[0])<2700) {
      summary.push(label('当天录像总时长不足 45 分钟，录制可能不完整。'));
    }
    incomplete.hidden=!summary.length;
    incomplete.textContent=summary.join('\n');
    incomplete.classList.toggle('station-gap',gaps.length>0);
    if (durationBusy || !connected || !visible()) return;
    if (!pending) {
      if (missing && dayCandidate.some(function(r){return !pendingRow(r) && r.size>0;})) {
        clearTimeout(durationTimer); durationTimer=setTimeout(checkDayDuration,61000);
      }
      return;
    }
    durationBusy=true;
    var key=timingKey(pending);
    request('duration',{sourceId:pending.sourceId,path:pending.path,size:pending.size},null,45000).then(function(result){
      var seconds=Number(result && result.seconds);
      return seconds>0 && seconds<31536000?seconds:0;
    },function(){return 0;}).then(function(seconds){
      durationBusy=false;
      durationCache.set(key,{seconds:seconds,until:Date.now()+(seconds?3600000:60000)});
      if(durationCache.size>Math.max(512,(dayCandidate||[]).length+2))durationCache.delete(durationCache.keys().next().value);
      checkDayDuration();
    });
  }
  days.onclick = function(event) {
    var target = event.target.closest('button[data-date]');
    if (!target || target.disabled) return;
    selected = target.getAttribute('data-date');
    Array.prototype.forEach.call(days.querySelectorAll('button'),function(button) {
      button.setAttribute('aria-pressed',String(button === target));
    });
    renderDay();
  };
  function visible() {
    return !page.hidden && !document.hidden && (!window.isOnlinePageVisible || window.isOnlinePageVisible());
  }
  function scheduleRefresh() {
    clearTimeout(pollTimer); pollTimer = 0;
    if (!hasPending || !connected || !visible() || draft) return;
    pollTimer = setTimeout(function() {
      pollTimer = 0;
      if (visible() && !busy && !draft) browse(month,true);
    },20000);
  }
  function browse(requested,quiet) {
    clearTimeout(pollTimer);
    var turn = ++generation, previous = selected;
    var snapshot = cache.find(function(e) {
      return cachedMatch(e) && e.folder === folder.value && (requested ? e.result.month === requested : e.latest);
    });
    var matching = requested && requested === month && !controls.hidden;
    if (!matching && snapshot) displayMonth(snapshot.result,previous);
    else if (!matching && !quiet) { clearResults(); days.textContent=''; monthCount.textContent=''; }
    if (!connected) {
      if (snapshot) {
        displayMonth(snapshot.result,previous);
        message('正在查看上次同步的录像日历。已下载录像可本地播放，重新连接后也可在线播放。');
      } else {
        month = requested || today().slice(0,6);
        element('stationMonthLabel').textContent = formatDate(new Date(+month.slice(0,4),+month.slice(4)-1,1),{year:'numeric',month:'long'});
        monthInput.value = month.slice(0,4)+'-'+month.slice(4);
        monthCount.textContent = '这个月尚未同步';
        message('请重新连接录播站，读取这个月的录像。',true);
      }
      return;
    }
    setBusy(true); retry.hidden = true;
    if (!quiet) message('正在读取录像日历…');
    request('browse',{folder:folder.value,month:requested,sourceId:station.sourceId}).then(function(result) {
      if (turn !== generation) return;
      failed = false; setBusy(false);
      remember(result,!requested);
      displayMonth(result,requested ? previous : '');
      if (!requested && !rows.length) {
        message('这个主播文件夹里还没有 MP4、FLV、fMP4 或 TS 录像。可以切换主播或录播站。');
        showForm(true);
      } else message('');
    }).catch(function(error) {
      if (turn !== generation) return;
      setBusy(false); failed = true; retry.hidden = false;
      if (!error.temporary) {
        connected = false;
        if (!snapshot) {clearResults(); controls.hidden = true;}
        if (!quiet) showForm(true);
      }
      if (snapshot) displayMonth(snapshot.result,previous);
      message(error.message,true,snapshot ? '{0}。当前显示上次同步的日历，已下载录像可直接本地播放。' : '');
      scheduleRefresh();
    });
  }
  function moveMonth(amount) {
    var now = month || today().slice(0,6);
    var d = new Date(Number(now.slice(0,4)), Number(now.slice(4))-1+amount,1);
    if (d.getFullYear() < 1000 || d.getFullYear() > 9999) return;
    browse(String(d.getFullYear())+pad(d.getMonth()+1),false);
  }
  element('stationPrev').onclick = function() { moveMonth(-1); };
  element('stationNext').onclick = function() { moveMonth(1); };
  monthInput.onchange = function() {
    if (/^[1-9][0-9]{3}-(0[1-9]|1[0-2])$/.test(monthInput.value)) browse(monthInput.value.replace('-',''),false);
  };
  folder.onchange = function() { month = selected = ''; browse('',false); };
  element('stationLatest').onclick = function() { browse('',false); };
  element('stationRefresh').onclick = function() {
    if (connected) browse(month,false); else connect('connect');
  };
  retry.onclick = function() {
    if (draft) { message('请先保存当前填写的站源设置。'); return; }
    if (connected && month) browse(month,false); else connect('connect');
  };
  document.addEventListener('visibilitychange',function() {scheduleRefresh(); checkDayDuration();});

  function play(row,button) {
    if (pendingRow(row) || !connected) return;
    var turn = ++playingGeneration;
    previousPlayButton = button;
    listScroll = page.scrollTop;
    clearTimeout(skipTimer);
    skipEvents.hidden = true;
    message('正在缓冲视频并读取弹幕、字幕…');
    var params = {path:row.path,sourceId:row.sourceId};
    var missing = [];
    var opening = request('play',params).then(function(data) {
      if (turn !== playingGeneration) return null;
      if (!window.replayOpenOnline({url:data.url,title:data.title,start:true,loadingEvents:true,loadingSubs:true,recording:params})) {
        throw new Error('无法启动这个录像链接');
      }
      clearTimeout(pollTimer);
      message('');
      playbackMessage('正在读取弹幕与字幕…');
      skipTimer = setTimeout(function() {
        if (turn !== playingGeneration) return;
        skipEvents.hidden = false;
        playbackMessage('弹幕仍在读取。');
        skipEvents.onclick = function() {
          skipEvents.hidden = true;
          window.replayOnlineData(data.url,[],undefined);
          playbackMessage('正在后台读取弹幕。');
        };
      },4500);
      return data.url;
    }).catch(function(error) {
      if (turn === playingGeneration) message(error.message,true);
      return null;
    });
    ['events','subs'].forEach(function(slot) {
      var unavailable = slot === 'events' ? '弹幕暂不可用' : '字幕暂不可用';
      var loading = request(slot,params).then(function(result) {
        if (result[slot+'Error']) throw new Error(unavailable);
        var raw = result[slot];
        if (!raw || turn !== playingGeneration) return [];
        if (slot==='subs') return window.BilirecFiles.parseSubtitles(raw,'字幕.vtt');
        return window.BilirecFiles.parseEvents(raw,raw.trim().charAt(0)==='<' ? '弹幕.xml' : '弹幕.jsonl');
      }).catch(function() {missing.push(unavailable); return [];});
      Promise.all([opening,loading]).then(function(result) {
        if (!result[0] || turn !== playingGeneration) return;
        if (slot==='events') {
          clearTimeout(skipTimer);
          skipEvents.hidden = true;
          window.replayOnlineData(result[0],result[1],undefined);
        } else window.replayOnlineData(result[0],undefined,result[1]);
        playbackMessage(missing);
      });
    });
  }

  window.replayStationPlaybackEnded = function () {
    ++playingGeneration;
    clearTimeout(skipTimer); skipEvents.hidden = true; skipEvents.onclick = null;
    playbackMessage('');
    if (previousPlayButton && document.documentElement.contains(previousPlayButton)) previousPlayButton.focus();
    if (previousPlayButton) page.scrollTop = listScroll;
    previousPlayButton = null;
    scheduleRefresh(); checkDayDuration();
  };
  window.replayCancelStationOpening = function () {
    if (previousPlayButton) {++playingGeneration; previousPlayButton = null; message('');}
  };

  window.enterOnlinePage = function () {
    if (window.replayRefreshDownloadState) window.replayRefreshDownloadState();
    if (initialized) {
      if (!busy && failed && !draft) connect('connect');
      else if (!busy) {scheduleRefresh(); checkDayDuration();}
      return;
    }
    initialized = true;
    setBusy(true);
    request('settings').then(function (config) {
      fill(config);
      if (config.address) connect('connect');
      else {
        setBusy(false);
        retry.hidden=true;
        showForm(true);
      }
    }).catch(function (error) {
      setBusy(false);
      message(error.message, true);
      showForm(true);
    });
  };
  document.addEventListener('replay-language-changed',function() {
    paintWeekdays();
    message.apply(null,lastMessage);
    playbackMessage(playbackKeys);
    if (month && !controls.hidden) displayMonth({month:month,items:rows}, selected);
  });
}());
