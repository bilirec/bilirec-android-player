const fs = require("node:fs");
const path = require("node:path");
const assert = require("node:assert/strict");
const { pathToFileURL } = require("node:url");
const { chromium } = require("playwright");

const sample = path.join(__dirname, "assets/audio-only.mp4");
const h264 = path.join(__dirname, "assets/clip.mp4");
const cache = "http://127.0.0.1:4123/replay-local/";

const installNativeMock = ({modeAware, language}) => {
  localStorage.setItem("replay.uiLanguage.v1", language);
  localStorage.setItem("replay.firstRunGuide.seen", "1");
  const calls = [], sessions = new Map();
  window.nativeProbe = { calls, state: {} };
  function now(id) {
    return sessions.get(id);
  }
  function emit(id, event, extra = {}) {
    const session = now(id);
    if (!session) return;
    Object.assign(session, extra);
    if (typeof window.replayNativeVideoState === "function") {
      window.replayNativeVideoState(id, JSON.stringify({ ...session, event }));
    }
  }
  window.nativeProbe.emit = emit;
  window.nativeProbe.webPaused = () => Object.getOwnPropertyDescriptor(
    HTMLMediaElement.prototype, "paused").get.call(document.getElementById("video"));
  window.PlayerWindow = {
    getPreference() { return ""; },
    setPreference() {},
    playing() {},
    fullscreen() {},
    applyTheme() {},
    shouldShowFirstRunGuide() { return false; },
    selectLocalVideo(index) { calls.push(["local", index]); },
    selectDownloadedVideo(uri) { calls.push(["download", uri]); return true; },
    prepareFlv(id) {
      calls.push(["flv", id]);
      setTimeout(() => window.replayFlvUpdate(id, 100,
        "http://127.0.0.1:4123/replay-local/" + "a".repeat(36) + ".mp4", ""), 10);
      return true;
    },
    cancelFlv() {},
    nativeVideoOpen(id, url) {
      calls.push(["open", id, url]);
      sessions.set(id, { currentTime: 0, duration: 25.063, videoWidth: 1920,
        videoHeight: 1080, paused: true, seeking: false, readyState: 1,
        ended: false, bufferedEnd: 12, error: 0 });
      window.nativeProbe.state = now(id);
      setTimeout(() => emit(id, "loadedmetadata"), 20);
      return true;
    },
    nativeVideoBox(id, x, y, width, height) {
      calls.push(["box", id, x, y, width, height]);
    },
    nativeVideoPlay(id) {
      calls.push(["play", id]);
      setTimeout(() => {
        emit(id, "loadeddata", { paused: false, readyState: 4, firstFrame: true, rendered: true });
        emit(id, "playing");
      }, 30);
    },
    nativeVideoPause(id) {
      calls.push(["pause", id]);
      setTimeout(() => emit(id, "pause", {paused: true}), 30);
    },
    nativeVideoSeek(id, seconds) {
      calls.push(["seek", id, seconds]);
      const session = now(id);
      if (!session) return;
      session.currentTime = seconds;
      setTimeout(() => emit(id, "seeked", {currentTime: seconds, seeking: false}), 30);
    },
    nativeVideoRate(id, rate) { calls.push(["rate", id, rate]); },
    nativeVideoMuted(id, value) { calls.push(["muted", id, value]); },
    nativeVideoClose(id) { calls.push(["close", id]); }
  };
  if (modeAware) {
    const webPlay = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function () {
      if (window.nativeProbe.abortNextWebPlay && this.id==="video") {
        window.nativeProbe.abortNextWebPlay = false;
        window.nativeProbe.aborted = true;
        return Promise.reject(new DOMException("seek interrupted the first play request", "AbortError"));
      }
      return webPlay.call(this);
    };
    window.PlayerWindow.nativeVideoOpenMode = (id, url, mode, seconds, playing, rate, muted) => {
      calls.push(["mode", id, mode, seconds, playing, rate, muted]);
      window.PlayerWindow.nativeVideoOpen(id, url);
      const session = now(id);
      Object.assign(session, {decoder:mode === "software" ? "software" : "system",
        currentTime:seconds, paused:!playing, playbackRate:rate, muted});
      setTimeout(() => {
        emit(id, "loadeddata", {readyState:4, firstFrame:true});
        if (playing) emit(id, "playing", {playing:true});
      }, 40);
    };
  }
};

