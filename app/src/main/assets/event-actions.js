(function () {
  'use strict';
  var labels={chat:'弹幕',sc:'SC',gift:'礼物',guard:'上舰'};
  var senderBadgeClasses={medal:'senderBadgeMedal',guard:'senderBadgeGuard',admin:'senderBadgeAdmin'};
  var giftNames=new Set(['礼物','辣条','小心心','粉丝团灯牌','人气票','小花花','玫瑰','棒棒糖','干杯','牛哇牛哇']);

  function followsLanguage() {
    return !window.ReplayTranslate || !ReplayTranslate.followsAppLanguage || ReplayTranslate.followsAppLanguage();
  }
  function fieldText(template) {
    if (followsLanguage()) return AppLanguage.format.apply(null,arguments);
    var values=arguments;
    return template.replace(/\{(\d+)\}/g,function(_,i){return values[Number(i)+1];});
  }
  function itemName(event) {
    if (event.type==='guard' || giftNames.has(event.text)) return fieldText(event.text);
    if (ReplayTraditional.active()) return ReplayTraditional.convert(event.text);
    return (followsLanguage() && window.ReplayTranslate && ReplayTranslate.get(event.text)) || event.text;
  }
  function autoGift(event) {
    var service=window.ReplayTranslate;
    if (event.type==='gift' && !giftNames.has(event.text) && !ReplayTraditional.active() && !document.hidden && service &&
        service.automatic() && followsLanguage()) service.auto(event.text);
  }
  function description(event) {
    if (event.type==='gift') return fieldText('送出 {0} ×{1}',itemName(event),event.count || 1);
    if (event.type==='guard') return fieldText('开通 {0} ×{1}',itemName(event),event.count || 1);
    return ReplayTraditional.display(event.text);
  }
  function notice(event) {
    var who=ReplayTraditional.display(event.user) || fieldText('观众');
    return fieldText(event.type==='guard' ? '{0} 开通{1} · {2}个月' : '{0} 送出{1} ×{2}',
      who,itemName(event),event.count || 1);
  }
  function badgeName(item) {
    if (item.kind!=='medal') return fieldText(item.text);
    return item.level ? fieldText('{0} {1}级',ReplayTraditional.display(item.name),item.level) : ReplayTraditional.display(item.text);
  }
  function exportEvent(event) {
    if (event.type==='gift' || event.type==='guard')
      return Object.assign({},event,{noticeLabel:fieldText(labels[event.type]),noticeLine:notice(event)});
    var translated=!ReplayTraditional.active() && window.ReplayTranslate && ReplayTranslate.automatic() && ReplayTranslate.get(event.text);
    var text=translated || ReplayTraditional.display(event.text), user=ReplayTraditional.display(event.user);
    if (event.type==='sc' && !user) user=fieldText('观众');
    return text===event.text && user===event.user ? event : Object.assign({},event,{text:text,user:user});
  }

  function node(tag,text,className,host) {
    var el=document.createElement(tag);
    if (text) el.textContent=text;
    if (className) el.className=className;
    if (host) host.appendChild(el);
    return el;
  }
  function button(text,host,action,className) {
    var el=node('button',text,className || 'quiet',host);
    el.type='button'; el.onclick=action; return el;
  }
  function interactionIcon(type,host) {
    if (type==='gift') node('span','🎁','eventGiftIcon',host).setAttribute('aria-hidden','true');
    if (type==='guard') {
      var mark=node('img','','eventBoardingIcon',host);
      mark.alt=''; mark.src='boarding-badge.png';
    }
  }
  function senderBadges(event,host,terms) {
    var list=event.senderBadges;
    if (!Array.isArray(list) || !list.length) return null;
    var container=node('span','','senderBadges');
    list.forEach(function(item) {
      if (!item || typeof item.text!=='string' || !item.text ||
          !Object.prototype.hasOwnProperty.call(senderBadgeClasses,item.kind)) return;
      var text=badgeName(item);
      var badge=node('span',text,'senderBadge '+senderBadgeClasses[item.kind],container);
      badge.title=text;
      badge.dataset.userContent='';
      badge.dataset.hitField='senderBadges';
      if (terms && terms.length) highlight(badge,terms);
    });
    if (!container.firstChild) return null;
    if (host) host.appendChild(container);
    return container;
  }
  function fold(text) {
    var value=text.toLowerCase();
    return value.normalize ? value.normalize('NFKC') : value;
  }
  function normalize(text) {return fold(String(text || '').trim());}
  function words(query) {
    return normalize(query).split(/\s+/).filter(Boolean);
  }
  function translation(event,terms) {
    var preferred=window.ReplayTranslate ? ReplayTranslate.get(event.text) : '';
    if(!terms || !terms.length || !window.ReplayTranslate || !ReplayTranslate.translations)return preferred;
    var found=[],covered=new Set();
    translations(event).forEach(function(text){
      var searchable=fold(text);
      var hits=terms.filter(function(term){return !covered.has(term) && searchable.indexOf(term)>=0;});
      if(hits.length){found.push(text);hits.forEach(function(term){covered.add(term);});}
    });
    return found.length?found.join('\n'):preferred;
  }
  function translations(event) {
    if (!window.ReplayTranslate) return [];
    return ReplayTranslate.translations ? ReplayTranslate.translations(event.text) : [translation(event)];
  }
  function matches(event,terms,field) {
    if (!terms.length) return true;
    var fields=[];
    if (field==='all' || field==='body') fields.push(event.text,description(event));
    if (field==='all') {
      fields.push(labels[event.type],fieldText(labels[event.type]));
      if (Array.isArray(event.senderBadges)) event.senderBadges.forEach(function(badge) {
        if (badge && badge.text) fields.push(badge.text,badgeName(badge));
      });
    }
    if (field==='all' || field==='user') fields.push(event.user,ReplayTraditional.display(event.user) || fieldText('匿名用户'));
    if (field==='all' || field==='uid') fields.push(event.uid);
    if (field==='all' || field==='translation') fields=fields.concat(translations(event));
    var searchable=normalize(fields.filter(Boolean).join(' '));
    return terms.every(function(term) {return searchable.indexOf(term)>=0;});
  }
  var graphemes=window.Intl && Intl.Segmenter ? new Intl.Segmenter(undefined,{granularity:'grapheme'}) : null;
  function sourceSpans(text){
    var spans=[];
    if(graphemes){
      for(var part of graphemes.segment(text))spans.push([part.index,part.index+part.segment.length]);
    }else{
      var offset=0;
      for(var ch of text){
        var end=offset+ch.length,prior=spans[spans.length-1];
        var combines=prior && (/[\u0300-\u036f\u3099\u309a\uff9e\uff9f\ufe00-\ufe0f]/.test(ch) ||
          fold(text.slice(prior[0],end)).length<fold(text.slice(prior[0],offset)).length+fold(ch).length);
        if(combines)prior[1]=end;else spans.push([offset,end]);
        offset=end;
      }
    }
    return spans;
  }
  function matchRanges(text,terms) {
    var value=fold(text),ranges=[];
    if (ReplayTraditional.active()) terms=Array.from(new Set(terms.concat(terms.map(ReplayTraditional.convert))));
    terms.forEach(function(term){
      if(!term)return;
      var run=null;
      for(var i=value.indexOf(term);i!==-1;i=value.indexOf(term,i+1)){
        if(run && i<=run[1])run[1]=i+term.length;
        else {run=[i,i+term.length];ranges.push(run);}
      }
    });
    if(!ranges.length)return ranges;
    if(value!==text && /[^\x00-\x7f]/.test(text)){
      // A full-width character, ligature or decomposed syllable can cover a
      // different number of UTF-16 units after folding. Mark its original glyph.
      var offsets=[],spans=sourceSpans(text);
      if(spans.reduce(function(sum,s){return sum+fold(text.slice(s[0],s[1])).length;},0)!==value.length){
        // Some compatibility characters compose across grapheme boundaries (e.g. ㄱ+ㅏ).
        var combined=[];
        spans.forEach(function(span){
          var previous=combined[combined.length-1];
          if(previous && fold(text.slice(previous[0],span[1])).length <
            fold(text.slice(previous[0],previous[1])).length+fold(text.slice(span[0],span[1])).length)previous[1]=span[1];
          else combined.push(span);
        });
        spans=combined;
      }
      spans.forEach(function(span){
        var n=fold(text.slice(span[0],span[1])).length;
        while(n--)offsets.push(span);
      });
      ranges.forEach(function(hit){
        hit[0]=offsets[hit[0]][0];hit[1]=offsets[hit[1]-1][1];
      });
    }
    ranges.sort(function(a,b){return a[0]-b[0];});
    var merged=[];
    ranges.forEach(function(hit){
      var previous=merged[merged.length-1];
      if(previous && hit[0]<=previous[1])previous[1]=Math.max(previous[1],hit[1]);
      else merged.push(hit);
    });
    return merged;
  }
  function highlight(root,terms) {
    if(!root)return;
    var marked=root.querySelectorAll('mark.searchHit');
    Array.prototype.forEach.call(marked,function(mark){
      var parent=mark.parentNode;
      parent.replaceChild(document.createTextNode(mark.textContent),mark);parent.normalize();
    });
    if(!terms || !terms.length)return;
    var walker=document.createTreeWalker(root,4),nodes=[],textNode;
    while((textNode=walker.nextNode()))nodes.push(textNode);
    nodes.forEach(function(original){
      var text=original.data,hits=matchRanges(text,terms);
      if(!hits.length)return;
      var piece=document.createDocumentFragment(),start=0;
      hits.forEach(function(hit){
        if(start<hit[0])piece.appendChild(document.createTextNode(text.slice(start,hit[0])));
        node('mark',text.slice(hit[0],hit[1]),'searchHit',piece);start=hit[1];
      });
      if(start<text.length)piece.appendChild(document.createTextNode(text.slice(start)));
      original.parentNode.replaceChild(piece,original);
    });
  }
  function copy(text) {
    if (!text) return;
    var done=false;
    if (window.PlayerWindow && PlayerWindow.copyReplayText) {
      try {PlayerWindow.copyReplayText(text); done=true;} catch (error) {}
    }
    if (!done) {
      var input=node('textarea',text,'eventCopyBuffer',document.body);
      input.value=text; input.select();
      try {done=document.execCommand('copy');} catch (error) {}
      input.remove();
    }
    window.replayPlayer.say(done?'已复制':'无法访问剪贴板，请长按文字复制');
  }
  function actions(host,event) {
    host.textContent='';
    var line=node('div','','eventTools',host);
    var box=node('p','','eventTranslation',host);
    var output=translation(event); box.textContent=output; box.hidden=!output;
    if (event.text) button('复制正文',line,function(){copy(event.text);});
    if (event.uid) button('复制 UID',line,function(){copy(event.uid);});
    if (!event.text || !window.ReplayTranslate) return;
    var translate=button('翻译正文',line,function(){
      translate.disabled=true; translate.textContent='正在翻译';
      var target=ReplayTranslate.targetLanguage();
      ReplayTranslate.request(event.text).then(function(reply){
        box.textContent=translation(event) || (ReplayTranslate.targetLanguage()===target ? reply : '');
        box.hidden=!box.textContent; translate.textContent='翻译正文';
      },function(error){
        translate.textContent='重试翻译'; window.replayPlayer.say(error.message || '翻译暂不可用');
      }).then(function(){translate.disabled=false;});
    });
  }
  function stamp(seconds) {
    var n=Math.floor(Math.max(0,seconds || 0));
    var h=Math.floor(n/3600), m=Math.floor(n/60)%60, s=n%60;
    return (h?h+':':'')+('0'+m).slice(-2)+':'+('0'+s).slice(-2);
  }
  window.ReplayEventActions={node:node,button:button,labels:labels,words:words,matches:matches,
    fieldText:fieldText,description:description,notice:notice,exportEvent:exportEvent,autoGift:autoGift,
    translation:translation,highlight:highlight,actions:actions,copy:copy,stamp:stamp,senderBadges:senderBadges,interactionIcon:interactionIcon};
}());
