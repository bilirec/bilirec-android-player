const assert=require('node:assert/strict'), path=require('path'),{pathToFileURL}=require('url');
const {chromium}=require('playwright');
const file=pathToFileURL(path.join(__dirname,'../app/src/main/assets/index.html')).href;
(async()=>{
 const b=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,channel:process.env.CHROMIUM_PATH?undefined:'msedge'});
 try{
 const p=await b.newPage({viewport:{width:320,height:720}});
 const errors=[];p.on('pageerror',e=>errors.push(e.message));
 await p.addInitScript(()=>{
  if(!localStorage.getItem('startQa')){
   localStorage.setItem('startQa','1');localStorage.setItem('replay.uiLanguage.v1','en');localStorage.setItem('replay.firstRunGuide.seen','1');
   localStorage.setItem('indexTranslations.v1',JSON.stringify([['Index-Translate-9B','同じ言葉','上次的简体译文']]));
  }
  window.requests=[];window.IndexTranslationBridge={translateTo(id,model,text,target){requests.push({id,model,text,target});if(text!=='hold')setTimeout(()=>replayIndexTranslationResult(id,target+' translation','','0'),0)}};
 });
 await p.goto(process.env.PLAYER_URL || file);await p.click('#settingsTab');
 const pref=()=>p.locator('label').filter({hasText:/Use the app language|互動資訊及譯文|交流情報と翻訳|互动信息和译文/}).locator('input[type=checkbox]');
 async function switchTo(tag){
  await p.evaluate(tag=>{AppLanguage.show();document.querySelector('input[name=appLanguage][value="'+tag+'"]').checked=true;document.querySelector('.appLanguageDialog button[type=submit]').click()},tag);
 }
 const req=word=>p.evaluate(word=>ReplayTranslate.request(word),word);
 const cached=word=>p.evaluate(word=>ReplayTranslate.get(word),word);
 assert.equal(await pref().isChecked(),true);
 assert.equal(await cached('同じ言葉'),'');
 assert.equal(await req('同じ言葉'),'en translation');
 await switchTo('ja');assert.equal(await cached('同じ言葉'),'');assert.equal(await req('同じ言葉'),'ja translation');
 await switchTo('zh-HK');assert.equal(await cached('同じ言葉'),'');
 const before=await p.evaluate(()=>requests.length);
 assert.equal(await req('后台发展[难过]'),'後台發展[难过]');
 assert.equal(await p.evaluate(()=>requests.length),before);
 await pref().uncheck();assert.equal(await cached('同じ言葉'),'上次的简体译文');
 await p.reload();await p.click('#settingsTab');assert.equal(await pref().isChecked(),false);assert.equal(await cached('同じ言葉'),'上次的简体译文');
 await pref().check();await switchTo('en');
 await p.evaluate(()=>{window.deferred=ReplayTranslate.request('hold').catch(e=>'rejected')});await p.waitForFunction(()=>requests.some(i=>i.text==='hold'));
 await switchTo('ja');assert.equal(await p.evaluate(()=>deferred),'rejected');
 await p.evaluate(()=>replayIndexTranslationResult(requests.find(i=>i.text==='hold').id,'English only','',0));
 assert.equal(await cached('hold'),'');await switchTo('en');assert.equal(await cached('hold'),'English only');
 await p.click('#localTab');
 const follow=p.locator('#follow');
 assert.match(await follow.innerText(),/Following · Tap to browse all/);await follow.click();assert.match(await follow.innerText(),/Browsing · Tap to follow playback/);await follow.click();
 await switchTo('ja');
 for(const [w,h,full] of [[280,740,false],[320,740,false],[393,830,false],[740,360,false],[690,360,true],[824,410,true]]){
  await p.setViewportSize({width:w,height:h});
  await p.evaluate(full=>{document.body.classList.toggle('full',full);document.body.classList.toggle('historyOpen',full)},full);
  const state=await p.evaluate(()=>{
   const nav=document.querySelector('#tabs'),s=document.querySelector('#historySearchToggle'),panel=document.querySelector('#panel');
   const sr=s.getBoundingClientRect(),pr=panel.getBoundingClientRect(),i=s.querySelector('svg').getBoundingClientRect();
   const tabs=nav.getClientRects().length?[...nav.querySelectorAll('button')].map(b=>{const r=document.createRange();r.selectNode(b.lastChild);return [b.textContent,r.getClientRects().length]}):[];
   return {sr:[sr.left,sr.right,sr.width],panel:[pr.left,pr.right,pr.width],onScreen:i.width===16&&i.left>=pr.left&&i.right<=pr.right&&sr.right<=innerWidth+1,hit:s.contains(document.elementFromPoint(sr.x+sr.width/2,sr.y+sr.height/2)),tabs};
  });
  assert.ok(state.onScreen&&state.hit&&state.sr[2]>=32,JSON.stringify({w,h,full,state}));
  assert.ok(state.tabs.every(t=>t[1]===1),JSON.stringify(state.tabs));
  await p.locator('#historySearchToggle').click();assert.ok(await p.locator('#historyQuery').isVisible());await p.locator('#historySearchToggle').click();
 }
 await p.evaluate(()=>document.body.classList.remove('full','historyOpen'));
 await p.setViewportSize({width:320,height:720});await p.click('#settingsTab');
 const size=await p.locator('#guideReopen').evaluate(btn=>[btn.clientWidth,btn.parentElement.clientWidth,btn.getBoundingClientRect().width]);assert.ok(Math.abs(size[2]-size[1])<=1,JSON.stringify(size));
 assert.deepEqual(errors,[]);console.log('PASS follow setting, four targets and legacy cache, in-flight switch, persisted setting, localized English follow actions, 6 Japanese player viewports with actionable search, full-width guide.');
 }finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1});