async function openPage(browser, source, {modeAware = false, language = "zh-CN"} = {}) {
  const page = await browser.newPage({ viewport: {width: 390, height: 800} });
  const crashes = [];
  page.on("pageerror", error => { crashes.push(error); });
  await page.addInitScript(installNativeMock, {modeAware, language});
  await page.route(cache + "**", route => {
    const data = fs.readFileSync(route.request().url().endsWith("control.mp4") ? h264 : sample);
    const range = /^bytes=(\d+)-(\d*)$/.exec(route.request().headers().range || "");
    const headers = {"content-type": "video/mp4", "accept-ranges": "bytes"};
    if (!range) return route.fulfill({status: 200, headers, body: data});
    const from = Number(range[1]);
    const to = range[2] ? Math.min(Number(range[2]), data.length - 1) : data.length - 1;
    headers["content-range"] = `bytes ${from}-${to}/${data.length}`;
    return route.fulfill({status: 206, headers, body: data.subarray(from, to + 1)});
  });
  await page.goto(pathToFileURL(path.join(source, "index.html")).href);
  await page.waitForFunction(() => typeof window.replayOpenDownloaded === "function");
  return {page, crashes};
}

function openDownload(page, name, start, time) {
  return page.evaluate(({url, name, start, time}) => window.replayOpenDownloaded({
    url, uri: "content://test/" + name, time, start, title: name
  }), {url: cache + name, name, start, time});
}

const click = (page, id) => page.evaluate(id => document.getElementById(id).click(), id);
const calls = page => page.evaluate(() => window.nativeProbe.calls);
const bridgeStarted = page => page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "open"),
  null, {timeout: 12500});
const waitForReady = page => page.waitForFunction(() => !document.getElementById("play").disabled);

