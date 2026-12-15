const assert=require('node:assert/strict'),path=require('path'),{pathToFileURL}=require('url');
const {chromium}=require('playwright');
(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH,channel:process.env.CHROMIUM_PATH?undefined:'msedge'});
 try{
 const p=await browser.newPage({viewport:{width:393,height:820}});
 const errors=[];p.on('pageerror',err=>errors.push(err.message));
 await p.addInitScript(()=>{
   localStorage.setItem('replay.uiLanguage.v1','zh-HK');localStorage.setItem('replay.firstRunGuide.seen','1');
   window.sent=[];window.copied='';window.IndexTranslationBridge={translateTo(...args){sent.push(args)}};
   window.ExportBridge={queue(){return '{"activeId":"","tasks":[]}'},start(source,payload){window.encoded=JSON.parse(payload)}};
   window.PlayerWindow={selectLocalVideo(){},copyReplayText(v){copied=v},playing(){},getPreference(){return ''},setPreference(){}};
 });
 await p.goto(process.env.PLAYER_URL || pathToFileURL(path.join(__dirname,'../app/src/main/assets/index.html')).href);
 assert.deepEqual(await p.evaluate(()=>[
   ReplayTraditional.convert('头发发展 皇后后来 干杯干部 网络后台'),
   ReplayTraditional.convert('今天买了チョコ。彼は国立図書館で本を読みました。'),
   ReplayTraditional.convert('请看[难过]  [干杯]😀 https://example.test/头发')]
 ),['頭髮發展 皇后後來 乾杯幹部 網絡後台','今天買了チョコ。彼は国立図書館で本を読みました。','請看[难过]  [干杯]😀 https://example.test/头发']);
 const uname='头发变长',body='头发发展[难过]很开心';
 const rows=[
  {type:'danmaku',user:uname,ts:0.1,uid:'90071992547409937',text:body,medal_name:'头发团',medal_level:8},
  {type:'super_chat',user:uname,ts:0.2,uid:'72',message:'这条醒目留言[干杯]',price:50,time:5},
  {type:'gift',user:uname,ts:0.3,uid:'73',gift_name:'小黄鸭',num:2}
 ];
 await p.click('#openStart');await p.locator('#videoInput').setInputFiles(path.join(__dirname,'assets/clip.mp4'));
 await p.waitForFunction(()=>video.readyState>0);
 await p.locator('#eventsInput').setInputFiles({name:'replay.jsonl',mimeType:'application/octet-stream',buffer:Buffer.from(rows.map(r=>JSON.stringify(r)).join('\n'))});
 await p.click('#fileDone');await p.click('#follow');await p.locator('.eventRow').nth(2).waitFor();
 assert.match(await p.locator('.eventRow').nth(0).innerText(),/頭髮變長.*90071992547409937/s);
 assert.match(await p.locator('.eventRow').nth(0).innerText(),/頭髮團/);
 assert.equal(await p.locator('.eventText').nth(0).innerText(),'頭髮發展[难过]很開心');
 assert.match(await p.locator('.eventText').nth(2).innerText(),/小黃鴨/);
 assert.equal(await p.locator('.eventTranslation:visible').count(),0);
 await p.locator('.eventRow').first().click();assert.equal(await p.locator('#detailText').innerText(),'頭髮發展[难过]很開心');
 await p.locator('#detailTools button').first().click();assert.equal(await p.evaluate(()=>copied),body);await p.click('#closeSheet');
 await p.click('#historySearchToggle');await p.fill('#historyQuery','头发发展');await p.waitForFunction(()=>document.querySelectorAll('.eventRow').length===1);
 assert.equal(await p.locator('mark.searchHit').first().innerText(),'頭髮發展');
 await p.click('#exportButton');await p.click('#exportSheet button.primary');await p.waitForFunction(()=>!!window.encoded);await p.click('#closeSheet');
 const ex=await p.evaluate(()=>encoded.events);
 assert.equal(ex[0].text,'頭髮發展[难过]很開心');assert.equal(ex[1].user,'頭髮變長');assert.match(ex[2].noticeLine,/頭髮變長.*小黃鴨/);
 await p.click('#settingsTab');const box=p.locator('label').filter({hasText:/互動資訊及譯文/}).locator('input');
 await box.uncheck();await p.click('#localTab');await p.waitForFunction(()=>document.querySelector('.eventText').textContent==='头发发展[难过]很开心');
 assert.deepEqual(await p.evaluate(()=>sent),[]);
 assert.deepEqual(errors,[]);console.log('PASS HK offline on/off, raw copy, SC/chat/gift/medal names and bodies, emoji, raw/synonym search, native export, Japanese clauses, zero translation requests');
 } finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});

