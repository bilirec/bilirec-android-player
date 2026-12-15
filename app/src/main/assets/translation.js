(function () {
  'use strict';
  var models = [
    ['Index-Translate-2B','Index-Translate 2B'],
    ['Index-Translate-9B','Index-Translate 9B'],
    ['Index-Translate-35B-A3B','Index-Translate 35B-A3B']
  ];
  var settingKey = 'indexTranslation', cacheKey = 'indexTranslations.v1';
  var preferences = readSettings(), entries = new Map(), byText = new Map(), cacheSize = 0;
  var listeners = [], waiting = [], failures = new Map(), throttles = new Map();
  var active = null, serial = 0, nextRequest = 0;
  var wakeTimer = 0, cacheTimer = 0;
  var profiles=[], profileStatus='loading', configSerial=0, configRequests=new Map(), settingsObserver=null;
  var customSupported=!!(window.IndexTranslationBridge && IndexTranslationBridge.configure);

  function readSettings() {
    var settings = {};
    try {
      var saved = window.PlayerWindow && PlayerWindow.getPreference ?
        PlayerWindow.getPreference(settingKey) : localStorage.getItem(settingKey);
      settings = JSON.parse(saved || '{}') || {};
    } catch (error) {}
    return {auto:settings.auto !== false, captions:settings.captions !== false, followLanguage:settings.followLanguage !== false, model:modelAllowed(settings.model) ? settings.model : models[1][0],
      profile:/^[a-f0-9]{32}$/.test(settings.profile || '') ? settings.profile : ''};
  }
  function storeSettings() {
    try {
      var json = JSON.stringify(preferences);
      if (window.PlayerWindow && PlayerWindow.setPreference) PlayerWindow.setPreference(settingKey,json);
      else localStorage.setItem(settingKey,json);
    } catch (error) {}
  }
  function modelAllowed(id) {
    return models.some(function (model) {return model[0] === id;});
  }
  function routeAllowed(route) {return modelAllowed(route) || /^custom-[a-f0-9]{32}-[a-f0-9]{32}$/.test(route);}
  function selectedRoute() {
    if (!preferences.profile) return preferences.model;
    var selected=profiles.find(function(profile){return profile.id===preferences.profile;});
    return selected ? selected.route : '';
  }
  function throttle(route) {
    if (modelAllowed(route)) route='index';
    if (!throttles.has(route)) {
      if (throttles.size>=50) throttles.delete(throttles.keys().next().value);
      throttles.set(route,{automatic:[],after:0,limitedUntil:0,failStreak:0});
    }
    return throttles.get(route);
  }
  function normalize(text) {return typeof text === 'string' ? text.trim() : '';}
  function isJapanese(text) {
    return /[\u3041-\u3096\u30a1-\u30fa\uff66-\uff6f\uff71-\uff9d]/.test(normalize(text));
  }
  function targetLanguage() {
    return preferences.followLanguage && window.AppLanguage ? AppLanguage.current() : 'zh-CN';
  }
  function routeKey(model,target) {return target+'\t'+model;}
  function needsTranslation(text,target) {
    text=ReplayTranslationParts.plain(text);
    if (target==='zh-HK') return false;
    if (!preferences.followLanguage) return isJapanese(text);
    if (isJapanese(text)) return target!=='ja';
    if (/[\u3400-\u9fff]/.test(text)) return target!=='zh-CN';
    if (/[\uac00-\ud7af\u0400-\u052f]/.test(text)) return true;
    return target!=='en' && /[A-Za-z]{2}/.test(text);
  }
  function key(model,text) {return model+'\n'+text;}
  function remove(keyValue,item) {
    entries.delete(keyValue);
    var variants = byText.get(item[1]);
    variants.delete(item[0]);
    if (!variants.size) byText.delete(item[1]);
    cacheSize -= item[0].length + item[1].length + item[2].length;
  }
  function evict(maxSize,maxEntries) {
    while (cacheSize > maxSize || entries.size > maxEntries) {
      var oldest = entries.entries().next().value;
      if (!oldest) break;
      remove(oldest[0],oldest[1]);
    }
  }
  function remember(model,text,translation) {
    var id = key(model,text);
    if (entries.has(id)) remove(id,entries.get(id));
    var variants = byText.get(text);
    if (!variants) {
      variants = new Map();
      byText.set(text,variants);
    }
    variants.set(model,translation);
    entries.set(id,[model,text,translation]);
    cacheSize += model.length + text.length + translation.length;
    evict(780000,4000);
  }
  function loadCache() {
    try {
      var data = JSON.parse(localStorage.getItem(cacheKey) || '[]');
      if (!Array.isArray(data)) return;
      data.forEach(function (item) {
        if (Array.isArray(item) && typeof item[0]==='string' && normalize(item[1]) &&
            item[1].length <= 1200 && normalize(item[2]) && item[2].length <= 5000) {
          // Existing entries were all requested in Simplified Chinese.
          var parts=item[0].split('\t');
          if (parts.length===1) parts.unshift('zh-CN');
          if (parts.length===2 && ['zh-CN','en','ja'].indexOf(parts[0])>=0 && routeAllowed(parts[1]) &&
              ReplayTranslationParts.sameTokens(item[1],item[2]))
            remember(routeKey(parts[1],parts[0]),item[1],item[2]);
        }
      });
    } catch (error) {}
  }
  function saveCache() {
    if (!cacheTimer) return;
    clearTimeout(cacheTimer);
    cacheTimer = 0;
    function write() {localStorage.setItem(cacheKey,JSON.stringify(Array.from(entries.values())));}
    try {write();} catch (error) {
      if (error.name !== 'QuotaExceededError') return;
      evict(390000,2000);
      try {write();} catch (full) {}
    }
  }
  function translations(text) {
    var values = byText.get(normalize(text)), result = [];
    if (!values) return result;
    var target=targetLanguage(),route=routeKey(selectedRoute(),target);
    if (values.has(route)) result.push(values.get(route));
    values.forEach(function (value,id) {if (id.indexOf(target+'\t')===0 && result.indexOf(value)<0) result.push(value);});
    return result;
  }
  function get(text) {
    var variants=byText.get(normalize(text));
    if (!variants) return '';
    var target=targetLanguage(), preferred=variants.get(routeKey(selectedRoute(),target));
    if (preferred) return preferred;
    for (const [route,value] of variants) if (route.indexOf(target+'\t')===0) return value;
    return '';
  }
  function subscribe(fn) {
    listeners.push(fn);
    return function () {listeners = listeners.filter(function (listener) {return listener !== fn;});};
  }
  function publish(text,value) {
    listeners.slice().forEach(function (fn) {fn(text,value);});
  }
  function isPlayerVisible() {
    var layout = document.getElementById('layout');
    return !document.hidden && (!layout || layout.getClientRects().length>0);
  }
  function pruneAutomatic() {
    waiting = waiting.filter(function (job) {return job.manual;});
  }
  function activateNext() {
    clearTimeout(wakeTimer);
    wakeTimer = 0;
    if (active || !window.IndexTranslationBridge) return;
    if (!preferences.auto || !isPlayerVisible()) pruneAutomatic();
    if (!waiting.length) return;
    var now = Date.now(), index = waiting.findIndex(function (job) {return job.manual;});
    var state=throttle(waiting[Math.max(0,index)].model), earliest = Math.max(nextRequest,state.limitedUntil);
    if (index < 0) {
      index = 0;
      state.automatic = state.automatic.filter(function (t) {return now-t < 60000;});
      earliest = Math.max(earliest,state.after,state.automatic.length >= 24 ? state.automatic[0]+60000 : 0);
    }
    if (earliest > now) {
      wakeTimer = setTimeout(activateNext,earliest-now);
      return;
    }
    active = waiting.splice(index,1)[0];
    active.id = ++serial;
    var requestId = active.id;
    if (!active.manual) state.automatic.push(now);
    try {
      active.plan=ReplayTranslationParts.plan(active.texts || [active.text]);
      var parts=active.plan.parts;
      if (!parts.length) window.replayIndexTranslationResult(requestId,'[]','',0);
      else if (parts.length===1) IndexTranslationBridge.translateTo(requestId,active.model,parts[0],active.target);
      else IndexTranslationBridge.translateLinesTo(requestId,active.model,JSON.stringify(parts),active.target);
    } catch (error) {
      window.replayIndexTranslationResult(requestId,'','无法启动翻译。',0);
    }
  }
  function existingJob(id) {
    if (active && active.key === id) return active;
    return waiting.find(function (job) {return job.key === id;});
  }
  function newJob(id,text,route,target) {return {key:id,model:route,target:target,text:text,manual:false,callbacks:[]};}
  function auto(text) {
    text = normalize(text);
    var target=targetLanguage();
    if (!preferences.auto || !window.IndexTranslationBridge || !needsTranslation(text,target) || text.length > 1200 ||
        !isPlayerVisible() || waiting.length >= 12) return;
    var route=selectedRoute();
    if (!route || Date.now()<throttle(route).limitedUntil) return;
    var id = key(routeKey(route,target),text);
    if (entries.has(id) || existingJob(id) || Date.now() < (failures.get(id) || 0)) return;
    waiting.push(newJob(id,text,route,target));
    activateNext();
  }
  function request(text) {
    text = normalize(text);
    if (text && !ReplayTranslationParts.plain(text).trim()) return Promise.resolve(text);
    // Preserve offline conversion of Chinese messages. Other languages need an actual translation.
    if (targetLanguage()==='zh-HK' && text && !/[^\s\u3000-\u303f\u3400-\u9fff\uf900-\ufaff\uff01-\uff60\d.,?!…“”‘’\-]/.test(ReplayTranslationParts.plain(text)))
      return Promise.resolve(ReplayTraditional.convert(text));
    if (!text || text.length > 1200) return Promise.reject(new Error('请输入不超过 1200 字的正文。'));
    var route=selectedRoute();
    if (!route) return Promise.reject(new Error('当前翻译配置不可用，请检查「翻译服务」设置。'));
    var target=targetLanguage(), id = key(routeKey(route,target),text), item = entries.get(id);
    if (item) return Promise.resolve(item[2]);
    if (!window.IndexTranslationBridge) return Promise.reject(new Error('请在 Android 应用中使用翻译服务。'));
    if (Date.now() < throttle(route).limitedUntil) return Promise.reject(new Error('翻译服务请求过于频繁，请稍后再试。'));
    return new Promise(function (resolve,reject) {
      var job = existingJob(id);
      if (!job) {
        if (waiting.length >= 24) {
          reject(new Error('翻译任务较多，请稍后再试。'));
          return;
        }
        job = newJob(id,text,route,target);
        waiting.push(job);
      }
      job.manual = true;
      job.callbacks.push({resolve:resolve,reject:reject});
      activateNext();
    });
  }
  function captionNeedsTranslation(text) {return needsTranslation(text,targetLanguage());}
  function cancelCaptions() {
    function cancel(job) {
      if (!job.texts) return false;
      job.cancelled=true;
      job.callbacks.splice(0).forEach(callback=>callback.reject(new Error('已取消准备')));
      return true;
    }
    waiting=waiting.filter(job=>!cancel(job));
    if (active && cancel(active) && window.IndexTranslationBridge && IndexTranslationBridge.cancelLines)
      IndexTranslationBridge.cancelLines(active.id);
  }
  function requestCaptions(texts) {
    if (!Array.isArray(texts) || texts.length>12 || texts.some(t=>typeof t!=='string' || t.length>1200) ||
        texts.reduce((total,t)=>total+t.length,0)>6000) return Promise.reject(new Error('翻译配置内容过长。'));
    var target=targetLanguage(),route=selectedRoute();
    if (target==='zh-HK') return Promise.resolve(texts.map(t=>ReplayTraditional.convert(t)));
    if (!preferences.followLanguage || !preferences.captions || target==='zh-CN') return Promise.resolve(texts.slice());
    var pending=[], results=new Map();
    texts.forEach(text=>{
      if (results.has(text)) return;
      var translated=get(text);
      if (translated || !needsTranslation(text,target)) results.set(text,translated || text);
      else {results.set(text,null);pending.push(text);}
    });
    if (!pending.length) return Promise.resolve(texts.map(text=>results.get(text)));
    if (!route || !window.IndexTranslationBridge) return Promise.reject(new Error('当前翻译配置不可用，请检查「翻译服务」设置。'));
    if (Date.now()<throttle(route).limitedUntil) return Promise.reject(new Error('翻译服务请求过于频繁，请稍后再试。'));
    return new Promise((resolve,reject)=>{
      if (waiting.length>=24) {reject(new Error('翻译任务较多，请稍后再试。'));return;}
      waiting.push({model:route,target:target,texts:pending,manual:true,callbacks:[{reject,resolve:values=>{
        pending.forEach((text,index)=>results.set(text,values[index]));
        resolve(texts.map(text=>results.get(text)));
      }}]});
      activateNext();
    });
  }
  window.replayIndexTranslationResult = function (id,value,error,retrySeconds) {
    if (!active || active.id !== id) return;
    var job = active, now = Date.now(), state=throttle(job.model);
    active = null;
    nextRequest = now+650;
    if (job.cancelled) {activateNext();return;}
    if (retrySeconds > 0) {
      state.limitedUntil = now + retrySeconds*1000;
    }
    var output;
    if (value && !error) {
      try {
        output=job.plan.restore(job.plan.parts.length===1 ? [value] : JSON.parse(value));
      } catch (invalid) {error='无法读取翻译服务返回的译文。';}
    }
    if (output && !error) {
      if(job.target==='zh-HK') output=output.map(function(s){return ReplayTraditional.convert(s);});
      (job.texts || [job.text]).forEach((text,i)=>remember(routeKey(job.model,job.target),normalize(text),output[i]));
      if (!cacheTimer) cacheTimer = setTimeout(saveCache,750);
      state.failStreak = 0;
      state.after = now;
      job.callbacks.forEach(function (callback) {callback.resolve(job.texts ? output : output[0]);});
      activateNext();
      if (!job.texts && job.target===targetLanguage()) publish(job.text,output[0]);
      return;
    }
    while (failures.size >= 300) failures.delete(failures.keys().next().value);
    if (job.key) failures.set(job.key,now+45000);
    state.after = now + Math.min(60000,2000*Math.pow(2,Math.min(state.failStreak++,5)));
    var reason = new Error(error || '翻译服务未返回译文。');
    job.callbacks.forEach(function (callback) {callback.reject(reason);});
    if (retrySeconds > 0) {
      waiting=waiting.filter(function (queued) {
        if (queued.model!==job.model) return true;
        queued.callbacks.forEach(function (callback) {callback.reject(reason);});
        return false;
      });
    }
    activateNext();
  };
  function changeSettings() {
    storeSettings();
    pruneAutomatic();
    var current=selectedRoute(), target=targetLanguage();
    function relevant(job) {
      if (job.model===current && job.target===target && (!job.texts || preferences.captions)) return true;
      var message=job.target===target ? '翻译服务已切换，请重新翻译。' : '目标语言已切换，请重新翻译。';
      job.callbacks.splice(0).forEach(function(callback){callback.reject(new Error(message));});
      return false;
    }
    if (active) relevant(active);
    waiting=waiting.filter(relevant);
    activateNext();
    publish(null,'');
  }
  function config(action,values) {
    if (!customSupported) return Promise.reject(new Error('请在 Android 应用中配置翻译服务。'));
    return new Promise(function(resolve,reject){
      var id=++configSerial;
      configRequests.set(id,{resolve:resolve,reject:reject});
      try {IndexTranslationBridge.configure(id,action,JSON.stringify(values || {}));}
      catch (error) {
        configRequests.delete(id);
        reject(new Error('无法访问翻译配置。'));
      }
    });
  }
  window.replayTranslationConfiguration=function(id,raw,error) {
    var callback=configRequests.get(id);
    if (!callback) return;
    configRequests.delete(id);
    if (error) {callback.reject(new Error(error));return;}
    try {callback.resolve(JSON.parse(raw));}
    catch (invalid) {callback.reject(new Error('无法读取翻译配置。'));}
  };
  function updateProfiles(result) {
    if (!Array.isArray(result.profiles)) throw new Error('无法读取翻译配置。');
    profiles=result.profiles;
    profileStatus='ready';
  }
  function refreshProfiles() {
    if (!customSupported) {profileStatus='unsupported';return;}
    profileStatus='loading';
    if (settingsObserver) settingsObserver();
    config('list').then(function(result) {
      updateProfiles(result);
      changeSettings();
      if (settingsObserver) settingsObserver();
    }).catch(function() {
      profileStatus='error';
      if (settingsObserver) settingsObserver();
    });
  }
  function chooseProfile(id) {
    if (id && !profiles.some(function(profile){return profile.id===id;})) return;
    preferences.profile=id;
    changeSettings();
  }
  function mount(group,boolRow,selectRow,node) {
    function automaticLabel() {
      return preferences.followLanguage ? '自动翻译弹幕、醒目留言和礼物名称' : '自动翻译日语弹幕和醒目留言';
    }
    node('p','需翻译的正文会发送给当前选择的服务。译文保存在本机，也可在弹幕区检索。','',group);
    boolRow(group,'互动信息和译文跟随应用语言',preferences.followLanguage,function(enabled) {
      preferences.followLanguage=enabled;
      autoControl.parentNode.querySelector('span').textContent=automaticLabel();
      languageChanged();
    });
    node('p','关闭后，互动信息保留原有用语，译文使用简体中文。','',group);
    boolRow(group,'播放前翻译 VTT 字幕',preferences.captions,function(enabled) {
      preferences.captions=enabled;languageChanged();
    });
    node('p','跟随应用语言时，英文和日文界面会将需要翻译的 VTT 台词发送给所选服务。繁中显示在本机转换。','',group);
    var autoControl=boolRow(group,automaticLabel(),preferences.auto,function (enabled) {
      preferences.auto = enabled;
      changeSettings();
    });
    var modelSelect=selectRow(group,'B 站 Index 模型',models,preferences.model,function (model) {
      if (!modelAllowed(model)) return;
      preferences.model = model;
      changeSettings();
    });
    if (window.ReplayTranslationSettings && customSupported) {
      settingsObserver=window.ReplayTranslationSettings.mount(group,modelSelect.parentNode,selectRow,node,{
        getProfiles:function(){return profiles;}, getSelected:function(){return preferences.profile;},
        status:function(){return profileStatus;}, choose:chooseProfile, reload:refreshProfiles,
        submit:function(action,values){if (action==='test') values.targetLanguage=targetLanguage();return config(action,values).then(function(result){
          if (action==='test') return result;
          updateProfiles(result);
          if (action==='save') chooseProfile(result.id);
          else if (values.id===preferences.profile) chooseProfile('');
          return result;
        });}
      });
      settingsObserver();
    }
  }
  loadCache();
  function languageChanged() {
    changeSettings();
    document.dispatchEvent(new Event('replay-interaction-language-changed'));
  }
  document.addEventListener('replay-language-changed',languageChanged);
  window.addEventListener('pagehide',saveCache);
  document.addEventListener('visibilitychange',function () {
    if (document.hidden) saveCache();
    activateNext();
  });
  window.ReplayTranslate = {
    get:get, translations:translations, isJapanese:isJapanese, request:request, auto:auto,
    automatic:function () {return preferences.auto;}, followsAppLanguage:function(){return preferences.followLanguage;},
    targetLanguage:targetLanguage, selectedRoute:selectedRoute, subscribe:subscribe, mount:mount,
    requestCaptions:requestCaptions, cancelCaptions:cancelCaptions, captionNeedsTranslation:captionNeedsTranslation, captionsEnabled:function(){return preferences.captions;}
  };
  refreshProfiles();
}());