async function verify(browser, source, flv = false) {
  const {page, crashes} = await openPage(browser, source);
  try {
    const initial = flv ? "audio.flv" : "audio.mp4";
    assert.equal(await openDownload(page, initial, true, 6), true);
    await bridgeStarted(page);
    await page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "play"));
    await page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "seek" && call[2] >= 6));
    const start = (await calls(page)).find(call => call[0] === "open");
    const id = start[1];
    assert.equal(start[2], cache + (flv ? "a".repeat(36) + ".mp4" : "audio.mp4"));
    if (flv) assert.ok((await calls(page)).some(call => call[0] === "flv"));
    const seek = (await calls(page)).find(call => call[0] === "seek" && call[2] >= 6)[2];
    assert.ok(seek <= 13, `fallback jumped forward unexpectedly: ${seek}`);
    assert.equal(await page.evaluate(() => window.nativeProbe.webPaused()), true, "WebView audio is still playing");
    await page.waitForFunction(() => document.body.classList.contains("nativeVideoSurface"));
    const resumeAt=await page.evaluate(id => {
      const video=document.getElementById("video");
      const time=video.currentTime;
      window.nativeProbe.emit(id,"waiting",{decoder:"software",firstFrame:false,playing:false,
        paused:false,seeking:false,readyState:2,currentTime:time});
      return time;
    },id);
    await page.waitForFunction(() => !document.body.classList.contains("nativeVideoSurface"));
    await page.waitForFunction(() => document.body.innerText.includes("正在启用软件解码"));
    await page.evaluate(({id,resumeAt}) => {
      window.nativeProbe.emit(id,"loadeddata",{firstFrame:true,paused:false,readyState:4,currentTime:resumeAt});
      window.nativeProbe.emit(id,"playing",{playing:true});
    },{id,resumeAt});
    await page.waitForFunction(() => document.body.classList.contains("nativeVideoSurface"));
    assert.ok(await page.evaluate(resumeAt => Math.abs(document.getElementById("video").currentTime-resumeAt)<0.5,resumeAt));

    await page.waitForFunction(id => window.nativeProbe.calls.some(call =>
      call[0] === "box" && call[1] === id && call[4] > 100 && call[5] > 100), id);
    await click(page, "play");
    await page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "pause"));
    await click(page, "ahead5");
    await page.waitForFunction(seek => window.nativeProbe.calls.some(call => call[0] === "seek" && call[2] >= seek + 4.5), seek);
    await page.evaluate(() => document.querySelector('#speedSheet [data-rate="1.5"]').click());
    await page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "rate" && call[2] === 1.5));
    await click(page, "play");
    await page.waitForFunction(() => window.nativeProbe.calls.filter(call => call[0] === "play").length >= 2);
    assert.equal(await openDownload(page, "control.mp4", true, 0), true);
    await page.waitForFunction(id => window.nativeProbe.calls.some(call => call[0] === "close" && call[1] === id), id);
    await page.evaluate(id => window.nativeProbe.emit(id, "timeupdate", {currentTime: 24}), id);
    await page.waitForFunction(() => {
      const video = document.getElementById("video");
      return video.currentTime > 0.3 && video.currentTime < 4 && video.videoWidth === 192;
    }, null, {timeout: 6000});
    assert.equal((await calls(page)).filter(call => call[0] === "open").length, 1,
      "the normal H.264 video was incorrectly diverted to the native renderer");
    assert.equal(await page.evaluate(() => document.body.classList.contains("nativeVideoSurface")), false);
    assert.deepEqual(crashes, []);
    console.log("PASS " + initial + " AUDIO-ONLY → NATIVE, time continuity, mute HTML, pause, seek, rate, stale token, AVC", source);
  } finally {
    console.log("mock calls", JSON.stringify(await calls(page).catch(() => [])));
    const state = await page.evaluate(() => {
      const video = document.getElementById("video");
      return {src: video.currentSrc, time: video.currentTime, paused: video.paused,
        duration: video.duration, width: video.videoWidth, error: video.error && video.error.code,
        message: document.getElementById("videoError").textContent,
        className: document.body.className, snack: document.getElementById("snack").textContent};
    }).catch(() => ({}));
    console.log("web state", JSON.stringify(state));
    await page.close();
  }
}

async function verifyOnlineError(browser, source) {
  const {page, crashes} = await openPage(browser, source);
  try {
    await click(page, "onlineTab");
    assert.equal(await page.evaluate(cache => window.replayOpenOnline({
      url: cache + "control.mp4", title: "Encoded sample", start: false,
    }), cache), true);
    await waitForReady(page);
    await page.evaluate(() => {
      const video = document.getElementById("video");
      const property = Object.getOwnPropertyDescriptor(video, "error");
      Object.defineProperty(video, "error", {configurable: true, get: () => ({code: 4})});
      video.dispatchEvent(new Event("error"));
      if (property) Object.defineProperty(video, "error", property);
      else delete video.error;
    });
    await bridgeStarted(page);
    await page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "open" && /control\.mp4$/.test(call[2])));

    await page.evaluate(() => {
      const open=window.nativeProbe.calls.find(entry=>entry[0]==="open");
      window.nativeProbe.emit(open[1],"error",{decoder:"software",error:3,paused:true,firstFrame:false});
    });
    await page.waitForFunction(() => document.body.innerText.includes("软件解码无法显示这段录像的画面。"));
    await click(page, "exitOnline");
    await page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "close"));
    assert.deepEqual(crashes, []);
    console.log("PASS ONLINE decode error → NATIVE and exit closes renderer", source);
  } finally {
    console.log("mock calls", JSON.stringify(await calls(page).catch(() => [])));
    await page.close();
  }
}


