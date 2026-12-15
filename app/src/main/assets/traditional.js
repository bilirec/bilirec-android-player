(function () {
  'use strict';
  let characters, phrases, lengths, chineseMarkers;
  const resultCache=new Map();
  const kana=/[\u3041-\u3096\u30a1-\u30fa\uff66-\uff9d]/;
  const han=/[\u3400-\u9fff\uf900-\ufaff\ud840-\ud8ff]/;
  const protectedPart=/(\[[^\[\]\r\n]*\]|［[^［］\r\n]*］|(?:https?|ftp):\/\/[^\s<>"，。！？；、]+)/ig;

  function load() {
    if (characters) return;
    const [singleRows,phraseRows,markers]=window.ReplayTraditionalData;
    characters=new Map();
    phrases=new Map();
    lengths=new Map();
    chineseMarkers=new Set(markers);
    for (const row of singleRows.split('\n')) {
      const offset=row.indexOf('\t');
      characters.set(row.slice(0,offset),row.slice(offset+1));
    }
    for (const row of phraseRows.split('\n')) {
      const offset=row.indexOf('\t');
      const word=offset<0 ? row : row.slice(0,offset);
      phrases.set(word,offset<0 ? null : row.slice(offset+1));
      if (!lengths.has(word[0])) lengths.set(word[0],new Set());
      lengths.get(word[0]).add(word.length);
    }
    lengths.forEach((sizes,key)=>lengths.set(key,Array.from(sizes).sort((a,b)=>b-a)));
    delete window.ReplayTraditionalData;
  }

  function byCharacter(word) {
    let output='';
    for (const ch of word) output+=characters.get(ch) || ch;
    return output;
  }
  function byPhrase(text) {
    let result='';
    for (let i=0;i<text.length;) {
      const sizes=lengths.get(text[i]);
      let matched=false;
      if (sizes) for (const size of sizes) {
        if (i+size>text.length) continue;
        const word=text.slice(i,i+size),value=phrases.get(word);
        if (value===undefined) continue;
        result+=value===null ? byCharacter(word) : value;
        i+=size;
        matched=true;
        break;
      }
      if (!matched) {
        const ch=String.fromCodePoint(text.codePointAt(i));
        result+=characters.get(ch) || ch;
        i+=ch.length;
      }
    }
    return result;
  }
  function convertPlain(text) {
    if (!kana.test(text)) return byPhrase(text);
    // A kana-bearing clause normally uses Japanese spelling, including kanji
    // with different Chinese variants. Convert distinct Chinese runs in mixed text.
    return text.replace(/[^\s。！？；，、：,;:!?（）()「」『』]+/g,clause=>{
      if (!kana.test(clause)) return byPhrase(clause);
      return clause.replace(/[\u3400-\u9fff\uf900-\ufaff]+/g,run=>
        Array.from(run).some(ch=>chineseMarkers.has(ch)) ? byPhrase(run) : run);
    });
  }
  function convert(text) {
    if (typeof text!=='string' || !han.test(text)) return text;
    if (resultCache.has(text)) return resultCache.get(text);
    load();
    const pieces=text.split(protectedPart);
    const result=pieces.map((part,index)=>index%2 ? part : convertPlain(part)).join('');
    if (text.length<=1000) {
      if (resultCache.size>=768) resultCache.delete(resultCache.keys().next().value);
      resultCache.set(text,result);
    }
    return result;
  }
  function active() {
    return window.AppLanguage && AppLanguage.current()==='zh-HK' &&
      (!window.ReplayTranslate || ReplayTranslate.followsAppLanguage());
  }
  function display(text) {return active() ? convert(text) : text;}
  function setName(element,name) {
    element.dataset.traditionalName=name;
    element.dataset.userContent='';
    element.textContent=display(name);
  }
  document.addEventListener('replay-interaction-language-changed',()=>{
    document.querySelectorAll('[data-traditional-name]').forEach(el=>{el.textContent=display(el.dataset.traditionalName);});
  });
  window.ReplayTraditional={convert,active,display,setName};
}());
