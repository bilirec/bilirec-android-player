(function () {
  'use strict';
  var get = function (id) {return document.getElementById(id);};
  var player = window.replayPlayer;
  var current = 'local', onlineEntry = '', browserTheme = window.matchMedia('(prefers-color-scheme: dark)');
  var theme = read('theme','system');
  var browseAllHistory = read('browseAllWhenUnfollowed',true) !== false;
  var showEmoteResult = read('showEmoteResult',false) === true;
  var previewReleaseUntil = 0;
  var titles = {local:'localPage',online:'onlineTabPage',settings:'settingsPage'};
  var layers = {chat:'弹幕',sc:'醒目留言（SC）',gift:'礼物',guard:'上舰',subtitles:'字幕'};
  var sliders = [
    ['fontScale','弹幕字号',.65,1.6,.05,1,'%'],
    ['opacity','弹幕不透明度',.25,1,.05,1,'%'],
    ['speed','飞行速度',.6,1.8,.05,1,'×'],
    ['area','弹幕覆盖画面',.25,1,.01,.78,'%'],
    ['density','弹幕轨道密度',.5,1,.05,1,'%'],
    ['outline','弹幕描边',0,4,.1,2.6,'px'],
    ['chatOffset','互动延后',-30,30,.1,0,'秒'],
    ['cardScale','互动卡片大小（SC、礼物 / 上舰）',.75,1.75,.01,1,'%'],
    ['scTopInset','SC 距画面上边缘',0,.12,.005,.04,'%'],
    ['scSideInset','SC 距画面侧边缘',0,.12,.005,.04,'%'],
    ['noticeBottomInset','礼物 / 上舰距画面下边缘',.20,.32,.005,.23,'%'],
    ['noticeSideInset','礼物 / 上舰距画面侧边缘',0,.12,.005,.02,'%'],
    ['subtitleScale','字幕字号',.60,1.6,.05,1,'%'],
    ['subtitleBackground','字幕底色浓度',0,.9,.01,.73,'%'],
    ['subtitleOffset','字幕延后',-30,30,.1,0,'秒']
  ];
  var defaults = {subtitleX:.5,subtitleY:.96,subtitleColor:'#ffffff',scLeft:false,chatLayer:'cards',cardScaleVersion:2};
  Object.keys(layers).forEach(function (key) {defaults[key] = true;});
  sliders.forEach(function (row) {defaults[row[0]] = row[5];});
  var storedLayers = read('layers',{}) || {};
  // An older global delay has no recording or subtitle-track identity.
  var migrated = Object.prototype.hasOwnProperty.call(storedLayers,'subtitleOffset');
  delete storedLayers.subtitleOffset;
  delete defaults.subtitleOffset;
  var settings = Object.assign({},defaults,storedLayers);
  function splitInset(oldKey, vertical, side) {
    if (!(oldKey in storedLayers)) return;
    var value = storedLayers[oldKey];
    if (typeof value === 'number' && isFinite(value)) {
      [vertical,side].forEach(function (key) {
        if (!(key in storedLayers)) settings[key] = Math.max(0,Math.min(.12,value));
      });
    }
    delete settings[oldKey];
    migrated = true;
  }
  splitInset('scInset','scTopInset','scSideInset');
  splitInset('noticeInset','noticeBottomInset','noticeSideInset');
  settings.chatLayer=ReplayLayerSettings.chatLayer(storedLayers);
  var normalizedBottom=ReplayLayerSettings.noticeBottom(settings.noticeBottomInset);
  if ('chatOnTop' in settings || ('chatLayer' in storedLayers && settings.chatLayer!==storedLayers.chatLayer)
      || normalizedBottom!==settings.noticeBottomInset) migrated=true;
  delete settings.chatOnTop;
  settings.noticeBottomInset=normalizedBottom;
  settings.subtitleColor = normalizeColor(settings.subtitleColor) || defaults.subtitleColor;
  if (storedLayers.cardScaleVersion !== 2 && typeof storedLayers.cardScale === 'number') {
    // Adopt the new default, but preserve a previously customized visual scale.
    var oldScale = storedLayers.cardScale;
    settings.cardScale = oldScale===1 ? 1 : Math.max(.75,Math.min(1.75,Math.round(oldScale/.8*100)/100));
    settings.cardScaleVersion = 2;
    migrated = true;
  }
  if (migrated) save('layers',settings);
  var savedLayers=Object.assign({},settings), editedLayers=new Set();
  var exportSettings = Object.assign({maxHeight:0,quality:'high',maxFps:60,throttle:false,
    videoBitrateMode:'auto',manualVideoMbps:null},read('export',{}));

  function read(name, fallback) {
    try {
      var raw = window.PlayerWindow && PlayerWindow.getPreference ? PlayerWindow.getPreference(name) : localStorage.getItem(name);
      return raw ? JSON.parse(raw) : fallback;
    } catch (error) {return fallback;}
  }
  function save(name,value) {
    try {
      if (window.PlayerWindow && PlayerWindow.setPreference) PlayerWindow.setPreference(name,JSON.stringify(value));
      else localStorage.setItem(name,JSON.stringify(value));
    } catch (error) {}
  }
  function node(tag,label,className,parent) {
    var element = document.createElement(tag);
    if (label) element.textContent = label;
    if (className) element.className = className;
    if (parent) parent.appendChild(element);
    return element;
  }
  function button(parent,label,action,className) {
    var el = node('button',label,className || 'quiet',parent);
    el.type = 'button'; el.onclick = action; return el;
  }
  function group(parent,title) {
    var section = node('section','','settingGroup',parent);
    node('h2',title,'',section);
    return section;
  }
  function boolRow(parent,label,checked,onchange) {
    var row = node('label','','settingRow',parent);
    node('span',label,'',row);
    var input = node('input','','',row); input.type = 'checkbox'; input.checked = checked;
    input.onchange = function () {onchange(input.checked);};
    return input;
  }
  function selectRow(parent,label,choices,value,change) {
    var row = node('label','','settingRow selectSetting',parent); node('span',label,'',row);
    var select = node('select','','',row);
    choices.forEach(function (choice) {
      var option = node('option',choice[1],'',select);
      option.value = choice[0];
    });
    select.value = value; select.onchange = function () {change(select.value);};
    return select;
  }
  function normalizeColor(value) {
    var hex = String(value).trim().replace(/^#/,'').toLowerCase();
    if (/^[0-9a-f]{3}$/.test(hex)) hex = hex.replace(/./g,'$&$&');
    return /^[0-9a-f]{6}$/.test(hex) ? '#' + hex : '';
  }
  function subtitleColorRow(parent) {
    var box = node('details','','subtitleColor',parent);
    box.dataset.setting='subtitleColor';
    var summary = node('summary','','',box);
    node('span','字幕颜色','',summary);
    var swatch = node('span','','colorSwatch',summary);
    var valueText = node('span','','colorValue',summary);
    var palette = node('div','','colorPalette',box);
    var presets = [['白色','#ffffff'],['黄色','#ffdf70'],['粉色','#ffaad2'],['浅蓝','#91d9ff'],['浅绿','#9ceab2'],['黑色','#000000']];
    var buttons = presets.map(function (preset) {
      var choice = button(palette,'',function () {choose(preset[1],true);},'colorPreset');
      choice.style.backgroundColor = preset[1];
      choice.setAttribute('aria-label',preset[0]);
      choice.title = preset[0];
      return choice;
    });
    var rgb = ['红','绿','蓝'].map(function (label) {
      var row = node('label','','settingRow colorChannel',box);
      node('span',label,'',row);
      var slider = node('input','','',row);
      slider.type='range'; slider.min=0; slider.max=255; slider.step=1;
      slider.setAttribute('aria-label','字幕颜色：'+label);
      var out = node('output','','',row);
      slider.oninput = function () {
        var hex = rgb.map(function (ch) {return ('0'+Number(ch.slider.value).toString(16)).slice(-2);}).join('');
        choose('#'+hex,false);
      };
      slider.onchange = updateSettings;
      return {slider:slider,out:out};
    });
    var hexRow = node('label','','settingRow hexColor',box);
    node('span','十六进制色值','',hexRow);
    var input = node('input','','',hexRow);
    input.type='text'; input.maxLength=7; input.placeholder='#ffffff';
    input.autocomplete='off'; input.spellcheck=false;
    function display(color) {
      swatch.style.backgroundColor=color;
      valueText.textContent=color;
      input.value=color;
      rgb.forEach(function (ch,i) {
        ch.slider.value=parseInt(color.slice(i*2+1,i*2+3),16);
        ch.out.textContent=ch.slider.value;
      });
      buttons.forEach(function (choice,i) {choice.setAttribute('aria-pressed',String(color===presets[i][1]));});
    }
    function choose(color,persist) {
      settings.subtitleColor=color;
      display(color);
      if (persist) updateSettings(); else player.options(settings,false);
    }
    input.onchange=function () {
      var color=normalizeColor(input.value);
      if (color) choose(color,true);
      else {display(settings.subtitleColor);player.say('请输入 3 位或 6 位十六进制色值，例如 #ffaa33');}
    };
    input.onkeydown=function (event) {if (event.key === 'Enter') input.blur();};
    display(settings.subtitleColor);
  }
  function openExternal(destination) {
    if (window.PlayerWindow && PlayerWindow.openResource) PlayerWindow.openResource(destination);
    else window.open(destination,'_blank','noopener');
  }
  function applyTheme() {
    var systemDark = window.PlayerWindow && PlayerWindow.systemDark ? PlayerWindow.systemDark() : browserTheme.matches;
    var dark = theme === 'dark' || (theme === 'system' && systemDark);
    document.body.classList.toggle('light',!dark);
    document.querySelector('meta[name="theme-color"]').content =
      getComputedStyle(document.querySelector('.appbar')).backgroundColor;
    get('themeButton').textContent = dark ? '🌙' : '☀';
    get('themeButton').setAttribute('title',dark ? '深色外观' : '浅色外观');
    if (window.PlayerWindow && PlayerWindow.applyTheme) PlayerWindow.applyTheme(dark);
  }
  function showTheme() {
    var host = get('themeSheet'); host.textContent = '';
    [['system','◐  跟随系统'],['light','☀  浅色'],['dark','🌙  深色']].forEach(function (entry) {
      button(host,entry[1] + (theme === entry[0] ? '  ✓' : ''),function () {
        theme = entry[0]; save('theme',theme); applyTheme(); player.closeSheet(); fillSettings();
      },'speedChoice' + (theme === entry[0] ? ' selected' : ''));
    });
    player.sheets('theme','主题外观');
  }
  get('themeButton').onclick = showTheme;
  browserTheme.addListener(applyTheme);
  window.replaySystemThemeChanged = applyTheme;

  function markLayer(key) {
    if (current!=='settings') return;
    editedLayers.add(key);
    var row=get('settingsContent').querySelector('[data-setting="'+key+'"]');
    if (row) row.classList.add('layerEdited');
  }
  function updateSettings() {
    Object.keys(settings).forEach(function(key){
      if (savedLayers[key]!==settings[key]) markLayer(key);
    });
    savedLayers=Object.assign({},settings);
    save('layers',settings); player.options(settings,false);
  }
  window.persistReplayOptions = function (values) {
    settings=Object.assign({},settings,values);delete settings.subtitleOffset;save('layers',settings);
    savedLayers=Object.assign({},settings);
  };
  function protectRange(input) {
    if (!window.PointerEvent) return;
    // The wrapper receives touches so the native thumb cannot jump on contact.
    // The range itself stays focusable and continues to handle keyboard/AT input.
    var rail=node('span','','layerRange'), gesture=null;
    input.parentNode.insertBefore(rail,input);rail.appendChild(input);
    function preview(value) {
      var old=input.value;
      input.value=value;
      if (input.value!==old) input.dispatchEvent(new Event('input',{bubbles:true}));
    }
    function position(x) {
      var bounds=input.getBoundingClientRect(), inset=Math.min(8,bounds.width/2);
      var fraction=Math.max(0,Math.min(1,(x-bounds.left-inset)/Math.max(1,bounds.width-2*inset)));
      return Number(input.min)+fraction*(Number(input.max)-Number(input.min));
    }
    function intent(event) {
      if (gesture.axis) return;
      var dx=Math.abs(event.clientX-gesture.x), dy=Math.abs(event.clientY-gesture.y);
      if (dy>=7 && dy>=dx) gesture.axis='vertical';
      else if (dx>=7 && dx>dy*1.35) gesture.axis='horizontal';
    }
    rail.onpointerdown=function(event){
      if (gesture || input.disabled || !event.isPrimary || event.button!==0) return;
      event.preventDefault();
      gesture={id:event.pointerId,x:event.clientX,y:event.clientY,initial:input.value,axis:''};
      rail.setPointerCapture(event.pointerId);
    };
    rail.onpointermove=function(event){
      if (!gesture || event.pointerId!==gesture.id) return;
      intent(event);
      if (gesture.axis==='horizontal') preview(position(event.clientX));
    };
    rail.onpointerup=function(event){
      if (!gesture || event.pointerId!==gesture.id) return;
      intent(event);
      var tap=Math.max(Math.abs(event.clientX-gesture.x),Math.abs(event.clientY-gesture.y))<7;
      if (gesture.axis==='horizontal' || (!gesture.axis && tap)) {
        input.focus({preventScroll:true});
        preview(position(event.clientX));
        if (input.value!==gesture.initial) input.dispatchEvent(new Event('change',{bubbles:true}));
      }
      gesture=null;
    };
    rail.onpointercancel=rail.onlostpointercapture=function(event){
      if (!gesture || event.pointerId!==gesture.id) return;
      if (gesture.axis==='horizontal') preview(gesture.initial);
      gesture=null;
    };
    rail.onclick=function(event){if(event.target===rail)event.preventDefault();};
  }
  function offsetControl(parent,spec) {
    var key=spec[0], label=spec[1], scoped=key==='subtitleOffset';
    var box=node('div','','offsetControl',parent);
    box.dataset.setting=key;
    var row=node('label','','settingRow',box);
    node('span',label,'',row);
    var input=node('input','','',row);
    input.type='range';input.min=spec[2];input.max=spec[3];input.step=spec[4];input.setAttribute('aria-label',label);
    var out=node('output','','',row);
    var hint=node('p','','',box);
    hint.id=key+'Hint';hint.setAttribute('aria-live','polite');input.setAttribute('aria-describedby',hint.id);
    var actions=node('div','','offsetActions',box);
    var stage='locked', saved=0;
    function display(n){return n===0 ? '同步（0 秒）' : (n<0?'提前 ':'延后 ')+Math.abs(n)+' 秒';}
    var unlock=button(actions,'解锁修改',function(){stage='edit';render();input.focus();});
    var zero=button(actions,'归零',function(){input.value=0;render();});
    var review=button(actions,'保存修改',function(){stage='review';render();cancel.focus();});
    var confirm=button(actions,'确认应用',function(){
      if(stage!=='review' || (scoped && !player.canAdjustSubtitleOffset()))return;
      var value=Number(input.value);
      if (scoped && value!==saved) markLayer(key);
      if(scoped)player.options({subtitleOffset:value},true);
      else {settings.chatOffset=value;updateSettings();}
      lock(value);unlock.focus();
    });
    var cancel=button(actions,'取消',function(){lock(saved);unlock.focus();});
    function render(){
      var value=Number(input.value), available=!scoped || player.canAdjustSubtitleOffset();
      input.disabled=stage!=='edit' || !available;
      unlock.hidden=stage!=='locked';unlock.disabled=!available;
      zero.hidden=review.hidden=stage!=='edit';zero.disabled=value===0;review.disabled=value===saved;
      confirm.hidden=stage!=='review';cancel.hidden=stage==='locked';
      out.textContent=value+' 秒';input.setAttribute('aria-valuetext',display(value));
      var scope=scoped?'当前录像的这条字幕':'所有录像的互动';
      if(!available)hint.textContent='已锁定。打开录像并载入字幕后可调整。';
      else if(stage==='locked')hint.textContent='已锁定 · '+scope+' · '+display(saved);
      else if(stage==='edit')hint.textContent='当前为'+display(saved)+'，待保存为'+display(value)+'。';
      else hint.textContent='确认将'+scope+'从'+display(saved)+'改为'+display(value)+'？';
    }
    function lock(value){
      saved=Number(value) || 0;stage='locked';input.value=saved;render();
    }
    input.oninput=render;
    box.onkeydown=function(event){
      if(event.key==='Escape' && stage!=='locked'){event.preventDefault();cancel.click();}
    };
    if(scoped)window.replayShowSubtitleOffset=lock;
    lock(scoped ? player.currentOptions().subtitleOffset : settings.chatOffset);
  }
  function fillSettings() {
    var host = get('settingsContent'), oldPanel=host.querySelector('.overlaySettings');
    var keepOpen=oldPanel && oldPanel.open;
    host.textContent = '';
    aboutSettings(host);
    var appearance = group(host,'外观');
    appearance.classList.add('appearanceGroup');
    button(appearance,theme === 'system' ? '◐  跟随系统' : theme === 'light' ? '☀  浅色' : '🌙  深色',showTheme);
    button(appearance,'应用语言',function(){}).setAttribute('data-open-app-language','');
    ReplayFonts.settings(appearance);
    var historySettings = group(host,'弹幕区');
    boolRow(historySettings,'非跟随时显示全部记录',browseAllHistory,function (value) {
      browseAllHistory=value; save('browseAllWhenUnfollowed',value); player.historyPreference(value);
    });
    boolRow(historySettings,'显示表情缓存结果',showEmoteResult,function (value) {
      showEmoteResult=value; save('showEmoteResult',value); ReplayEmotes.showResult(value);
    });
    if (window.ReplayTranslate) ReplayTranslate.mount(group(host,'翻译服务'),boolRow,selectRow,node);
    var controls = node('details','','settingGroup overlaySettings',host);
    controls.open=!!keepOpen;
    node('summary','画面叠层','',controls);
    node('p','设置同时应用于本地和在线播放。创建压制任务时会保存当前样式，可单独勾选要写入成片的内容。','',controls);
    Object.keys(layers).forEach(function (key) {
      var control=boolRow(controls,layers[key],settings[key],function(value){settings[key]=value;updateSettings();});
      control.parentNode.dataset.setting=key;
    });
    var layerChoice=selectRow(controls,'弹幕置顶',ReplayLayerSettings.choices,settings.chatLayer,function(value){settings.chatLayer=value;updateSettings();});
    layerChoice.parentNode.dataset.setting='chatLayer';
    sliders.forEach(function (spec) {
      var key = spec[0], label = spec[1], unit = spec[6];
      if(key==='subtitleOffset' || key==='chatOffset'){offsetControl(controls,spec);return;}
      var row = node('label','','settingRow',controls);
      row.dataset.setting=key;
      var cardSetting = key==='cardScale' || /Inset$/.test(key);
      var heading=row, rail=row;
      if (cardSetting) {
        row.classList.add('cardSetting');
        heading=node('span','','cardSettingHead',row);
        rail=node('span','','cardSettingRail',row);
        node('span',Math.round(spec[2]*100)+'%','',rail).setAttribute('aria-hidden','true');
      }
      node('span',label,'',heading);
      var input = node('input','','',rail);
      input.type = 'range'; input.min = spec[2]; input.max = spec[3]; input.step = spec[4];
      input.value = settings[key];
      input.setAttribute('aria-label',label);
      if (cardSetting) node('span',Math.round(spec[3]*100)+'%','',rail).setAttribute('aria-hidden','true');
      var out = node('output','','',heading);
      function show() {
        out.textContent = unit === '%' ? Math.round(+input.value * 1000)/10 + unit : Number(input.value) + unit;
        input.setAttribute('aria-valuetext',out.textContent);
      }
      input.oninput=function(){settings[key]=+input.value;show();player.options(settings,false);};
      input.onchange=updateSettings;
      show();
      if (key==='subtitleScale') subtitleColorRow(controls);
    });
    button(controls,'恢复其他叠层默认值',function () {
      settings=Object.assign({},defaults,{chatOffset:settings.chatOffset});
      updateSettings();fillSettings();
    });
    controls.querySelectorAll('input[type=range]').forEach(protectRange);
    controls.querySelectorAll('[data-setting]').forEach(function(row){
      row.classList.toggle('layerEdited',editedLayers.has(row.dataset.setting));
    });
    var engine = group(host,'压制设置');
    exportChoices(engine,exportSettings);
    if (window.replayAddStorageSettings) window.replayAddStorageSettings(host,group);
  }
  function aboutSettings(host) {
    var help = group(host,'关于 Bilirec 播放器');
    node('p','1.1','',help);
    node('p','独立 Android 录播播放器。可回放本地录像或连接 Bilirec 站源，也可将互动和字幕叠加到视频中导出。','',help);
    node('p','感谢 Bilirec 的作者 Eric Lam（GitHub @eric2788）和所有贡献者。','',help);
    node('p','录像和互动内容由各录播站提供。请遵守录播站的访问和转载规则，取得相应授权后再分享压制成片。','',help);
    node('p','软件解码使用 FFmpeg（LGPL 2.1 或以上）和 dav1d（BSD 两条款许可）。','',help);
    var links=node('div','','aboutLinks',help);
    function resource(label,shortLabel,url){
      var link=button(links,'',function(){openExternal(url);});
      node('span',label,'aboutFull',link);node('span',shortLabel,'aboutShort',link);
      link.setAttribute('aria-label',label);link.title=label;
    }
    resource('Bilirec 源码与 MIT 许可','源码与许可','https://github.com/bilirec/bilirec');
    resource('Bilirec Web','Bilirec Web','https://github.com/bilirec/bilirec-web');
    resource('Bilirec 官方文档','官方文档','https://www.bilirec.org/zh-cn/');
    var helpActions=node('div','','aboutHelp',help);
    button(helpActions,'使用指引',function(){window.ReplayFirstRunGuide.open(this);}).id='guideReopen';
  }
  function exportChoices(parent,preset) {
    var outputSize=selectRow(parent,'输出尺寸',[[0,'尽量保留原尺寸'],[480,'最大 480p'],[540,'最大 540p'],[720,'最大 720p'],[1080,'最大 1080p'],[1440,'最大 1440p']],preset.maxHeight,function (v) {preset.maxHeight = +v; save('export',preset);});
    var quality = selectRow(parent,'编码画质',[
      ['fast','速度优先 · 最高 24 FPS'],['balanced','均衡 · 最高 30 FPS'],
      ['high','高画质 · 最高 '+preset.maxFps+' FPS'],['original','严格保留原尺寸和帧率']
    ],preset.quality,function (v) {
      preset.quality=v;syncExportMode();save('export',preset);
    });
    var qualityHelp=node('p','','shellMuted',parent);
    qualityHelp.id=parent.id==='exportSheet' ? 'exportQualityHelp' : 'settingsQualityHelp';
    quality.setAttribute('aria-describedby',qualityHelp.id);
    var fpsRow = node('label','','settingRow',parent);
    node('span','高画质帧率上限（FPS）','',fpsRow);
    var fps = node('input','','',fpsRow); fps.type = 'number'; fps.min=1; fps.max=240; fps.step=1; fps.value=preset.maxFps;
    fps.setAttribute('aria-label','高画质帧率上限'); fpsRow.hidden = preset.quality !== 'high';
    fps.onchange = function () {
      var n = Number(fps.value);
      if (!Number.isInteger(n) || n<1 || n>240) {fps.value=preset.maxFps;player.say('帧率上限可填 1 到 240 的整数');return;}
      preset.maxFps=n;quality.options[2].textContent='高画质 · 最高 '+n+' FPS';save('export',preset);
    };
    var mode = selectRow(parent,'视频码率',[
      ['auto','自动'],['manual','手动设置']
    ],preset.videoBitrateMode==='manual' ? 'manual' : 'auto',function (value) {
      preset.videoBitrateMode=value;syncBitrateMode();save('export',preset);
    });
    var bitrateRow=node('label','','settingRow',parent);
    var bitrateLabel='手动视频码率（Mbps）';
    node('span',bitrateLabel,'',bitrateRow);
    var bitrate=node('input','','',bitrateRow);
    bitrate.type='number';bitrate.min='.1';bitrate.max='80';bitrate.step='any';
    bitrate.setAttribute('aria-label',bitrateLabel);
    bitrate.placeholder='0.1–80';
    if (preset.manualVideoMbps!==null) bitrate.value=preset.manualVideoMbps;
    var bitrateHelp=node('p','按实际输出分辨率、帧率和画质计算标准码率，再取 66% 作为目标。编码器支持时使用动态码率。','shellMuted',parent);
    function syncBitrateMode() {
      var manual=mode.value==='manual';
      bitrate.disabled=bitrateRow.hidden=!manual;
      bitrateHelp.hidden=manual;
    }
    function syncExportMode() {
      var original=quality.value==='original';
      qualityHelp.textContent=original ? '优先硬件加速，不支持原规格就停止' : '优先硬件加速，可降分辨率或帧率';
      outputSize.disabled=outputSize.parentNode.hidden=original;
      fps.disabled=fpsRow.hidden=quality.value!=='high';
      throttle.disabled=throttle.parentNode.hidden=original;
      syncBitrateMode();
    }
    function readBitrate() {
      if (mode.value!=='manual') return 0;
      var n=bitrate.valueAsNumber;
      return n>=.1 && n<=80 ? Math.round(n*1000000) : null;
    }
    function saveManualBitrate(value) {
      preset.manualVideoMbps=value/1000000;
      save('export',preset);
    }
    bitrate.oninput=function(){bitrate.removeAttribute('aria-invalid');};
    bitrate.onchange=function(){
      var value=readBitrate();
      if (mode.value==='manual' && value) saveManualBitrate(value);
    };
    var throttle=boolRow(parent,'降低对其他软件的性能影响(效能模式)',preset.throttle,function (v) {preset.throttle = v; save('export',preset);});
    syncExportMode();
    return function () {
      var value=readBitrate();
      if (value===null) {
        bitrate.setAttribute('aria-invalid','true');bitrate.focus();
        player.say('请输入 0.1 到 80 Mbps 的视频码率。');
      } else if (mode.value==='manual' && value) saveManualBitrate(value);
      return value;
    };
  }
  function afterReleasingPreview(action) {
    previewReleaseUntil = Date.now() + 8000;
    player.suspendPreview();
    setTimeout(action,220);
  }
  function showExport() {
    var created = player.exportData();
    if (!created) {player.say('请先打开本地录像或已下载录像。'); return;}
    if (created.waiting) {player.say('弹幕或字幕正在读取，请稍候。'); return;}
    var selectedInput=window.ExportBridge && ExportBridge.selectedInput ? ExportBridge.selectedInput() : null;
    var host = get('exportSheet'); host.textContent = '';
    node('p',created.source,'',host).setAttribute('data-user-content','');
    var enabled = Object.assign({},created.options);
    Object.keys(layers).forEach(function (key) {boolRow(host,layers[key],enabled[key],function (v) {enabled[key] = v;});});
    var readVideoBitrate=exportChoices(host,exportSettings);
    if (window.ExportBridge && ExportBridge.batteryExempt) {
      var battery = node('div','','',host); battery.id='batteryPanel';
      node('p','锁屏压制时，建议在系统中允许本应用忽略电池优化，减少后台任务被暂停的机会。','',battery);
      button(battery,'去关闭电池优化',function () {ExportBridge.batterySettings();});
      window.replayBatteryChanged();
    }
    var queued=queueState().tasks.some(function (s) {return s.state==='queued' || s.state==='running' || s.state==='saving';});
    node('p',queued ? '这段录像会加入队列，轮到时自动开始。' :
      '中断后可以从已完成的分段继续。','shellMuted',host);
    var actions = node('div','','sheetButtons',host);
    button(actions,queued ? '加入压制队列' : '开始压制',function () {
      if (!window.ExportBridge) {player.say('请在 Android 应用中启动压制。'); return;}
      if (window.ReplayEmotes && ReplayEmotes.pending() && enabled.chat) {player.say('正在准备弹幕表情，可等待缓存完成，或在弹幕区选择先用文字');return;}
      var targetBitrate=readVideoBitrate();
      if (targetBitrate===null) return;
      var original=exportSettings.quality==='original';
      created.options=Object.assign({},enabled,ReplayFonts.exportOptions(),{maxHeight:original ? 0 : exportSettings.maxHeight,quality:exportSettings.quality,
        maxFps:original ? 240 : exportSettings.maxFps,throttle:!original && exportSettings.throttle,
        videoBitrateBps:targetBitrate});
      if (enabled.chat && window.ReplayEmotes) {
        var images = ReplayEmotes.files();
        if (Object.keys(images).length) created.options.emoteFiles = images;
      }
      this.disabled = true;
      var payload = JSON.stringify({
        events:created.events.filter(function (event) {return !!enabled[event.type];}).map(ReplayEventActions.exportEvent),
        cues:enabled.subtitles ? created.cues : [],
        options:created.options
      });
      afterReleasingPreview(function () {
        if (ExportBridge.startForInput) ExportBridge.startForInput(selectedInput,created.source,payload);
        else ExportBridge.start(created.source,payload);
      });
    },'primary');
    player.sheets('export','压制本地录像');
  }
  window.replayBatteryChanged = function () {
    var panel = get('batteryPanel');
    if (panel && window.ExportBridge && ExportBridge.batteryExempt) panel.hidden = ExportBridge.batteryExempt();
  };
  function queueState() {
    try {
      if (window.ExportBridge && ExportBridge.queue) {
        var queue=JSON.parse(ExportBridge.queue());
        if (queue && Array.isArray(queue.tasks)) return queue;
      } else if (window.ExportBridge) {
        var single=JSON.parse(ExportBridge.status());
        if (single && single.state!=='idle') {
          single.id=single.id || 'legacy';
          single.active=/^(running|queued|saving)$/.test(single.state) && !single.interrupted;
          return {activeId:single.active ? single.id : '',tasks:[single]};
        }
      }
    } catch(error) {return {tasks:[],error:'暂时无法读取压制队列，请重新打开任务列表。'};}
    return {tasks:[]};
  }
  var states = {queued:'等待压制',running:'正在压制',paused:'已暂停',ready:'待导出',saving:'正在保存',
    completed:'已导出',error:'需重试',interrupted:'已中断'};
  function showTasks() {
    lastView=''; player.sheets('tasks','所有的压制任务');renderTask();
  }
  var lastView = '';
  function renderTask() {
    var queue=queueState();
    get('taskButton').hidden = false;
    get('exportButton').textContent = '压制视频';
    var busy=queue.tasks.some(function (s) {return !s.interrupted && (s.state==='running' || s.state==='queued');});
    if (!busy && !queue.error && Date.now()>=previewReleaseUntil) player.resumePreview();
    if (get('tasksSheet').hidden) return;
    var key = AppLanguage.current()+JSON.stringify(queue);
    if (key === lastView) return;
    lastView = key;
    var host = get('tasksSheet');
    if (!queue.tasks.length) {
      host.textContent='';
      node('p',queue.error || '还没有压制任务。在本地播放页选好录像，再点击「压制视频」。','queueEmpty',host);
      return;
    }
    var empty=host.querySelector('.queueEmpty');if (empty) empty.remove();
    var groups=[
      ['active','当前任务',[]],['waiting','等待处理',[]],['paused','暂停与重试',[]],['finished','已完成',[]]
    ];
    queue.tasks.forEach(function (s) {
      var active=s.active || s.id===queue.activeId;
      if (!s.interrupted && (active || s.state==='running')) groups[0][2].push(s);
      else if (s.state==='queued' || s.state==='saving') groups[1][2].push(s);
      else if (s.state==='ready' || s.state==='completed') groups[3][2].push(s);
      else groups[2][2].push(s);
    });
    groups[3][2].reverse();
    var cards=Object.create(null);
    Array.from(host.querySelectorAll('.queueJob')).forEach(function (card) {cards[card.dataset.id]=card;});
    groups.forEach(function (section,index) {
      var group=host.querySelector('.queueGroup-'+section[0]);
      if (!group) {
        group=node('section','','queueGroup queueGroup-'+section[0],host);
        node('h2','','',group);node('div','','queueRows',group);
      }
      group.hidden=!section[2].length;
      if (group.hidden) return;
      group.firstChild.textContent=section[1]+' · '+section[2].length;
      var rows=group.lastChild;
      section[2].forEach(function (s,position) {
        var card=cards[s.id];
        if (!card) {card=node('article','','queueJob');card.dataset.id=s.id;}
        delete cards[s.id];
        if (rows.children[position]!==card) rows.insertBefore(card,rows.children[position] || null);
        var stamp=JSON.stringify([AppLanguage.current(),s.source,s.filename,s.created,s.state,s.pauseReason,s.interrupted,s.hasResult,s.error,s.savedDirectory,
          s.engineVersion,s.codec,s.codecFailures,index===2 ? s.checkpointUs : 0,index,position]);
        if (card.jobStamp!==stamp) {card.jobStamp=stamp;renderJob(card,s,index,position);}
        if (index===0) updateLiveJob(card,s);
      });
    });
    Object.keys(cards).forEach(function (id) {cards[id].remove();});
  }
  function renderJob(card,s,group,position) {
    var detailsOpen=!!card.querySelector('.jobDetails[open]');
    var failuresOpen=!!card.querySelector('.codecDetails[open]');
    var activeFocus=card.contains(document.activeElement) ? document.activeElement.getAttribute('data-action') : null;
    card.textContent='';
    var header=node('div','','queueJobHead',card);
    var jobName = node('h3',s.source || s.filename || '录像','',header);
    if (s.source || s.filename) jobName.setAttribute('data-user-content','');
    var label=s.interrupted ? '已中断' : s.state==='queued' && group===0 ? '正在准备' :
      s.state==='queued' && group===1 ? '排队第 '+(position+1)+' 项' : states[s.state] || '任务';
    node('span',label,'queueState queueState-'+s.state,header);
    var metadata=[];
    if (s.created) {
      var created=new Date(s.created);
      if (!isNaN(created.getTime())) metadata.push(created.toLocaleString(AppLanguage.current(),{month:'short',day:'numeric',hour:'2-digit',minute:'2-digit'}));
    }
    if (metadata.length || group===0) {
      var meta=node('p',metadata.join(' · '),'queueMeta',card);
      if (group===0) meta.dataset.created=metadata.join(' · ');
    }
    if (group===0 || ((group===1 || group===2) && s.progress>0)) {
      var line=node('div','','queueProgress',card);
      var progress=node('progress','','jobProgress',line);
      progress.max=100;progress.value=Math.max(0,Math.min(100,+s.progress||0));
      node('span',Math.floor(progress.value)+'%','',line);
    }
    if (s.error) node('p',s.error,'queueError',card);
    if (s.state==='paused') {
      var reasons={manual:'已在任务列表中暂停。',notification:'已通过通知栏暂停。',thermal:'上次压制因当时版本的温控判断而暂停，可点「继续任务」。',
        timeLimit:'已达到 Android 后台压制时限，回到应用后可继续。'};
      node('p',reasons[s.pauseReason] || '上次暂停的原因未知，可点「继续任务」。','queueMeta',card);
    }
    if (s.state==='completed' && s.savedDirectory) {
      node('p','成片已保存到 '+s.savedDirectory+' 目录内','queueMeta',card);
    }
    if (group===0) node('p','','queueMeta queueRate',card);
    if (group===2 && s.checkpointUs>0) {
      node('p','已保存到录像的第 '+Math.floor(s.checkpointUs/1000000)+' 秒','queueMeta',card);
    }
    jobActions(card,s,group);
    if (s.codec || (s.codecFailures && s.codecFailures.length) || (s.engineVersion && s.engineVersion<4)) {
      var details=node('details','','jobDetails',card);
      details.open=detailsOpen;
      node('summary','编码详情','',details).setAttribute('data-action','details');
      codecDetails(details,s,failuresOpen);
    }
    if (activeFocus) {
      var next=card.querySelector('[data-action="'+activeFocus+'"]');
      if (next) next.focus();
    }
  }
  function updateLiveJob(card,s) {
    var meta=card.querySelector('[data-created]');
    meta.textContent=[meta.dataset.created,AppLanguage.text(s.stage)].filter(Boolean).join(' · ');
    meta.hidden=!meta.textContent;
    var bar=card.querySelector('.jobProgress');
    bar.value=Math.max(0,Math.min(100,+s.progress||0));bar.nextSibling.textContent=Math.floor(bar.value)+'%';
    var rate=card.querySelector('.queueRate');
    rate.hidden=!(s.rate>0);
    if (!rate.hidden) {
      var seconds=Math.max(0,Math.ceil(s.etaSeconds || 0));
      var eta=seconds ? ' · 剩余约 '+(seconds>=60 ? Math.ceil(seconds/60)+' 分钟' : seconds+' 秒') : '';
      rate.textContent=Number(s.rate).toFixed(2)+'× 实时'+eta;
    }
  }
  function codecDetails(host,s,keepDetailsOpen) {
    if (s.engineVersion && s.engineVersion < 4) {
      node('p','此任务沿用创建时的编码配置。新建任务会尝试新版硬件编码路径。','',host);
    }
    if (s.codec) {
      var c = s.codec;
      node('p',[c.hardwareEncoder ? '硬件编码' : '软件编码',c.hardwareDecoder ? '硬件解码' : '软件解码',
        c.compositor === 'EGL' ? 'GPU 合成' : 'CPU 合成'].map(AppLanguage.text).join(' · '),'',host);
      node('p',c.encoder + ' / ' + c.decoder,'codecNames',host);
      if (typeof c.parallel === 'boolean') node('p',c.parallel ? '并行送帧与写入' : '单路送帧与写入','',host);
      if (c.width && c.height && c.fps) {
        var rateModes={vbr:'动态码率',cbr:'恒定码率',default:'编码器默认模式'};
        var output=[c.width+' × '+c.height,AppLanguage.format('输出 {0} FPS',c.fps)];
        if (c.bitrate) output.push(AppLanguage.format('目标 {0} Mbps',(c.bitrate/1000000).toFixed(2)));
        if (rateModes[c.bitrateMode]) output.push(AppLanguage.text(rateModes[c.bitrateMode]));
        node('p',output.join(' · '),'',host);
        if ('sourceFps' in c) {
          var cadence=[c.sourceFps>0?AppLanguage.format('原录像约 {0} FPS',c.sourceFps):AppLanguage.text('原录像帧率未知'),
            c.fpsLimit?AppLanguage.format('所选上限 {0} FPS',c.fpsLimit):AppLanguage.text('保留原帧率')];
          if (c.fpsLimit && c.sourceFps && c.fps<Math.min(c.fpsLimit,c.sourceFps)) cadence.push(AppLanguage.text('当前编码路径已降低帧率'));
          node('p',cadence.join(' · '),'',host);
        }
      }
    }
    if (s.codecFailures && s.codecFailures.length) {
      var details = node('details','','codecDetails',host);
      details.open = keepDetailsOpen;
      node('summary','编码器尝试记录','',details);
      var list = node('ul','','',details);
      var stages = {catalog:'系统编码器列表',encoder:'启动编码器',egl:'连接 GPU 合成',yuv:'读取 YUV 输入',
        decoder:'启动解码器',encoderRuntime:'编码器运行',decoderRuntime:'解码器运行',frames:'分段帧数校验'};
      s.codecFailures.forEach(function (failure) {
        var line = [AppLanguage.text(stages[failure.stage] || failure.stage),failure.codec,AppLanguage.text(failure.reason)].filter(Boolean).join(' · ');
        node('li',line,'codecNames',list);
      });
    }
  }
  var legacyActions={pauseTask:'pause',resumeTask:'resume',saveTaskDownloads:'saveDownloads',saveTask:'saveResult',
    openTask:'openResult',discardTask:'discard'};
  function jobCall(name,id) {
    if (!window.ExportBridge) return;
    if (ExportBridge.queue) ExportBridge[name](id);
    else ExportBridge[legacyActions[name]]();
  }
  function jobActions(host,s,group) {
    var actions = node('div','','sheetButtons',host);
    function action(label,name,style) {
      var el=button(actions,label,function(){
        if (name==='discardTask') {
          var warning=(s.state==='ready' || (s.hasResult && s.state!=='completed')) ?
            '将同时删除应用内尚未导出的成片。' : '会清除这项任务的临时文件，已导出的文件仍可使用。';
          if (!window.confirm('清除压制任务记录\n清除「'+(s.source || '录像')+'」的压制记录？'+warning)) return;
        }
        if (name==='resumeTask') afterReleasingPreview(function(){jobCall(name,s.id);});
        else jobCall(name,s.id);
      },style);
      el.setAttribute('data-action',name);
    }
    if (s.state === 'running' || s.state === 'queued' || s.state === 'saving') {
      action('暂停任务','pauseTask');
      if (s.state==='queued' && group===1) action('移出队列','discardTask');
      return;
    }
    if (s.state === 'paused' || s.state === 'error' || s.state === 'interrupted') {
      action(s.state==='error' ? '重新尝试' : '继续任务','resumeTask','primary');
    }
    if (s.hasResult || s.state === 'ready' || s.state === 'completed') {
      if (!s.directFolder) {
        var downloads=ExportBridge.canSaveToDownloads();
        if (downloads) action('保存到下载目录','saveTaskDownloads','primary');
        action('选择保存文件夹','saveTask',downloads ? 'quiet' : 'primary');
      }
      action('打开成片','openTask');
    }
    action('清除记录','discardTask');
  }
  window.replayExportChanged = function (message,started) {
    if (message) {
      previewReleaseUntil = 0;
      lastView = '';
      player.say(message);
    }
    if (started) showTasks();
    else if (!get('exportSheet').hidden) {
      var b = get('exportSheet').querySelector('.primary');
      if (b) b.disabled = false;
    }
    renderTask();
  };
  get('exportButton').onclick = showExport;
  get('taskButton').onclick = showTasks;
  get('downloadsButton').onclick = function () {
    if (window.replayShowDownloads) window.replayShowDownloads();
    else player.say('已下载录像暂不可用。');
  };
  setInterval(function () {
    if (!document.hidden && (!get('scrim').hidden && !get('tasksSheet').hidden || !get('previewSuspended').hidden)) renderTask();
  },900);

  function showOnlinePlayer(show,title) {
    if (show) onlineEntry = title || '在线回放'; else onlineEntry = '';
    var host = get('onlinePlayer'), layout = get('layout');
    host.hidden = !onlineEntry;
    get('onlinePage').hidden = !!onlineEntry;
    if (current === 'online' && onlineEntry) {
      if (layout.parentNode !== host) host.appendChild(layout);
      ReplayTraditional.setName(get('onlineNow'),onlineEntry);
    } else if (layout.parentNode === host) {
      get('localPage').appendChild(layout);
    }
    player.resize();
  }
  get('exitOnline').onclick = window.replayCloseOnline;
  window.showOnlinePlayer = showOnlinePlayer;
  window.isOnlinePageVisible = function () {return current === 'online';};
  function go(destination) {
    if (current === destination) {
      if (destination === 'online' && !onlineEntry && window.enterOnlinePage) window.enterOnlinePage();
      return;
    }
    if (current==='settings') {
      editedLayers.clear();
      get('settingsContent').querySelector('.overlaySettings').open=false;
    }
    player.pauseForTab();
    current = destination;
    document.body.setAttribute('data-page',destination);
    Object.keys(titles).forEach(function (key) {
      get(titles[key]).hidden = key !== destination;
      get(key+'Tab').setAttribute('aria-selected',String(key === destination));
    });
    get('filesButton').hidden = destination !== 'local';
    if (destination === 'local') {
      showOnlinePlayer(!!onlineEntry,onlineEntry); window.replaySource('local');
    }
    if (destination === 'online') {
      window.replaySource('online'); showOnlinePlayer(!!onlineEntry,onlineEntry);
      if (onlineEntry) player.resumeOnlinePlayback();
      if (!onlineEntry && window.enterOnlinePage) window.enterOnlinePage();
    }
    if (destination === 'settings') fillSettings();
    player.resize(); requestAnimationFrame(player.resize);
  }
  window.replayGoLocal = function () {go('local');};
  Object.keys(titles).forEach(function (key) {get(key+'Tab').onclick = function () {go(key);};});
  window.handleShellBack = function () {
    if (current === 'local') return false;
    if (current === 'online') {
      if (onlineEntry) {window.replayCloseOnline(); return true;}
      if (window.replayCancelStationOpening) window.replayCancelStationOpening();
    }
    go('local'); return true;
  };
  ReplayEmotes.showResult(showEmoteResult);
  applyTheme(); player.historyPreference(browseAllHistory); player.options(settings,false); renderTask();
}());