async function verifyOpening(browser, source, offset) {
  const {page, crashes} = await openPage(browser, source);
  try {
    assert.equal(await openDownload(page, "audio.mp4", true, offset), true);
    await bridgeStarted(page);
    await page.waitForFunction(() => window.nativeProbe.calls.some(call => call[0] === "play"));
    const positions=(await calls(page)).filter(call=>call[0]==="seek").map(call=>call[2]);
    if (offset===0) assert.deepEqual(positions, [], "black opening should restart at zero");
    else assert.ok(positions.some(time=>time>=offset), "an explicit early seek must retain its position");
    assert.deepEqual(crashes, []);
    console.log("PASS blank startup from " + offset + "s " + source);
  } finally {
    await page.close();
  }
}
async function verifyModeSelection(browser, source) {
  const {page, crashes} = await openPage(browser, source, {modeAware:true});
  const select = async mode => {
    await click(page, "presentationButton");
    await page.locator("#decoderMode").selectOption(mode, {force:true});
  };
  const stateOf = page => page.locator("#decoderState").textContent();
  try {
    assert.equal(await openDownload(page, "control.mp4", false, 0), true);
    await waitForReady(page);
    await page.waitForFunction(() => document.getElementById("video").readyState >= 2);
    assert.equal(await page.locator("#decoderMode").inputValue(), "auto");
    await page.evaluate(() => {
      const v=document.getElementById("video"); v.pause(); v.currentTime=2.25;
    });
    await page.waitForFunction(() => !document.getElementById("video").seeking);
    for (const mode of ["system","software"]) {
      await select(mode);
      await page.waitForFunction(mode => {
        const v=document.getElementById("video");
        return nativeProbe.state.decoder===mode && document.body.classList.contains("nativeVideoSurface") &&
          v.paused && Math.abs(v.currentTime-2.25)<0.05;
      }, mode);
      const call=(await calls(page)).filter(c=>c[0]==="mode").at(-1);
      assert.equal(call[2],mode);
      assert.ok(Math.abs(call[3]-2.25)<0.05);
      assert.equal(call[4],false);
      assert.match(await stateOf(page),mode==="system" ? /系统/ : /软件/);
    }
    await page.evaluate(() => document.getElementById("video").play());
    await page.waitForFunction(() => !document.getElementById("video").paused);
    await select("system");
    await page.waitForFunction(() => nativeProbe.state.decoder==="system" && nativeProbe.state.firstFrame &&
      !document.getElementById("video").paused);
    const running=(await calls(page)).filter(c=>c[0]==="mode").at(-1);
    assert.equal(running[4],true,"switching from an active player should start the selected decoder");
    assert.ok(running[3]>=2.20 && running[3]<4,"switching the running renderer lost its playhead");
    await select("webview");
    await page.waitForFunction(() => {
      const v=document.getElementById("video");
      return !document.body.classList.contains("nativeVideoSurface") && !v.paused &&
        v.currentTime>=2.20 && v.videoWidth>0;
    });
    assert.match(await stateOf(page),/WebView/);
    await page.evaluate(() => document.getElementById("video").pause());
    const oldCount=(await calls(page)).filter(c=>c[0]==="open").length;
    await page.evaluate(() => {
      const v=document.getElementById("video");
      Object.defineProperty(v,"error",{configurable:true,get:()=>({code:4})});
      v.dispatchEvent(new Event("error")); delete v.error;
    });
    assert.equal((await calls(page)).filter(c=>c[0]==="open").length,oldCount,
      "forced WebView must not silently open a native decoder");
    await select("software");
    await page.waitForFunction(() => document.body.classList.contains("nativeVideoSurface"));
    await page.reload();
    await page.waitForFunction(() => typeof replayOpenDownloaded === "function");
    await openDownload(page, "control.mp4", false, 0);
    await page.waitForFunction(() => nativeProbe.state.decoder==="software" && nativeProbe.state.firstFrame);
    assert.equal(await page.locator("#decoderMode").inputValue(),"software");
    await select("auto");
    await page.waitForFunction(() => !document.body.classList.contains("nativeVideoSurface") &&
      document.getElementById("video").videoWidth>0);
    assert.deepEqual(crashes,[]);
    console.log("PASS decoder mode: four choices, playback continuity, explicit failure, persistence",source);
  } finally {
    await page.close();
  }
}

