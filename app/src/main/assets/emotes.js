(function () {
  'use strict';
  var last=null, serial=0, remoteDone=false, pending=false, bypass=false, loading=0;
  var images=Object.create(null), aliases=Object.create(null), request=Object.create(null), labels=[];
  var labelCounts=Object.create(null), decoded=Object.create(null), readyLabels=0;
  var status=document.getElementById('emoteStatus'), label=document.getElementById('emoteLabel'), action=document.getElementById('emoteAction');
  var bracket=/\[[^\[\]\r\n]{1,100}\]/g;
  var paintTimer=0, progressTimer=0, showResult=false;
  function renderProgress() {
    progressTimer=0;
    var text=(pending?'正在缓存表情 ':'表情已就绪 ')+readyLabels+' / '+labels.length;
    if (!pending && readyLabels<labels.length) text+=' · 其余用文字';
    if (label.textContent!==text) label.textContent=text;
    var caption=pending ? '先用文字播放' : '重试缺失表情';
    if (action.textContent!==caption) action.textContent=caption;
    var hidden=pending ? bypass : readyLabels===labels.length;
    if (action.hidden!==hidden) action.hidden=hidden;
    status.hidden=!labels.length || (!pending && !showResult) || (pending && bypass);
  }
  function progress(immediate) {
    var was=pending;
    pending=!(remoteDone && loading===0);
    if (immediate || !pending) {
      clearTimeout(progressTimer);
      renderProgress();
      if (was && !pending) notify(true);
    } else if (!progressTimer) progressTimer=setTimeout(renderProgress,120);
  }
  function notify(ready) {
    if (ready) {clearTimeout(paintTimer);paintTimer=0;if(window.replayEmotesChanged)window.replayEmotesChanged(true);return;}
    if (!paintTimer) paintTimer=setTimeout(function(){
      paintTimer=0;if(window.replayEmotesChanged)window.replayEmotesChanged(false);
    },250);
  }
  function prepare(records,force) {
    if (records===last && !force) return;
    clearTimeout(paintTimer); clearTimeout(progressTimer); paintTimer=progressTimer=0;
    serial++; last=records; loading=0;pending=false;bypass=false;remoteDone=false;
    images=Object.create(null);aliases=Object.create(null);request=Object.create(null);
    labelCounts=Object.create(null);decoded=Object.create(null);readyLabels=0;
    action.hidden=true;status.hidden=true;labels=[];
    if (!window.EmoteBridge) return;
    records.forEach(function (r) {
      if (r.type!=='chat')return;
      if (r.emoteUrl) {
        request['@'+r.emoteUrl]=r.emoteUrl;
        request[r.text]=r.emoteUrl;
      } else if (r.dmType===1 && r.text.length<=100 && !request[r.text]) request[r.text]='';
      (r.text.match(bracket)||[]).forEach(function(t){if(!(t in request))request[t]='';});
    });
    labels=Object.keys(request).filter(function(k){return k[0]!=='@';});
    if (!labels.length) {EmoteBridge.cancel(serial); return;}
    pending=true;progress(true);
    EmoteBridge.prepare(serial,String(records.roomId||''),JSON.stringify(request));
  }
  window.replayEmoteBatch=function(id,json,end) {
    if(id!==serial)return;
    var found=JSON.parse(json);
    Object.keys(found).forEach(function(k){
      var digest=found[k];if(!/^[a-f0-9]{64}$/.test(digest))return;
      var old=aliases[k];
      if (old!==digest) {
        aliases[k]=digest;
        if (k[0]!=='@' && k in request) {
          if (old) {
            labelCounts[old]--;
            if (decoded[old]) readyLabels--;
          }
          labelCounts[digest]=(labelCounts[digest]||0)+1;
          if (decoded[digest]) readyLabels++;
        }
      }
      if(images[digest])return;
      var img=new Image();images[digest]=img;loading++;
      function settled(ok) {
        img.onload=img.onerror=null;
        if(id!==serial)return;
        decoded[digest]=ok;
        if(ok) readyLabels+=labelCounts[digest]||0;
        loading--;progress(false);
        if (bypass && pending) notify(false);
      }
      img.onload=function(){settled(img.naturalWidth>0);};
      img.onerror=function(){settled(false);};
      img.src='https://replay-assets.invalid/'+digest+'.png';
    });
    if(end)remoteDone=true;progress(false);
  };
  action.onclick=function(){
    if(pending){bypass=true;progress(true);notify(true);if(window.replayStartTextPreview)window.replayStartTextPreview();}
    else if(last)prepare(last,true);
  };
  window.addEventListener('online',function(){if(last && !pending && !action.hidden)prepare(last,true);});
  function imageFor(key){var img=images[aliases[key]];return img && img.naturalWidth ? img : null;}
  window.ReplayEmotes={
    showResult:function(show){showResult=!!show;renderProgress();},
    prepare:prepare,pending:function(){return pending && !bypass;},
    hasImages:function(){return readyLabels>0;},
    files:function(){return aliases;},
    runs:function(text,record){
      var whole=record && record.emoteUrl && imageFor('@'+record.emoteUrl) || imageFor(text);
      if(whole)return [{image:whole}];
      if(text.indexOf('[')<0)return [text];
      var result=[], end=0, match;
      bracket.lastIndex=0;
      while((match=bracket.exec(text))){
        var image=imageFor(match[0]);if(!image)continue;
        if(match.index>end) result.push(text.slice(end,match.index));
        result.push({image:image});end=bracket.lastIndex;
      }
      if(end<text.length)result.push(text.slice(end));
      return result;
    }
  };
}());
