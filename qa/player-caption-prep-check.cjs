const assert=require('node:assert/strict'),path=require('node:path'),{pathToFileURL}=require('node:url');
const {chromium}=require('playwright');
const assets=path.join(__dirname,'../app/src/main/assets');
const sample=path.join(__dirname,'assets/clip.mp4');
const cueText='WEBVTT\n\none\n00:00:00.000 --> 00:00:01.121\n吃饭[开心]\n\ntwo\n00:00:00.920 --> 00:00:03.003\n看戏\n';
(async()=>{
 const b=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,channel:process.env.CHROMIUM_PATH?undefined:'msedge'});
 try {
  const p=await b.newPage({viewport:{width:400,height:770}}),errors=[];
  p.on('pageerror',e=>{errors.push(e.message);console.error(e)});p.setDefaultTimeout(8000);
  await p.addInitScript(()=>{localStorage.setItem('replay.uiLanguage.v1','zh-CN');localStorage.setItem('replay.firstRunGuide.seen','1');});
  await p.goto(process.env.PLAYER_URL || pathToFileURL(path.join(assets,'index.html')).href);
  await p.evaluate(()=>{
   window.testState={target:'en',enabled:true,follow:true,calls:[],q:[]};
   Object.assign(ReplayTranslate,{
    targetLanguage:()=>testState.target,captionNeedsTranslation:text=>/[\u4e00-\u9fff]/.test(text.replace(/\[[^\]]+\]/g,'')),
    captionsEnabled:()=>testState.enabled,followsAppLanguage:()=>testState.follow,selectedRoute:()=>'test',
    requestCaptions(texts){testState.calls.push(texts);return new Promise((res,rej)=>testState.q.push({res,rej}));}
   });
  });
  await p.locator('#bundleInput').setInputFiles([sample]);
  await p.waitForFunction(()=>document.querySelector('#video').readyState>0);
  async function loadSubs(name,text=cueText){
   await p.locator('#subsInput').setInputFiles({name,mimeType:'text/vtt',buffer:Buffer.from(text)});
   await p.waitForFunction(n=>document.querySelector('#subsLabel').textContent.includes(n)&& !document.querySelector('#subsLabel').textContent.includes('读取中'),name);
  }
  const getCues=()=>p.evaluate(()=>replayPlayer.exportData().cues.map(c=>[c.start,c.end,c.text]));
  const visible=async()=>{await p.waitForFunction(()=>!document.querySelector('#captionPrep').hidden)};
  const change=async(values)=>p.evaluate(values=>{Object.assign(testState,values);document.dispatchEvent(new Event('replay-interaction-language-changed'));},values);
  await loadSubs('本地.vtt');
  await p.evaluate(()=>document.querySelector('#play').click());
  await visible();await p.waitForFunction(()=>testState.q.length);
  assert.equal(await p.locator('#video').evaluate(v=>v.paused),true);
  assert.deepEqual(await p.evaluate(()=>testState.calls[0]),['吃饭[开心]','看戏']);
  await p.evaluate(()=>testState.q.shift().res(['Enjoy the meal [开心].','Watch the show.']));
  await p.waitForFunction(()=>!document.querySelector('#video').paused && document.querySelector('#captionPrep').hidden);
  assert.deepEqual(await getCues(),[[0,1.121,'Enjoy the meal [开心].'],[0.920,3.003,'Watch the show.']]);
  await p.evaluate(()=>replayPlayer.pause());
  await change({target:'zh-HK',enabled:false});
  assert.deepEqual(await getCues(),[[0,1.121,'吃飯[开心]'],[0.920,3.003,'看戲']]);
  assert.equal(await p.evaluate(()=>testState.calls.length),1);
  await change({target:'ja'});assert.match((await getCues())[0][2],/吃饭/);
  await change({enabled:true});
  await p.evaluate(()=>document.querySelector('#play').click());await visible();await p.waitForFunction(()=>testState.q.length);
  await p.evaluate(()=>testState.q.shift().rej(Error('unavailable')));
  await p.waitForFunction(()=>!document.querySelector('#video').paused && !document.querySelector('#retryCaptionsLocal').hidden);
  assert.match((await getCues())[0][2],/吃饭/);
  await p.click('#retryCaptionsLocal');await p.waitForFunction(()=>testState.q.length);
  await loadSubs('新配套.vtt',cueText.replace('吃饭[开心]','新台词'));
  await p.evaluate(()=>testState.q.shift().res(['wrong file','wrong file']));
  assert.equal((await getCues())[0][2],'新台词');
  await p.evaluate(()=>replayPlayer.pause());
  await p.locator('#onlineTab').click();
  const url='https://media.example.test/check.mp4';
  await p.route(url,r=>r.fulfill({path:sample,contentType:'video/mp4'}));
  await p.evaluate(url=>replayOpenOnline({url,title:'Fixture',start:true,loadingEvents:false,loadingSubs:true}),url);
  await visible();assert.ok(await p.locator('#video').evaluate(v=>v.paused));
  const before=await p.evaluate(()=>testState.calls.length);
  await p.evaluate(()=>document.querySelector('#skipCaptionPrep').click());
  await p.waitForFunction(()=>!document.querySelector('#video').paused);
  await p.evaluate(([url,vtt])=>replayOnlineData(url,undefined,BilirecFiles.parseSubtitles(vtt,'side.vtt')),[url,cueText]);
  assert.equal(await p.evaluate(()=>testState.calls.length),before);
  const dl='http://127.0.0.1:4123/replay-local/aaaa.mp4';
  await p.route(dl,r=>r.fulfill({path:sample,contentType:'video/mp4'}));
  await p.evaluate(([url,vtt])=>{testState.q=[];replayCloseOnline();replayOpenDownloaded({url,uri:'content://fixture/1',cues:BilirecFiles.parseSubtitles(vtt,'side.vtt'),title:'local cache',start:true})},[dl,cueText]);
  await visible();await p.waitForFunction(()=>testState.q.length>0);
  await p.evaluate(()=>testState.q[0].res(['字幕1','字幕2']));
  await p.waitForFunction(()=>!document.querySelector('#video').paused);
  assert.equal((await getCues())[1][2],'字幕2');
  assert.deepEqual(errors,[]);await p.close();
  const app=await b.newPage();
  await app.addInitScript(()=>{
   localStorage.setItem('replay.uiLanguage.v1','en');localStorage.setItem('replay.firstRunGuide.seen','1');
   window.batchCalls=[];
   const fake=(id,parts,target)=>{
    batchCalls.push({parts,target});
    const translations=parts.map(t=>(target==='en'?{'吃饭':'Eat','看戏':'Watch the play'}:{'吃饭':'食事','看戏':'観劇'})[t]);
    setTimeout(()=>replayIndexTranslationResult(id,parts.length===1?translations[0]:JSON.stringify(translations),'',0),25);
   };
   window.IndexTranslationBridge={translateLinesTo:(id,model,parts,target)=>fake(id,JSON.parse(parts),target),translateTo:(id,model,text,target)=>fake(id,[text],target)};
  });
  await app.goto(process.env.PLAYER_URL || pathToFileURL(path.join(assets,'index.html')).href);
  await app.locator('#bundleInput').setInputFiles([sample]);await app.waitForFunction(()=>video.readyState>0);
  await app.locator('#subsInput').setInputFiles({name:'pipeline.vtt',mimeType:'text/vtt',buffer:Buffer.from(cueText)});
  await app.waitForFunction(()=>replayPlayer.exportData().cues.length===2);
  const originalIds=await app.evaluate(()=>replayPlayer.exportData().cues.map(c=>c.id));
  await app.evaluate(()=>document.querySelector('#play').click());
  await app.waitForFunction(()=>replayPlayer.exportData().cues[0].text==='Eat[开心]' && !video.paused);
  assert.deepEqual(await app.evaluate(()=>batchCalls),[{target:'en',parts:['吃饭','看戏']}]);
  async function language(tag) {
   await app.evaluate(tag=>{AppLanguage.show();document.querySelector('[name=appLanguage][value="'+tag+'"]').checked=true;document.querySelector('.appLanguageDialog button[type=submit]').click();},tag);
  }
  await app.evaluate(()=>replayPlayer.pause());await language('ja');
  await app.evaluate(()=>document.querySelector('#play').click());
  await app.waitForFunction(()=>replayPlayer.exportData().cues[0].text==='食事[开心]');
  await app.evaluate(()=>replayPlayer.pause());await language('zh-HK');
  assert.equal(await app.evaluate(()=>replayPlayer.exportData().cues[0].text),'吃飯[开心]');
  assert.deepEqual(await app.evaluate(()=>batchCalls.map(x=>x.target)),['en','ja']);
  assert.deepEqual(await app.evaluate(()=>replayPlayer.exportData().cues.map(c=>c.id)),originalIds);
  console.log('PASS VTT pre-play, preserving cue IDs/timestamps and overlaps, offline HK, network opt-out, failure fallback/retry, stale source handling, online missing/skip, downloaded playback; real translation queue + native contract, two locales, protected emote and offline conversion.');
 }finally{await b.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
