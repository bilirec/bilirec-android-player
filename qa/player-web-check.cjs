const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { chromium } = require('playwright');
const assetURL = pathToFileURL(path.join(__dirname, '../app/src/main/assets/index.html')).href;
const sample = path.join(__dirname,'assets/clip.mp4');

async function verify(browser, width, system, selection) {
  const page = await browser.newPage({ viewport: { width, height: 710 }, colorScheme: 'light', locale: system });
  await page.route('https://media.example.test/replay.mp4', route=>route.fulfill({path:sample,contentType:'video/mp4'}));
  const faults = [];
  page.on('pageerror', error => { faults.push(error.message); console.error(error); });
  page.on('requestfailed', request => {
    if (request.url().startsWith('blob:') && request.failure().errorText==='net::ERR_ABORTED') return;
    faults.push([request.url(), request.failure()]);
  });
  await page.addInitScript(() => {
    window.calls = [];
    window.PlayerWindow = {
      systemLanguageTag() { return navigator.language; },
      shouldShowFirstRunGuide() { return !localStorage.getItem('guideQA'); },
      dismissFirstRunGuide() { localStorage.setItem('guideQA','1'); },
      playing() {},
      fullscreen() {},
      selectLocalVideo() {},
      exportCurrentXml(kind,token,name) { window.calls.push({ action:'xml',kind,token,name }); }
    };
    let station = { address:'', room:'', user:'', sourceId:'', hasPassword:false };
    window.StationBridge = {
      normalizeAddress(address) {
        return address === 'vtb.bilirec.org' ? 'https://vtb.bilirec.org' : address;
      },
      request(id, action, data) {
        const args = JSON.parse(data);
        window.calls.push({ action,args });
        let result;
        if (action === 'settings') result=station;
        else if (action === 'save') {
          station={address:args.address,room:'',user:'',sourceId:'standalone',hasPassword:false};
          result={config:station,folders:[{name:'Demo station folder',path:'example'}]};
        } else if (action === 'browse') result={month:'202611',items:[{name:'Example video.mp4',
          path:'example/Example video.mp4',timestamp:'20261118_175959',sourceId:'standalone',size:1900000}]};
        else if (action === 'play') result={url:'https://media.example.test/replay.mp4',title:'Example video.mp4'};
        else if (action === 'events') result={events:'<i><d p="0.1,1,25,16777215,0,0,42,0">Station comment</d></i>'};
        else if (action === 'subs') result={subs:'WEBVTT\n\n00:00:00.000 --> 00:00:05.000\nStation caption\n'};
        else if (action==='sidecarPresence') result={state:'present'};
        else if (action==='duration') result={seconds:3200};
        queueMicrotask(() => window.stationNativeResult(id,JSON.stringify({ok:true,data:result})));
      }
    };
    window.DownloadBridge = {
      request(id, action) {
        window.calls.push({ action });
        queueMicrotask(() => window.replayDownloadResult(id,JSON.stringify({ok:true,data:[]})));
      }
    };
    window.ExportBridge = {
      queue() { return '{"activeId":"","tasks":[]}'; },
      start(source, payload) { window.calls.push({ action:'export',source,payload:JSON.parse(payload) }); }
    };
    window.IndexTranslationBridge = {
      translate() {},
      configure(id) { queueMicrotask(()=>window.replayTranslationConfiguration(id,JSON.stringify({profiles:[]}),'') ); }
    };
  });
  async function audit(label) {
    if (!process.env.BILIREC_UI_AUDIT) return;
    const data = await page.evaluate(() => {
      const host = document.querySelector('[aria-modal=true]:not([aria-hidden=true])');
      const tree = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
      const sample = [], outside = [];
      while(tree.nextNode()) {
        const node=tree.currentNode, el=node.parentElement;
        if (!node.data.trim() || el.closest('[hidden],[aria-hidden=true],script,style,[data-user-content]') || !el.getClientRects().length) continue;
        const rect=el.getBoundingClientRect();
        if (rect.right<0 || rect.left>innerWidth || rect.bottom<0 || rect.top>innerHeight) continue;
        const r=document.createRange(); r.selectNodeContents(node);
        if (Array.from(r.getClientRects()).some(b=>b.left<0 || b.right>innerWidth+1)) outside.push(node.data.trim());
        if (/[\u3400-\u9fff]/.test(node.data)) sample.push(node.data.trim());
      }
      return { sample:[...new Set(sample)], outside:[...new Set(outside)] };
    });
    console.log(selection+' '+label,JSON.stringify(data));
  }
  await page.goto(process.env.PLAYER_URL || assetURL);
  await page.locator('#appLanguageTitle').waitFor();
  await audit('first-language');
  assert.equal(await page.locator('html').getAttribute('lang'), system);
  assert.ok(await page.locator('#guideLayer').isHidden());
  await page.locator('.appLanguageLayer label').filter({ has:page.locator('input[value="'+selection+'"]') }).click();
  await page.locator('.appLanguageLayer button[type=submit]').click();
  await page.locator('#guideDialog').waitFor();
  if (process.env.BILIREC_UI_AUDIT) {
    await audit('guide-1');
    await page.locator('#guideNext').click();
    await audit('guide-2');
    await page.locator('#guideNext').click();
    await audit('guide-3');
  }
  assert.equal(await page.locator('html').getAttribute('lang'), selection);
  await page.locator('#guideSkip').click();
  assert.equal(await page.locator('#openStart').evaluate(node=>getComputedStyle(node).backgroundColor),'rgb(251, 114, 153)');
  assert.equal(await page.locator('#localTab span').evaluate(node=>getComputedStyle(node).backgroundColor),'rgb(251, 114, 153)');
  await audit('local');
  assert.equal(await page.locator('#tabs [role=tab]').count(),3);
  const appName = selection.startsWith('zh') ? 'Bilirec 播放器' : 'Bilirec Player';
  assert.equal(await page.getByRole('heading',{ name:appName, exact:true }).count(),1);
  assert.equal(await page.title(),appName);
  assert.ok(await page.locator('#poster img').evaluate(image => image.complete && image.naturalWidth>0));
  assert.equal(await page.locator('#localActions button:visible').count(),4);
  await page.locator('#xmlExportButton').click();
  assert.deepEqual(await page.evaluate(()=>calls.find(x=>x.action==='xml')),{action:'xml',kind:'',token:'',name:''});
  await page.locator('#openStart').click();
  assert.ok(await page.locator('#fileSheet').isVisible());
  await audit('file picker');
  await page.locator('#videoInput').setInputFiles(sample);
  await page.waitForFunction(()=>document.getElementById('video').readyState>0);
  await page.locator('#eventsInput').setInputFiles({ name:'replay.xml', mimeType:'text/xml',
    buffer:Buffer.from('<i><d p="1,1,25,16777215,0,0,42,0">QA comment</d></i>') });
  await page.locator('#subsInput').setInputFiles({ name:'replay.srt', mimeType:'application/x-subrip',
    buffer:Buffer.from('1\n00:00:00,000 --> 00:00:04,000\nQA caption\n') });
  await page.locator('#fileDone').click();
  await page.locator('#play').click();
  await page.waitForFunction(()=>document.getElementById('video').currentTime>.3);
  await page.locator('#play').click();
  await page.locator('#follow').click();
  await page.getByText('QA comment',{exact:true}).waitFor();
  await page.locator('#historySearchToggle').click();
  await page.locator('#historyQuery').fill('comment');
  await page.locator('#historyQuery').press('Enter');
  assert.equal(await page.locator('mark.searchHit').first().innerText(),'comment');
  await page.locator('.eventRow').first().click();
  assert.ok(await page.locator('#detailSheet').isVisible());
  assert.ok(await page.locator('#detailTools button').count());
  await page.locator('#closeSheet').click();
  await page.locator('#exportButton').click();
  assert.ok(await page.locator('#exportSheet').isVisible());
  await audit('compression');
  await page.locator('#exportSheet button.primary').click();
  await page.waitForFunction(()=>calls.some(x=>x.action==='export'));
  assert.equal(await page.evaluate(()=>calls.find(x=>x.action==='export').payload.events[0].text),'QA comment');
  assert.equal(await page.evaluate(()=>calls.find(x=>x.action==='export').payload.cues[0].text),'QA caption');
  await page.locator('#closeSheet').click();
  await page.locator('#taskButton').click();
  assert.ok(await page.locator('#tasksSheet').isVisible());
  await page.locator('#closeSheet').click();
  await page.locator('#downloadsButton').click();
  assert.ok(await page.locator('#downloadsSheet').isVisible());
  await page.locator('#closeSheet').click();
  await page.locator('#settingsTab').click();
  await page.locator('.aboutLinks').waitFor({ timeout:1500 });
  await audit('settings');
  if(process.env.BILIREC_UI_AUDIT) {
    await page.locator('.translationProfiles').scrollIntoViewIfNeeded();
    await audit('translation settings');
  }
  assert.equal(await page.locator('.aboutLinks button').count(),3);
  assert.equal(await page.locator('.aboutHelp #guideReopen').count(),1);
  assert.ok(await page.locator('[data-open-app-language]').isVisible());
  await page.locator('#onlineTab').click();
  await page.locator('#stationConfig').waitFor();
  await audit('online config');
  assert.equal(await page.locator('#stationAddress').inputValue(),'');
  assert.deepEqual(await page.evaluate(()=>calls.map(x=>x.action).filter(x=>x==='settings'||x==='connect')),['settings']);
  await page.locator('#stationAddress').fill('vtb.bilirec.org');
  await page.locator('#stationSave').click();
  assert.equal(await page.evaluate(()=>calls.find(x=>x.action==='save').args.address),'https://vtb.bilirec.org');
  await page.locator('.station-play-button').waitFor();
  await audit('online results');
  await page.locator('.station-play-button').click();
  await page.waitForFunction(()=>document.getElementById('onlineNow').textContent==='Example video.mp4');
  await page.waitForFunction(()=>document.getElementById('video').currentTime>.3);
  await audit('online playback');
  await page.locator('#exitOnline').click();
  assert.deepEqual(faults,[]);
  await page.close();
}

(async () => {
  const browser = await chromium.launch({ executablePath:process.env.CHROMIUM_PATH,channel:process.env.CHROMIUM_PATH?undefined:'msedge', args:['--disable-background-networking','--disable-component-update'] });
  try {
    await verify(browser, 320, 'zh-CN', 'ja');
    await verify(browser, 320, 'ja', 'en');
    await verify(browser, 320, 'en', 'zh-HK');
    console.log('PASS language before guide, all retained tabs/dialogs, XML bridge, local event import/highlight/detail, and explicit public station entry.');
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode=1; });
