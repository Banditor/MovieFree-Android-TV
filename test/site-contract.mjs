import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm } from 'node:fs/promises';
import { createServer } from 'node:http';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const project = fileURLToPath(new URL('../', import.meta.url));
const sourceFiles = ['site-navigation.js', 'subtitle-text.js', 'site-player.js'];
const scripts = await Promise.all(sourceFiles.map(file =>
  readFile(join(project, 'app', 'src', 'main', 'assets', file), 'utf8')));
const chromePaths = [
  process.env.CINEJOY_CHROME,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/chromium',
].filter(Boolean);
const executable = chromePaths.find(existsSync);
assert.ok(executable, 'Set CINEJOY_CHROME to a Chrome or Chromium executable.');

const server = createServer((request, response) => {
  const playback = ['/watch/', '/movie/', '/media/'].some(prefix => request.url.startsWith(prefix));
  response.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'});
  if (request.url.startsWith('/tv/')) return response.end('<title>Watch Demo – 7Movies</title>' +
    '<iframe src="' + frameOrigin + '/embed2/play#type=tv&id=21&season=1&episode=2"></iframe>');
  response.end(playback ? episode : catalog);
});
server.listen(0, '127.0.0.1');
await once(server, 'listening');
const base = 'http://127.0.0.1:' + server.address().port;
const frameServer = createServer((request, response) => {
  response.writeHead(200, {'Content-Type':'text/html; charset=utf-8'});
  response.end(`<!doctype html><div id="player">
    <video id="video"></video><button id="playBtn">Play</button>
    <div id="subtitleLangList"><button data-sub="en">English</button>
    <button data-sub="he">Hebrew A</button><button data-sub="he-2">Hebrew B</button></div>
    <div id="settingsPanel"><button data-quality="auto">Auto</button><button data-quality="1">4K</button></div>
    <div id="serverPanel"><button data-provider="a">Test</button></div>
    <button id="introSkip" class="show" onclick="this.classList.remove('show')">Skip</button>
    <button id="nextEpBtn" onclick="video.currentTime=90">Next</button>
    </div><script>
    const video = document.querySelector('video');
    Object.defineProperties(video, {readyState:{value:4},duration:{value:100},currentTime:{value:12,writable:true},
      videoHeight:{value:1080},videoWidth:{value:1920},paused:{value:false,writable:true}});
    video.pause = () => video.paused = true;
    video.play = () => video.paused = false;
    for (const button of document.querySelectorAll('button[data-sub],button[data-quality]')) {
      button.onclick = () => {
        button.parentElement.querySelector('.active')?.classList.remove('active');
        button.classList.add('active');
      };
    }
    </script><script>(()=>{${frameCode}})()</script>`);
});
frameServer.listen(0, '127.0.0.1');
await once(frameServer, 'listening');
const frameOrigin = 'http://127.0.0.1:' + frameServer.address().port;
const asset = name => readFile(join(project,'app','src','main','assets', name),'utf8');
const frameCode = scripts.slice(0,2).join('\n') + '\n' + (await asset('seven-player.js')).replace('https://7movies.mn', base);
const catalogCode = (await asset('seven-catalog.js')).replace('https://embed.vidrift.net', frameOrigin);
const testDir = join(project, 'build', 'browser-tests');
await mkdir(testDir, {recursive: true});
const profile = await mkdtemp(join(testDir, 'chrome-'));
const chrome = spawn(executable, [
  '--headless', '--remote-debugging-pipe', '--no-first-run', '--no-default-browser-check',
  '--disable-background-networking', '--disable-component-update', '--incognito',
  '--autoplay-policy=no-user-gesture-required', '--user-data-dir=' + profile, 'about:blank',
], {stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe']});

let pending = Buffer.alloc(0);
let id = 0;
const waiting = new Map();
chrome.stdio[4].on('data', chunk => {
  pending = Buffer.concat([pending, chunk]);
  for (let end; (end = pending.indexOf(0)) >= 0;) {
    const message = JSON.parse(pending.subarray(0, end).toString());
    pending = pending.subarray(end + 1);
    const waiter = waiting.get(message.id);
    if (!waiter) continue;
    waiting.delete(message.id);
    clearTimeout(waiter.timeout);
    if (message.error) waiter.reject(new Error(JSON.stringify(message.error)));
    else waiter.resolve(message.result);
  }
});
const cdp = (method, params = {}, sessionId) => new Promise((resolve, reject) => {
  const seq = ++id;
  const timeout = setTimeout(() => {
    waiting.delete(seq);
    reject(new Error('Chrome timed out on ' + method));
  }, 15_000);
  waiting.set(seq, {resolve, reject, timeout});
  chrome.stdio[3].write(JSON.stringify({id: seq, method, params, sessionId}) + '\0');
});

const catalog = '<!doctype html><title>Cinejoy fixture</title>' +
  '<style>button,a,input{display:inline-block;margin:14px;width:120px;height:60px}</style>' +
  '<nav><a id="movies" href="#films">Movies</a><a id="search" href="#search">Search</a></nav>' +
  '<section><a id="title-a" href="/series/8">Show A</a><a id="title-b" href="/series/9">Show B</a></section>' +
  '<section><input id="query" placeholder="Search the catalog"></section>';

const episode = '<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><title>Series Fixture - Cinejoy</title>' +
  '<style>.player-root{position:relative}video{width:640px;height:360px}button{height:38px;min-width:40px}' +
  '[data-moviefree-touch] video{width:100%}[data-moviefree-touch] #controls{position:relative}' +
  '[data-moviefree-fullscreen] #controls{position:absolute;inset:auto 0 0;z-index:2}' +
  '[data-moviefree-touch] #menus{position:absolute;top:0;z-index:3}</style>' +
  '<div class="player-root"><video></video><button aria-label="View details for Series Fixture">Series Fixture</button>' +
  '<div id="controls"><button id="cc" aria-label="Subtitles">CC</button><button id="settings" aria-label="Settings">Settings</button></div>' +
  '<a href="/watch/tv/9/1/3" id="next-link">Episode 3</a><div id="menus"></div></div>' +
  '<script>(' + String(function fixture() {
    const video = document.querySelector('video');
    const menus = document.getElementById('menus');
    const custom = !location.search.includes('tracks');
    const offers4k = location.search.includes('4k');
    const compact = new URLSearchParams(location.search).has('compact');
    window.mock = {at: 34, playing: true, height: 720, track: '', level: 'Auto', next: 0, quietPaint: false, opened: 0, server: 'Light'};
    for (const [property, logic] of Object.entries({
      currentTime: {get: () => mock.at, set: value => { mock.at = value; video.dispatchEvent(new Event('seeked')); }},
      duration: {get: () => 100},
      readyState: {get: () => 4},
      paused: {get: () => !mock.playing},
      ended: {get: () => mock.at >= 100},
      seekable: {get: () => ({length: 1, start: () => 0, end: () => 100})},
      videoWidth: {get: () => mock.height === 2160 ? 3840 : mock.height === 720 ? 1280 : 1920},
      videoHeight: {get: () => mock.height},
    })) Object.defineProperty(video, property, {...logic, configurable: true});
    video.pause = () => { mock.playing = false; video.dispatchEvent(new Event('pause')); };
    video.play = async () => { mock.playing = true; video.dispatchEvent(new Event('playing')); };
    if (!custom) {
      document.getElementById('cc').remove();
      const includeHebrew = !location.search.includes('no-hebrew');
      if (includeHebrew) video.addTextTrack('subtitles', 'Hebrew A', 'he');
      video.addTextTrack('subtitles', 'English', 'en');
      if (includeHebrew) video.addTextTrack('subtitles', 'Hebrew B', 'iw');
    }
    const close = () => { menus.replaceChildren(); };
    const panel = () => {
      mock.opened++;
      close();
      const menu = document.createElement('div');
      menu.setAttribute('role', 'menu');
      menus.append(menu);
      requestAnimationFrame(() => {
        mock.quietPaint = mock.quietPaint || getComputedStyle(menu).opacity === '0';
      });
      return menu;
    };
    function option(parent, label, run, attributes = {}) {
      const button = document.createElement('button');
      button.textContent = label;
      for (const [key, value] of Object.entries(attributes)) button.setAttribute(key, value);
      button.onclick = run;
      parent.append(button);
      return button;
    }
    let captionOpen = false;
    function captions() {
      captionOpen = !captionOpen;
      if (!captionOpen) return close();
      const menu = panel();
      option(menu, 'Off', () => { mock.track = 'off'; captionOpen = false; close(); });
      option(menu, 'English 1', () => {});
      option(menu, 'Hebrew 3', () => {
        const list = panel();
        option(list, 'Back', captions);
        for (const name of ['Subtitle A.srt', 'Subtitle B.srt', 'Subtitle C.srt']) {
          const row = option(list, name, () => {
            mock.track = name;
            captionOpen = false;
            setTimeout(() => { if (!captionOpen) close(); }, 240);
          }, {
            class: 'menu-link selectable-link', 'aria-checked': String(mock.track === name),
          });
          const vote = document.createElement('span');
          vote.setAttribute('role', 'button');
          vote.setAttribute('aria-label', 'Rate this subtitle');
          vote.textContent = ' 1';
          row.append(vote);
          if (name === 'Subtitle B.srt') row.disabled = true;
        }
      }, {'aria-selected': String(mock.track.endsWith('.srt'))});
    }
    if (custom && compact) document.getElementById('cc').remove();
    else if (custom) document.getElementById('cc').onclick = captions;
    document.getElementById('settings').onclick = () => {
      if (menus.children.length) return close();
      const menu = panel();
      option(menu, 'Quality ' + mock.level, () => {
        const list = panel();
        for (const level of ['Auto', ...(offers4k ? ['4K UHD'] : []), '1080p', '720p']) {
          option(list, level, () => {
            mock.level = level;
            close();
            setTimeout(() => {
              mock.height = level === '4K UHD' ? 2160 : level === '1080p' ? 1080 : 720;
              video.dispatchEvent(new Event('resize'));
            }, 130);
          }, {'aria-checked': String(mock.level === level)});
        }
      }, {'aria-label': 'Quality'});
      if (compact) option(menu, 'Subtitles Off', captions);
    };
    option(document.getElementById('controls'), 'Servers', () => {
      if (menus.children.length) return close();
      const menu = panel();
      for (const name of ['Light', 'Nebula']) {
        option(menu, name, () => { mock.server = name; close(); }, {'aria-checked': String(mock.server === name)});
      }
    }, {'aria-label': 'Servers'});
    option(document.getElementById('controls'), 'Fullscreen', () => { mock.fullscreen = true; },
      {'aria-label': 'Fullscreen', 'id': 'site-fullscreen'});
    document.getElementById('next-link').onclick = event => { event.preventDefault(); mock.next++; };
    if (location.search.includes('episode-menu')) {
      document.getElementById('next-link').remove();
      let selectedSeason = 1;
      const episodeButton = option(document.getElementById('controls'), 'Episodes', () => {
        if (menus.children.length) return close();
        const showSeason = season => {
          selectedSeason = season;
          const menu = panel();
          menu.setAttribute('role', 'dialog');
          menu.setAttribute('aria-label', 'Episodes and Seasons');
          option(menu, 'Season ' + season, () => {
            const seasons = panel();
            option(seasons, 'S1 Season 1', () => showSeason(1));
            option(seasons, 'S2 Season 2', () => showSeason(2));
          }, {'aria-label': 'Change season'});
          const length = season === 1 ? 3 : 2;
          for (let episode = 1; episode <= length; episode++) {
            const card = document.createElement('div');
            card.textContent = 'S' + season + 'E' + episode + ' Example title';
            card.setAttribute('role', 'button');
            card.setAttribute('aria-label', 'Play example episode');
            card.onclick = () => {
              mock.next = season * 10 + episode;
              close();
            };
            menu.append(card);
          }
        };
        showSeason(selectedSeason);
      }, {'aria-label': 'Episodes'});
      episodeButton.id = 'episodes';
    }
    window.promptNext = () => {
      const prompt = document.createElement('div');
      prompt.setAttribute('data-next-episode-overlay', '');
      prompt.setAttribute('role', 'dialog');
      document.body.append(prompt);
      option(prompt, 'Next Episode', () => { mock.next++; prompt.remove(); });
      option(prompt, 'Cancel', () => prompt.remove());
    };
    window.promptInlineNext = () => {
      const prompt = document.createElement('div');
      prompt.className = 'absolute pointer-events-none';
      document.querySelector('.player-root').append(prompt);
      const button = option(prompt, 'Next Episode', () => {
        mock.next++;
        prompt.remove();
      }, {class: 'pointer-events-auto'});
      const countdown = document.createElement('div');
      countdown.className = 'animate-fill-progress';
      button.prepend(countdown);
    };
    window.promptIntro = () => {
      const prompt = document.createElement('div');
      document.querySelector('.player-root').append(prompt);
      option(prompt, 'Skip Intro', () => {
        video.currentTime = 78;
        prompt.remove();
      });
    };
  }) + ')();</script>';

try {
  const {targetId} = await cdp('Target.createTarget', {url: 'about:blank'});
  const {sessionId} = await cdp('Target.attachToTarget', {targetId, flatten: true});
  const call = (method, params) => cdp(method, params, sessionId);
  const evaluate = async (expression, awaitPromise = false) => {
    const result = await call('Runtime.evaluate', {expression, returnByValue: true, awaitPromise});
    if (result.exceptionDetails) throw Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
    return result.result.value;
  };
  const waitFor = async expression => {
    for (let n = 0; n < 80; n++) {
      const result = await evaluate(expression);
      if (result) return result;
      await delay(75);
    }
    throw Error('Condition timed out: ' + expression);
  };
  const boot = String(function fixtureBridge() {
    window.tvEvents = [];
    const listener = {postMessage: raw => window.tvEvents.push(JSON.parse(raw))};
    window.CinejoyTvHost = listener;
    let index = 0;
    window.issue = (command, values = {}) => {
      const ready = window.tvEvents.findLast(item => item.type === 'ready');
      const state = window.tvEvents.findLast(item => item.type === 'watch' && item.page === location.href);
      const request = ++index;
      void listener.onmessage({data: JSON.stringify({
        document: ready.document, page: location.href, player: state?.player, request, command, ...values,
      })});
      if (command === 'resume' || command === 'nativeClock') return request;
      return new Promise((resolve, reject) => {
        let attempts = 0;
        const timer = setInterval(() => {
          const result = window.tvEvents.find(item => item.type === 'result' && item.request === request);
          if (result) {
            clearInterval(timer);
            resolve(result);
          } else if (++attempts >= 140) {
            clearInterval(timer);
            reject(Error('No reply: ' + command));
          }
        }, 22);
      });
    };
  });
  await call('Page.enable');
  await call('Page.addScriptToEvaluateOnNewDocument', {source: 'if(top===window){(' + boot + ')(); (() => {\n' +
    'const movieFreeTouchPlayback = new URLSearchParams(location.search).has("mobile");\n' +
    'if(location.pathname.startsWith("/tv/")){\n' + catalogCode + '\nreturn;}\n' +
    scripts.join('\n').replace('location.hostname.replace(', '(location.pathname.startsWith("/movie/") ? "flystream.net" : ' +
      'location.pathname.startsWith("/media/") ? "catflix.mov" : location.hostname).replace(') + '\n})();}'});
  const go = async path => {
    await call('Page.navigate', {url: base + path});
    await waitFor('window.tvEvents?.some(event => event.type === "ready" && event.page === ' +
      JSON.stringify(base + path) + ')');
  };
  const issue = (command, values = {}) => evaluate('issue(' + JSON.stringify(command) + ',' + JSON.stringify(values) + ')', true);
  const watch = () => evaluate('tvEvents.findLast(item => item.type === "watch")');

  await go('/');
  const focused = () => evaluate('document.querySelector("[data-cinejoy-tv-focus]")?.id');
  assert.equal(await focused(), undefined);
  await issue('focus');
  assert.equal(await focused(), 'movies');
  await issue('move', {direction: 'right'});
  assert.equal(await focused(), 'search');
  await issue('move', {direction: 'down'});
  assert.equal(await focused(), 'title-b');
  await issue('move', {direction: 'left'});
  assert.equal(await focused(), 'title-a');
  await issue('move', {direction: 'down'});
  assert.equal(await focused(), 'query');
  assert.equal((await issue('activate')).editing, true);
  assert.equal((await issue('back')).handled, true);
  await issue('move', {direction: 'up'});
  assert.equal(await focused(), 'title-a');
  await evaluate('void issue("activate")');
  await waitFor('location.pathname === "/series/8" && window.tvEvents?.length');
  await evaluate('history.back()');
  await waitFor('location.pathname === "/" && window.tvEvents?.findLast(event => event.type === "ready")?.page === location.href');
  await issue('focus');
  assert.equal(await focused(), 'title-a');
  console.log('PASS: optional focus commands, search, and no automatic focus in the catalogue');

  await go('/watch/tv/9/1/2');
  await waitFor('tvEvents.some(event => event.type === "watch")');
  assert.equal((await watch()).nextAvailable, true);
  await delay(1550);
  assert.equal(await evaluate('mock.opened'), 0);
  assert.equal(await evaluate('mock.track'), '');
  assert.equal((await issue('caption', {mode: 'auto'})).index, 0);
  assert.equal(await evaluate('mock.track'), 'Subtitle A.srt');
  const picked = await issue('caption', {mode: 'previous'});
  assert.equal(picked.index, 1);
  assert.equal(await evaluate('tvEvents.findLast(event => event.type === "captionSelected").key'), picked.key);
  assert.equal(await evaluate('mock.track'), 'Subtitle C.srt');
  await go('/watch/tv/9/1/2?resume');
  await waitFor('tvEvents.some(event => event.type === "watch")');
  assert.equal((await issue('caption', {mode: 'auto', preferred: picked.key})).key, picked.key);
  assert.equal(await evaluate('mock.track'), 'Subtitle C.srt');
  const vtt = 'WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nשלום עולם, זאת בדיקה בעברית.\n';
  const latin = vtt.replace(/[א-ת]/g, char => String.fromCharCode(char.charCodeAt(0) - 0x04f0));
  const loadVtt = text => `new Response(${text}, {headers: {'Content-Type': 'text/vtt'}}).text()`;
  assert.equal(await evaluate(loadVtt(JSON.stringify(latin)), true), vtt);
  assert.equal(await evaluate(loadVtt(`Uint8Array.from(${JSON.stringify(latin)}, c => c.charCodeAt(0))`), true), vtt);
  assert.equal(await evaluate(loadVtt(JSON.stringify(vtt)), true), vtt);
  const foreign = 'WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nLe café était déjà fermé.\n';
  assert.equal(await evaluate(loadVtt(JSON.stringify(foreign)), true), foreign);
  assert.equal((await issue('caption', {mode: 'next'})).index, 0);
  assert.equal((await issue('caption', {mode: 'previous'})).index, 1);
  assert.equal((await issue('caption', {mode: 'previous'})).count, 2);
  assert.equal(await evaluate('mock.quietPaint'), true);
  assert.equal(await evaluate('document.querySelector("#menus").children.length'), 0);
  assert.equal(await evaluate('document.querySelectorAll("[data-cinejoy-tv-quiet]").length'), 0);
  assert.equal((await watch()).captionsOn, true);
  const brokenCue = 'כתובית מהאתר'.replace(/[א-ת]/g, char => String.fromCharCode(char.charCodeAt(0) - 0x04f0));
  await evaluate(`(() => {
    const track = document.querySelector('video').addTextTrack('subtitles', mock.track, 'he');
    track.mode = 'hidden';
    for (const start of [8, 16, 24, 32, 44]) track.addCue(new VTTCue(start, start + 4, ${JSON.stringify(brokenCue)}));
    const siteCaption = document.createElement('div');
    siteCaption.className = 'lp-subtitle';
    siteCaption.textContent = ${JSON.stringify(brokenCue)};
    document.querySelector('.player-root').append(siteCaption);
  })()`);
  await waitFor('document.querySelector(".lp-subtitle").textContent === "כתובית מהאתר"');
  assert.equal((await issue('nativeStart', {seconds: 46, paused: true})).ok, true);
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.nativeCaption === "כתובית מהאתר"');
  assert.equal((await issue('nativeStop', {seconds: 34, paused: false})).ok, true);
  await evaluate(`(() => {
    document.querySelector('.lp-subtitle').remove();
    document.getElementById('cc').click();
    [...document.querySelectorAll('#menus button')].find(button => button.textContent === 'Off').click();
  })()`);
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.captionsOn === false');
  console.log('PASS: first Hebrew subtitle, saved file restore, hidden menus, and legacy Hebrew encodings');

  const qualities = await issue('qualities');
  assert.deepEqual(qualities.levels, ['Auto', '1080p', '720p']);
  assert.equal(qualities.selected, 'Auto');
  assert.equal((await watch()).height, 720);
  assert.equal((await issue('quality', {level: '1080p'})).ok, true);
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.height === 1080');
  assert.equal((await issue('quality', {level: '2160p'})).ok, false);
  assert.equal((await issue('seek', {seconds: 44})).ok, true);
  assert.equal((await watch()).position, 44);
  await issue('toggle');
  assert.equal((await watch()).paused, true);
  await issue('seek', {seconds: 29});
  assert.equal((await watch()).paused, true);
  assert.equal((await watch()).position, 29);
  const resumeId = await issue('resume', {seconds: 56});
  await waitFor('tvEvents.some(event => event.type === "result" && event.request === ' + resumeId + ' && event.ok)');
  assert.equal(await evaluate('tvEvents.filter(event => event.type === "result" && event.request === ' + resumeId + ').length'), 1);
  assert.equal((await watch()).position, 56);
  assert.equal((await watch()).paused, false);
  for (const [action, paused] of [['pause', true], ['pause', true], ['play', false], ['play', false]]) {
    assert.equal((await issue(action)).ok, true);
    assert.equal((await watch()).paused, paused);
  }
  await evaluate(`(() => {
    document.querySelector('[aria-label^="View details"]')?.remove();
    document.title = 'Fixture Episode - Cinejoy';
    document.head.insertAdjacentHTML('beforeend', '<meta property="og:title" content="Cinejoy">');
    document.querySelector('.player-root').insertAdjacentHTML('beforeend',
      '<div id="pause-info" class="absolute inset-0 pointer-events-none" style="background:linear-gradient(90deg, black, transparent)"><h2>Fixture Episode</h2><p>Synopsis</p></div>');
  })()`);
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.title === "Fixture Episode"');
  assert.equal(await evaluate('getComputedStyle(document.getElementById("pause-info")).display'), 'none');
  console.log('PASS: reported quality vs. decoded resolution, seek, resume and separate play/pause commands');

  await issue('next');
  assert.equal(await evaluate('mock.next'), 1);
  assert.equal((await issue('prompt')).ok, false);
  await evaluate('promptIntro()');
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.prompt === "intro"');
  assert.equal((await issue('prompt', {action: 'next'})).ok, false);
  assert.equal((await issue('prompt')).ok, true);
  assert.equal((await watch()).position, 78);
  assert.equal((await watch()).prompt, '');
  await evaluate('promptNext()');
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.prompt === "next"');
  assert.equal((await issue('prompt', {action: 'intro'})).ok, false);
  assert.equal((await issue('prompt')).ok, true);
  assert.equal(await evaluate('mock.next'), 2);
  assert.equal((await watch()).prompt, '');
  await evaluate(`(() => {
    document.getElementById('next-link').textContent = 'Next Episode';
    promptInlineNext();
  })()`);
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.prompt === "next"');
  assert.equal((await issue('prompt')).ok, true);
  assert.equal(await evaluate('mock.next'), 3);
  assert.equal(await evaluate('document.querySelector(".animate-fill-progress")'), null);
  assert.equal((await watch()).prompt, '');
  assert.equal((await issue('prompt')).ok, false);
  console.log('PASS: contextual intro, dialog and inline countdown actions, plus episode links');

  await go('/watch/movie/9?4k');
  await waitFor('tvEvents.some(event => event.type === "watch")');
  assert.equal((await issue('prepareFullscreen')).ok, true);
  const viewport = await evaluate('({x: innerWidth / 2, y: innerHeight / 2})');
  await call('Input.dispatchMouseEvent', {type: 'mousePressed', button: 'left', clickCount: 1, ...viewport});
  await call('Input.dispatchMouseEvent', {type: 'mouseReleased', button: 'left', clickCount: 1, ...viewport});
  await waitFor('document.fullscreenElement?.classList.contains("player-root")');
  await evaluate('document.exitFullscreen()', true);
  assert.deepEqual((await issue('qualities')).levels, ['Auto', '2160p', '1080p', '720p']);
  assert.equal((await issue('quality', {level: '2160p'})).ok, true);
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.height === 2160');
  assert.deepEqual((await issue('servers')).servers, ['Light', 'Nebula']);
  assert.equal((await issue('server', {server: 'Nebula'})).ok, true);
  assert.equal(await evaluate('mock.server'), 'Nebula');
  console.log('PASS: 4K alias maps to 2160p and server selection requires a command');

  for (const [episode, expected] of [[2, '/watch/tv/9/1/3'], [3, '/watch/tv/9/2/1']]) {
    await go('/watch/tv/9/1/' + episode + '?episode-menu');
    await waitFor('tvEvents.findLast(item => item.type === "watch")?.nextAvailable');
    await evaluate('void issue("next")');
    await waitFor('location.pathname === ' + JSON.stringify(expected));
    assert.equal(await evaluate('document.querySelectorAll("[data-cinejoy-tv-quiet]").length'), 0);
  }
  console.log('PASS: episode cards with no links, including transition to the next season');

  await go('/watch/movie/9?tracks');
  await waitFor('tvEvents.some(event => event.type === "watch")');
  assert.equal((await watch()).captionsOn, false);
  assert.equal((await issue('caption', {mode: 'next'})).name, 'Hebrew A');
  assert.equal((await issue('caption', {mode: 'previous'})).name, 'Hebrew B');
  assert.equal(await evaluate('document.querySelector("video").textTracks[1].mode'), 'disabled');
  assert.equal((await watch()).captionsOn, true);
  await evaluate('Array.from(document.querySelector("video").textTracks).find(track=>track.mode==="showing").addCue(new VTTCue(75,80,"כתובית בדיקה"))');
  assert.equal((await issue('nativeStart', {seconds: 76, paused: false})).ok, true);
  await issue('nativeClock', {seconds: 77, paused: false});
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.nativeCaption === "כתובית בדיקה"');
  assert.equal(await evaluate('mock.playing'), false);
  await evaluate('document.querySelector("video").currentTime = 84');
  await waitFor('tvEvents.some(item => item.type === "nativeSeek" && item.seconds === 84)');
  assert.equal((await issue('nativeStop', {seconds: 86, paused: true})).ok, true);
  assert.equal(await evaluate('mock.at'), 86);
  await evaluate('Array.from(document.querySelector("video").textTracks).forEach(track => { track.mode = "disabled"; })');
  await waitFor('tvEvents.findLast(item => item.type === "watch")?.captionsOn === false');
  assert.equal((await watch()).nextAvailable, false);
  await go('/watch/movie/9?tracks&no-hebrew');
  await waitFor('tvEvents.some(event => event.type === "watch")');
  assert.equal((await issue('caption', {mode: 'next'})).reason, 'noHebrew');
  assert.notEqual(await evaluate('document.querySelector("video").textTracks[0].mode'), 'showing');
  console.log('PASS: HTML5 Hebrew tracks, absent Hebrew, and movie controls');
  for (const path of ['/movie/99?play=1&tracks', '/media/tmdb-tv-99/1234/5678?tracks']) {
    await go(path);
    await waitFor('tvEvents.some(event => event.type === "watch")');
    assert.equal((await issue('caption', {mode:'auto'})).name, 'Hebrew A');
    assert.equal((await issue('caption', {mode:'next'})).name, 'Hebrew B');
    assert.equal((await issue('originalControls', {open:true})).ok, true);
    await issue('originalControls', {open:false});
    await issue('seek', {seconds:53});
    assert.equal(await evaluate('mock.at'),53);
    await issue('pause');
    assert.equal(await evaluate('mock.playing'), false);
  }
  console.log('PASS: FlyStream and Catflix HTML5 playback, original controls and Hebrew track selection');

  await call('Emulation.setDeviceMetricsOverride', {width: 390, height: 844, deviceScaleFactor: 1, mobile: true});
  await call('Emulation.setTouchEmulationEnabled', {enabled: true});
  await go('/watch/movie/9?mobile');
  await waitFor('document.querySelector("[data-moviefree-captions]")');
  assert.equal(await evaluate('getComputedStyle(document.getElementById("controls")).opacity'), '1');
  assert.equal((await watch()).touchGestureBounds.length, 2);
  const fillsViewport = `(() => {
    const root = document.querySelector('.player-root').getBoundingClientRect();
    const video = document.querySelector('video').getBoundingClientRect();
    return [root, video].every(box => box.x === 0 && box.y === 0 &&
      box.width === innerWidth && box.height === innerHeight);
  })()`;
  assert.equal((await watch()).touchFullscreen, true);
  assert.equal(await evaluate(fillsViewport), true);
  assert.equal((await issue('caption', {mode: 'auto'})).index, 0);
  const tap = async (selector, {hold = 0, cancel = false} = {}) => {
    const point = await evaluate(`(() => {
      const button = document.querySelector(${JSON.stringify(selector)});
      const box = button.getBoundingClientRect();
      return {x: box.x + box.width / 2, y: box.y + box.height / 2};
    })()`);
    await call('Input.dispatchTouchEvent', {type: 'touchStart', touchPoints: [point]});
    if (hold) await delay(hold);
    await call('Input.dispatchTouchEvent', {type: cancel ? 'touchCancel' : 'touchEnd', touchPoints: []});
  };
  assert.equal(await evaluate('document.querySelector("[data-moviefree-captions]").hidden'), true);
  await tap('#cc');
  await waitFor('!document.querySelector("[data-moviefree-captions]").hidden');
  assert.equal((await watch()).touchGestureBounds, null);
  await tap('[data-moviefree-caption-step="next"]');
  await waitFor('mock.track === "Subtitle C.srt"');
  await waitFor('tvEvents.findLast(event => event.type === "captionSelected")?.key.includes("subtitle c")');
  assert.equal(await evaluate('mock.playing'), true);
  assert.equal((await issue('back')).handled, true);
  assert.equal((await watch()).touchFullscreen, true);
  assert.equal(await evaluate('document.querySelector("[data-moviefree-captions]").hidden'), true);
  await evaluate('document.getElementById("settings").click()');
  await waitFor('tvEvents.findLast(event => event.type === "watch")?.touchGestureBounds === null');
  await evaluate('document.getElementById("settings").click()');
  await waitFor('tvEvents.findLast(event => event.type === "watch")?.touchGestureBounds?.length === 2');
  const displayTrigger = '[data-moviefree-display-trigger]';
  const fit = 'getComputedStyle(document.querySelector("video")).objectFit';
  const zoom = '+getComputedStyle(document.querySelector("video")).scale';
  const rotate = '[data-moviefree-rotate]';
  assert.equal(await evaluate(fit), 'contain');
  const displayClosed = 'document.querySelector("[data-moviefree-display]").hidden';
  await tap(displayTrigger);
  await waitFor('!' + displayClosed);
  assert.equal(await evaluate(fit), 'contain');
  await tap(displayTrigger);
  await waitFor(displayClosed);
  for (const mode of ['fill', 'cover', 'contain']) {
    await tap(displayTrigger, {hold: 650});
    await waitFor(fit + ' === ' + JSON.stringify(mode));
    assert.equal(await evaluate(displayClosed), true);
  }
  await tap(displayTrigger, {hold: 180, cancel: true});
  await delay(550);
  assert.equal(await evaluate(fit), 'contain');
  assert.equal(await evaluate(displayClosed), true);
  await tap(displayTrigger);
  await tap('[data-moviefree-fit-option="cover"]');
  await waitFor(fit + ' === "cover"');
  await tap(displayTrigger);
  await tap('[data-moviefree-fit-option="fill"]');
  await waitFor(fit + ' === "fill"');
  assert.equal(await evaluate(fillsViewport), true);
  await tap(rotate);
  await waitFor('tvEvents.some(event => event.type === "rotate")');
  assert.equal(await evaluate('tvEvents.findLast(event => event.type === "rotate").player'), (await watch()).player);
  await call('Emulation.setDeviceMetricsOverride', {width: 844, height: 390, deviceScaleFactor: 1, mobile: true});
  await waitFor('document.querySelector("[data-moviefree-rotate]").ariaLabel === "סיבוב למסך אורך"');
  assert.equal(await evaluate('mock.track'), 'Subtitle C.srt');
  await waitFor(fillsViewport);
  assert.equal(await evaluate(fit), 'fill');
  const pinch = async (start, end) => {
    const points = distance => [{x: 422 - distance, y: 195, id: 0}, {x: 422 + distance, y: 195, id: 1}];
    await call('Input.dispatchTouchEvent', {type: 'touchStart', touchPoints: points(start)});
    await call('Input.dispatchTouchEvent', {type: 'touchMove', touchPoints: points(end)});
    await call('Input.dispatchTouchEvent', {type: 'touchEnd', touchPoints: []});
  };
  await pinch(48, 96);
  await waitFor(zoom + ' === 2');
  assert.equal(await evaluate('document.querySelector("video").getBoundingClientRect().width === innerWidth * 2'), true);
  assert.equal(await evaluate('getComputedStyle(document.querySelector("#controls")).scale'), 'none');
  const position = (await watch()).position;
  await tap(displayTrigger);
  await pinch(48, 96);
  assert.equal(await evaluate(zoom), 2);
  await tap('[data-moviefree-zoom-reset]');
  await waitFor(fillsViewport);
  assert.equal(await evaluate(zoom), 1);
  assert.equal((await watch()).position, position);
  assert.equal((await watch()).paused, false);
  await tap(rotate);
  await waitFor('tvEvents.filter(event => event.type === "rotate").length === 2');
  await call('Emulation.setDeviceMetricsOverride', {width: 390, height: 844, deviceScaleFactor: 1, mobile: true});
  await waitFor(fillsViewport);
  await tap('#site-fullscreen');
  await waitFor('tvEvents.findLast(event => event.type === "watch")?.touchFullscreen === false');
  assert.equal(await evaluate('!!mock.fullscreen'), false);
  await go('/watch/movie/9?mobile&compact');
  await waitFor('document.querySelector("[data-moviefree-subtitle-trigger]")');
  assert.equal(await evaluate(fit), 'fill');
  assert.equal((await issue('caption', {mode: 'auto', preferred: 'site:subtitle c.srt:0'})).index, 1);
  assert.equal(await evaluate('mock.track'), 'Subtitle C.srt');
  console.log('PASS: short tap, long-press mode cycling, cancellation, zoom, and rotation requests');
  await go('/tv/21/watch?season=1&episode=2');
  await waitFor('tvEvents.some(x => x.type === "watch")');
  assert.equal((await watch()).title, 'Demo');
  assert.equal((await watch()).prompt, 'intro');
  assert.equal((await issue('prompt')).ok, true);
  assert.equal((await issue('caption', {mode:'auto'})).index, 0);
  assert.equal((await issue('caption', {mode:'next'})).index, 1);
  assert.equal((await issue('caption', {mode:'previous'})).index, 0);
  assert.equal((await issue('caption', {mode:'auto', preferred:'site:7:Hebrew B:0'})).index, 1);
  assert.deepEqual((await issue('qualities')).levels, ['Auto','2160p']);
  await issue('quality', {level:'2160p'});
  assert.equal((await issue('qualities')).selected, '2160p');
  assert.deepEqual((await issue('servers')).servers, ['Test']);
  await issue('pause');
  await waitFor('tvEvents.findLast(x=>x.type==="watch").paused');
  await issue('seek', {seconds:38});
  await waitFor('tvEvents.findLast(x=>x.type==="watch").position===38');
  await issue('resume', {seconds:43});
  await waitFor('tvEvents.findLast(x=>x.type==="watch").position===43');
  await issue('next');
  await waitFor('tvEvents.findLast(x=>x.type==="watch").position===90');
  await evaluate('window.postMessage({movieFree:1,kind:"watch",position:73,duration:100},location.origin)');
  await delay(100);
  assert.equal((await watch()).position,90);
  console.log('PASS: isolated 7Movies frame, seek, resume, Hebrew files, 4K, servers, intro, next, origin checks');
} finally {
  const finished = chrome.exitCode === null && chrome.signalCode === null ? once(chrome, 'exit') : Promise.resolve();
  await cdp('Browser.close').catch(() => {});
  await Promise.race([finished, delay(3500)]);
  if (chrome.exitCode === null && chrome.signalCode === null) {
    const exited = once(chrome, 'exit');
    chrome.kill();
    await exited;
  }
  chrome.stdio[3].destroy();
  chrome.stdio[4].destroy();
  server.closeAllConnections();
  server.close();
  frameServer.closeAllConnections();
  frameServer.close();
  try {
    await rm(profile, {recursive: true, force: true, maxRetries: 1, retryDelay: 300});
  } catch (error) {
    if (process.platform !== 'win32' || error.code !== 'EPERM') throw error;
    console.warn('Windows prevented complete cleanup of the temporary Chrome test profile:', profile);
  }
}