async function verifyModeLanguages(browser, source) {
  if (!fs.existsSync(path.join(source, "i18n-catalog.js"))) return;
  const texts=[];
  for (const language of ["zh-CN","zh-HK","en","ja"]) {
    const {page}=await openPage(browser,source,{modeAware:true,language});
    try {
      await click(page,"presentationButton");
      await page.waitForFunction(language=>document.documentElement.lang===language,language);
      const options=await page.locator("#decoderMode option").allTextContents();
      assert.equal(options.length,4);
      assert.ok(options.every(t=>t.trim()));
      texts.push(options.join(" / "));
    } finally {await page.close();}
  }
  assert.equal(new Set(texts).size,4,"All four locales should have localized decoder labels");
  console.log("PASS decoder labels",texts.join(" | "));
}

async function verifyOnlineModeResume(browser, source) {
  const {page,crashes}=await openPage(browser,source,{modeAware:true});
  const choose=async mode => {
    await click(page,"presentationButton");
    await page.locator("#decoderMode").selectOption(mode,{force:true});
  };
  try {
    await click(page,"onlineTab");
    assert.equal(await page.evaluate(url=>replayOpenOnline({
      url,title:"Online H.264 sample",start:false
    }),cache+"control.mp4"),true);
    await waitForReady(page);
    await choose("software");
    await page.waitForFunction(()=>nativeProbe.state.decoder==="software" && nativeProbe.state.firstFrame);
    await page.evaluate(()=>{
      const video=document.getElementById("video"); video.currentTime=2.0;
    });
    await page.waitForFunction(()=>Math.abs(document.getElementById("video").currentTime-2)<.05);
    await click(page,"play");
    await page.waitForFunction(()=>!document.getElementById("video").paused);
    await page.evaluate(()=>{nativeProbe.abortNextWebPlay=true;});
    await choose("webview");
    await page.waitForFunction(()=>{
      const video=document.getElementById("video");
      return nativeProbe.aborted && !video.paused && video.playbackRate===1 &&
        video.currentTime>3.3 && !video.seeking && !video.ended;
    },null,{timeout:8000});

    await choose("software");
    await page.waitForFunction(()=>nativeProbe.state.decoder==="software" && nativeProbe.state.firstFrame &&
      !document.getElementById("video").paused);
    // Hold the element's metadata load, so Pause happens during the switch itself.
    await page.evaluate(()=>{
      const video=document.getElementById("video");
      const load=video.load.bind(video);
      video.load=()=>{};
      window.releaseDecoderTestLoad=()=>{
        video.load=load;
        load();
      };
      const selector=document.getElementById("decoderMode");
      selector.value="webview";selector.dispatchEvent(new Event("change",{bubbles:true}));
      document.getElementById("play").click();
      releaseDecoderTestLoad();
    });
    await page.waitForFunction(()=>document.getElementById("video").readyState>=2);
    await page.waitForTimeout(950);
    assert.equal(await page.evaluate(()=>document.getElementById("video").paused),true,
      "a stale handoff must not resume playback after the user pressed Pause");
    assert.deepEqual(crashes,[]);
    console.log("PASS online decoder handoff: interrupted first play recovered at 1x and user pause wins",source);
  } finally {await page.close();}
}

(async () => {
  const sources = process.argv.slice(2);
  assert.ok(sources.length, "Pass one or more Android assets directories");
  const browser = await chromium.launch({
    channel: "msedge", headless: true, args: ["--disable-background-networking", "--disable-component-update"]
  });
  try {
    for (const source of sources) {
      await verify(browser, path.resolve(source));
      await verify(browser, path.resolve(source), true);
      await verifyOnlineError(browser, path.resolve(source));
      await verifyOpening(browser, path.resolve(source), 0);
      await verifyOpening(browser, path.resolve(source), 1);
      await verifyModeSelection(browser, path.resolve(source));
      await verifyOnlineModeResume(browser, path.resolve(source));
      await verifyModeLanguages(browser, path.resolve(source));
    }
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
