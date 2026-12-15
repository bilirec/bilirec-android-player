(function () {
  'use strict';
  const scopes={global:'全局字体',chat:'弹幕字体',subtitle:'字幕字体'};
  const defaults={global:'system',subtitle:'inherit',chat:'inherit'};
  const choices={system:'系统默认',serif:'衬线体',monospace:'等宽体'};
  const isCustom=id=>typeof id==='string' && /^[a-f0-9]{64}$/.test(id);
  const active=Object.assign({},defaults), saved=Object.assign({},defaults);
  const loading=new Map(), generations={global:0,subtitle:0,chat:0};
  const pending=Object.create(null);
  let library=[];
  function refreshLibrary() {
    try {
      const list=JSON.parse(FontBridge.list());
      if (Array.isArray(list)) library=list.filter(item=>item && isCustom(item.id) && typeof item.name==='string');
    } catch (error) {}
  }
  function valid(scope,id) {
    return Object.prototype.hasOwnProperty.call(choices,id) || isCustom(id) || (id==='inherit' && scope!=='global');
  }
  function resolved(scope) {
    return active[scope]==='inherit' ? active.global : active[scope];
  }
  function family(scope) {
    const id=resolved(scope);
    const language=document.documentElement.lang;
    const region=language==='ja'?'JP':language==='zh-HK'?'HK':'SC';
    const standard='Roboto,"Noto Sans CJK '+region+'",sans-serif';
    if (id==='system') return standard;
    if (isCustom(id)) return '"ReplayFont-'+id+'",'+standard;
    return id;
  }
  function persist() {
    try {
      const json=JSON.stringify(saved);
      if (window.PlayerWindow) PlayerWindow.setPreference('fonts',json);
      else localStorage.setItem('fonts',json);
    } catch (error) {}
  }
  function publish() {
    for (const scope of Object.keys(scopes)) document.documentElement.style.setProperty('--font-'+scope,family(scope));
    window.dispatchEvent(new Event('replayfontchange'));
  }
  function tell(message) {if (window.replayPlayer) replayPlayer.say(message);}
  function refreshMenus() {
    Array.prototype.forEach.call(document.querySelectorAll('select[data-font-scope]'),select=>{
      const scope=select.dataset.fontScope;
      select.textContent='';
      if (scope!=='global') select.add(new Option('跟随全局','inherit'));
      for (const key of Object.keys(choices)) select.add(new Option(choices[key],key));
      for (const font of library) select.add(new Option(font.name,font.id));
      select.add(new Option('从文件导入…','import'));
      select.value=active[scope];
    });
  }
  function loadFace(id) {
    if (!loading.has(id)) {
      const face=new FontFace('ReplayFont-'+id,'url("https://replay-assets.invalid/fonts/'+id+'")');
      const promise=face.load().then(loaded=>{document.fonts.add(loaded);return loaded;});
      loading.set(id,promise);
      promise.catch(()=>loading.delete(id));
    }
    return loading.get(id);
  }
  function apply(scope,id,restoring) {
    if (!valid(scope,id)) return;
    const generation=++generations[scope];
    pending[scope]=id;
    function commit() {
      if (generation!==generations[scope]) return;
      const changed=active[scope]!==id;
      active[scope]=id;
      if (!restoring) {saved[scope]=id;persist();}
      if (changed) publish();
    }
    function failed() {
      if (generation===generations[scope]) tell(scopes[scope]+'加载失败，请选择有效的 TTF 或 OTF 字体。');
    }
    function done() {
      if (generation===generations[scope]) {delete pending[scope];refreshMenus();}
      // Large CJK faces should only stay registered while a scope uses them.
      for (const [key,promise] of loading) {
        if (Object.keys(scopes).some(s=>active[s]===key || pending[s]===key)) continue;
        loading.delete(key);
        promise.then(face=>document.fonts.delete(face),()=>{});
      }
    }
    if (!isCustom(id)) {commit();done();return;}
    try {
      if (!library.some(font=>font.id===id)) throw Error('missing');
      loadFace(id).then(commit,failed).then(done);
    } catch(error) {failed();done();}
  }
  window.replayFontPicked=function(scope,id,error) {
    if (!Object.prototype.hasOwnProperty.call(scopes,scope)) return;
    if (error) {tell(String(error));return;}
    if (isCustom(id)) {refreshLibrary();apply(scope,id,false);}
  };
  function settings(parent) {
    refreshLibrary();
    for (const scope of Object.keys(scopes)) {
      const row=document.createElement('label');row.className='settingRow fontSetting';
      const title=document.createElement('span');title.textContent=scopes[scope];row.appendChild(title);
      const select=document.createElement('select');select.dataset.fontScope=scope;row.appendChild(select);
      select.onchange=function() {
        const id=select.value;
        if (id!=='import') {apply(scope,id,false);return;}
        select.value=active[scope];
        if (window.FontBridge) FontBridge.pick(scope);
        else tell('请在 Android 应用中导入本地 TTF 或 OTF 字体。');
      };
      parent.appendChild(row);
    }
    const hint=document.createElement('p');hint.textContent='可导入本机 TTF 或 OTF 字体。字幕和弹幕可分别指定，也可跟随全局。';
    parent.appendChild(hint);
    refreshMenus();
  }
  window.ReplayFonts={settings,family,customChat:()=>isCustom(resolved('chat')),exportOptions:()=>({
    globalFont:active.global,subtitleFont:active.subtitle,chatFont:active.chat
  })};
  try {
    const json=window.PlayerWindow ? PlayerWindow.getPreference('fonts') : localStorage.getItem('fonts');
    const stored=JSON.parse(json || '{}');
    for (const scope of Object.keys(scopes)) if (valid(scope,stored[scope])) saved[scope]=stored[scope];
  } catch (error) {}
  if (Object.keys(scopes).some(scope=>isCustom(saved[scope]))) refreshLibrary();
  Object.keys(scopes).forEach(scope=>apply(scope,saved[scope],true));
  document.addEventListener('replay-language-changed',publish);
  publish();
})();
