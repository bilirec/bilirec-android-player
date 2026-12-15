(function(){
  'use strict';
  var seenKey='replay.firstRunGuide.seen';
  var pages=[
    {title:'打开录像，看弹幕和字幕',topics:[
      ['打开本机文件','点「打开文件」选择录像，也可以同时选取同名的 JSONL 或 XML 弹幕、VTT 或 SRT 字幕。'],
      ['播放与全屏','双击画面播放或暂停，拖进度条定位。「叠层」可开关字幕、弹幕、礼物等内容。全屏时在左半边上下滑调亮度，右半边调音量。'],
      ['浏览这段录像的互动','弹幕区默认跟随播放。点「跟随中 · 点击浏览全部」查看整段，点放大镜搜正文、译文、用户名或 UID。点一条互动可查看详情或跳转。']
    ]},
    {title:'连接录播站',topics:[
      ['添加站源','在「在线播放与站源」填写 Bilirec 站点地址并连接。需要账号的站点也可填写登录信息。'],
      ['按日期找录像','选择录播文件夹和日期，可在线播放录像，也可下载后在本地页的「已下载录像」打开。'],
      ['翻译互动','打开互动详情即可翻译正文。翻译服务可在设置中切换，也可添加自定义服务。']
    ]},
    {title:'压制视频与导出弹幕',topics:[
      ['保存带叠层的成片','打开本地或已下载的录像，点「压制视频」，选择要写入的叠层。可在压制任务列表查看进度和保存成片。'],
      ['导出弹幕 XML','已打开 JSONL 弹幕时，点「导出弹幕 XML」即可选择保存位置。也可以先选择一个 JSONL 文件单独转换。'],
      ['文件保存位置','在设置中可分别指定录像下载和成片的默认目录。']
    ]}
  ];
  var $=function(id){return document.getElementById(id);};
  var layer=$('guideLayer'), title=$('guideTitle'), topics=$('guideTopics');
  var step=0, opener=null, firstVisit=false, sessionOpened=false, siblings=[];

  function shouldOpen(){
    try {if(localStorage.getItem(seenKey)==='1')return false;}catch(ignored){}
    if(window.PlayerWindow && PlayerWindow.shouldShowFirstRunGuide){
      try{return PlayerWindow.shouldShowFirstRunGuide();}catch(ignored){return false;}
    }
    // In a regular browser, inspect the app's own keys before startup writes any defaults.
    var preferences=['theme','layers','export','playbackRate','browseAllWhenUnfollowed','showEmoteResult','onlineAvatars','indexTranslation'];
    try{
      if(preferences.some(function(k){return localStorage.getItem(k)!==null;}))return false;
      if(['station-calendar-v1','indexTranslations.v1'].some(function(k){var v=localStorage.getItem(k);return v && v!=='[]' && v!=='{}';}))return false;
    }catch(ignored){return false;}
    return true;
  }
  var autoOpen=shouldOpen();
  function draw(){
    var page=pages[step];
    $('guideProgress').textContent='使用指引 · 第 '+(step+1)+' / '+pages.length+' 页';
    title.textContent=page.title;topics.textContent='';
    page.topics.forEach(function(pair){
      var term=document.createElement('dt'), detail=document.createElement('dd');
      term.textContent=pair[0];detail.textContent=pair[1];topics.appendChild(term);topics.appendChild(detail);
    });
    $('guidePrev').hidden=step===0;
    $('guideNext').textContent=step===pages.length-1 ? '开始使用' : '下一页';
    $('guideContent').scrollTop=0;title.focus();
  }
  function open(trigger){
    if(!layer.hidden)return;
    sessionOpened=true;firstVisit=!trigger;opener=trigger || $('openStart');step=0;
    $('guideSkip').textContent=trigger ? '关闭指引' : '跳过';
    layer.hidden=false;draw();
    siblings=[];
    Array.prototype.forEach.call(document.body.children,function(el){
      if(el===layer || /^(SCRIPT|STYLE|LINK|INPUT)$/.test(el.tagName))return;
      siblings.push({el:el,hidden:el.getAttribute('aria-hidden'),inert:el.inert});
      el.setAttribute('aria-hidden','true');if('inert' in el)el.inert=true;
    });
  }
  function close(){
    if(layer.hidden)return;
    if(firstVisit){
      try {localStorage.setItem(seenKey,'1');}catch(ignored){}
      try {if(window.PlayerWindow && PlayerWindow.dismissFirstRunGuide)PlayerWindow.dismissFirstRunGuide();}catch(ignored){}
    }
    siblings.forEach(function(item){
      if(item.hidden===null)item.el.removeAttribute('aria-hidden');else item.el.setAttribute('aria-hidden',item.hidden);
      if('inert' in item.el)item.el.inert=item.inert;
    });
    siblings=[];layer.hidden=true;
    if(opener && document.body.contains(opener))opener.focus();opener=null;
  }
  function back(){
    if(layer.hidden)return false;
    if(step>0){step--;draw();}else close();
    return true;
  }
  $('guideSkip').onclick=close;
  $('guidePrev').onclick=back;
  $('guideNext').onclick=function(){if(step===pages.length-1)close();else{step++;draw();}};
  layer.addEventListener('keydown',function(e){
    if(e.key!=='Tab')return;
    var first=$('guideSkip'),last=$('guideNext');
    if(e.shiftKey && (document.activeElement===first || document.activeElement===title)){e.preventDefault();last.focus();}
    else if(!e.shiftKey && document.activeElement===last){e.preventDefault();first.focus();}
  });
  document.addEventListener('focusin',function(event){if(!layer.hidden && !layer.contains(event.target))title.focus();});
  window.ReplayFirstRunGuide={open:open,back:back};
  function showAtStartup(){
    if(document.hidden)return;
    document.removeEventListener('visibilitychange',showAtStartup);
    if(autoOpen && !sessionOpened && (!window.AppLanguage || AppLanguage.ready()))open(null);
  }
  document.addEventListener('replay-language-changed',function(event){
    if(event.detail.first)showAtStartup();
  });
  document.addEventListener('DOMContentLoaded',function(){
    if(document.hidden)document.addEventListener('visibilitychange',showAtStartup);else showAtStartup();
  });
}());
