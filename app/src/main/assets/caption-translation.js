(function () {
  'use strict';

  // Only cue bodies go to the service. The parsed VTT remains the owner of cue IDs and times.
  function parts(text) {
    if (text.length <= 1100) return [text];
    var chunks=[], current='';
    var tokens=text.match(/\[[^\[\]\r\n]*\]|［[^［］\r\n]*］|[^\[\]［］\s。！？；.!?;]{1,500}[。！？；.!?;]*|[\s\S]/gu) || [];
    tokens.forEach(function(token) {
      if (current && current.length+token.length>1100) {chunks.push(current); current='';}
      current+=token;
    });
    if (current) chunks.push(current);
    return chunks;
  }

  function create(notify) {
    var state=null;
    function select(source,cues,loading,enabled) {
      var service=window.ReplayTranslate;
      var language=enabled && service && service.followsAppLanguage() ? service.targetLanguage() : '';
      var remote=language==='ja' || language==='en';
      if (remote && !service.captionsEnabled()) {language=''; remote=false;}
      var route=remote ? service.selectedRoute() : '';
      if (state && source===state.source && cues===state.raw && language===state.language &&
          route===state.route && loading===state.loading) return false;
      if (state && state.phase==='working' && service.cancelCaptions) service.cancelCaptions();
      var keepSkip=state && state.skipped && state.source===source && state.language===language &&
        (state.raw===cues || state.loading);
      state={source:source,raw:cues,display:cues,language:language,route:route,loading:loading,
        skipped:!!keepSkip,phase:'original',done:0,total:0,run:0};
      if (language==='zh-HK' && cues.length) {
        state.display=cues.map(function(cue) {
          var text=window.ReplayTraditional.convert(cue.text);
          return text===cue.text ? cue : Object.assign({},cue,{text:text});
        });
        state.phase='local';
      } else if (remote && !state.skipped) {
        if (loading) state.phase='reading';
        else if (cues.isVtt && cues.length) state.phase='pending';
      }
      return true;
    }

    function start() {
      var job=state;
      if (!job || job.phase!=='pending') return !!job && (job.phase==='reading' || job.phase==='working');
      var service=window.ReplayTranslate;
      var unique=new Map(), lines=job.raw.map(function(cue) {
        var pieces=parts(cue.text);
        pieces.forEach(function(piece) {
          var text=piece.trim();
          if (text && !unique.has(text) && service.captionNeedsTranslation(text)) unique.set(text,null);
        });
        return pieces;
      });
      if (!unique.size) {job.phase='original';return false;}
      job.phase='working';
      var texts=Array.from(unique.keys()), next=0, run=++job.run;
      job.done=0; job.total=texts.length;
      function current() {return state===job && job.run===run;}
      function batch() {
        if (!current()) return;
        if (next>=texts.length) {
          job.display=job.raw.map(function(cue,index) {
            var originals=lines[index], pieces=originals.map(function(piece) {
              var key=piece.trim(), value=unique.get(key);
              return value ? piece.replace(key,function(){return value;}) : piece;
            });
            var translated=pieces.reduce(function(output,piece,index) {
              if (job.language==='en' && index && /[A-Za-z0-9]$/.test(output) && /^[A-Za-z0-9]/.test(piece) &&
                  (piece!==originals[index] || pieces[index-1]!==originals[index-1])) output+=' ';
              return output+piece;
            },'');
            return translated===cue.text ? cue : Object.assign({},cue,{text:translated});
          });
          job.phase='translated'; notify(true); return;
        }
        var group=[], length=0;
        while (next<texts.length && group.length<8 && (!group.length || length+texts[next].length<=1600)) {
          var text=texts[next++]; group.push(text); length+=text.length;
        }
        Promise.resolve().then(function(){
          if (current()) return service.requestCaptions(group);
        }).then(function(values) {
          if (!current()) return;
          if (!Array.isArray(values) || values.length!==group.length ||
              values.some(function(text){return typeof text!=='string' || !text.trim();})) throw Error();
          group.forEach(function(text,i){unique.set(text,values[i]);});
          job.done+=group.length; notify(false); batch();
        }).catch(function() {
          if (current()) {job.phase='failed';notify(true);}
        });
      }
      batch();
      return true;
    }
    function pause() {
      if (state && state.phase==='working') {
        state.run++;state.phase='pending';
        if (window.ReplayTranslate.cancelCaptions) ReplayTranslate.cancelCaptions();
      }
    }
    function skip() {
      if (!state) return;
      if (state.phase==='working' && window.ReplayTranslate.cancelCaptions) ReplayTranslate.cancelCaptions();
      state.run++;state.skipped=true;state.phase='original';state.display=state.raw;notify(true);
    }
    function retry() {
      if (!state || state.phase!=='failed') return;
      state.phase='pending';start();notify(false);
    }
    return {select:select,start:start,pause:pause,skip:skip,retry:retry,current:function(){return state;}};
  }
  window.createReplayCaptionTranslation=create;
}());
