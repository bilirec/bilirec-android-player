(function () {
  'use strict';
  // Each bracketed emote stays in its original slot, including unknown and repeated emotes.
  const protectedRun=/(\[[^\[\]\r\n]+\]|［[^［］\r\n]+］|\r\n|\r|\n)/g;
  function tokens(text) {return (text.match(protectedRun)||[]).filter(part=>part.trim());}
  function sameTokens(source,translated) {
    const expected=tokens(source),actual=tokens(translated);
    return expected.length===actual.length && expected.every((part,i)=>part===actual[i]);
  }
  function plan(texts) {
    const parts=[],indices=new Map();
    const layouts=texts.map(text=>{
      const layout=[];
      text.split(protectedRun).forEach((part,i)=>{
        const core=part.trim();
        if (i%2 || !core || !/[A-Za-z\u00c0-\u02af\u0370-\u052f\u0590-\u1fff\u3040-\u30ff\u3400-\u9fff\uac00-\ud7af\uff66-\uff9f]/.test(core)) {
          layout.push(part);return;
        }
        let id=indices.get(core);
        if (id===undefined) {id=parts.length;indices.set(core,id);parts.push(core);}
        const start=part.indexOf(core);
        layout.push(part.slice(0,start),id,part.slice(start+core.length));
      });
      return layout;
    });
    return {parts,restore(values) {
      if (!Array.isArray(values) || values.length!==parts.length || values.some(v=>typeof v!=='string' || !v.trim()))
        throw Error('翻译服务没有返回可用译文。');
      return layouts.map(layout=>layout.map(part=>typeof part==='number'?values[part]:part).join(''));
    }};
  }
  window.ReplayTranslationParts={plan,sameTokens,plain:text=>text.replace(protectedRun,' ')};
}());
