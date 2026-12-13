// Isolated frame helper. No native APIs, Android message listener, or arbitrary URL commands.
if (window.parent === window || location.pathname !== '/embed2/play') return;
const parents = new Set(['https://7movies.mn', 'https://www.7movies.mn']);
const one = selector => document.querySelector(selector);
const all = selector => [...document.querySelectorAll(selector)];
let session, destination, previous = '', lastPosition = 0, original = false, touch = false;
let hebrewUntil = 0;
subtitleDecoder(() => Date.now() < hebrewUntil);
const reply = data => parent.postMessage({...data, movieFree: session}, destination);
const captionButtons = () => all('#subtitleLangList button[data-sub]');
const active = button => button.classList.contains('active');
const text = node => normalized(node.textContent);
function report() {
  const v = one('video#video');
  if (!session || !v || v.readyState < 1 || !Number.isFinite(v.duration) || v.duration <= 0) return;
  const state = {kind: 'watch', position: v.currentTime, duration: v.duration, width: v.videoWidth,
    height: v.videoHeight, paused: v.paused, ended: v.ended,
    captionsOn: captionButtons().some(b => active(b) && b.dataset.sub !== 'off'),
    nextAvailable: !!one('#nextEpBtn:not([hidden]),#lbNext:not([hidden]),#nextUpCard.show'),
    prompt: one('#nextUpCard.show') ? 'next' : one('#introSkip.show') ? 'intro' : ''};
  const key = JSON.stringify(state);
  if (key === previous) return;
  previous = key;
  const event = v.ended ? 'ended' : v.paused ? 'pause' : Math.abs(v.currentTime - lastPosition) > 2 ? 'seeked' : '';
  lastPosition = v.currentTime;
  reply({...state, event});
}
function caption(mode, preferred) {
  const choices = captionButtons().filter(b =>
    /^(he|heb|iw)(?:\b|_|\d)/i.test(b.dataset.sub) || /(?:\bHebrew\b|עברית)/i.test(text(b)));
  if (!choices.length || !['auto','next','previous'].includes(mode)) return {ok:false};
  const keys = choices.map((b, i) => 'site:7:' + text(b).slice(0,145) + ':' +
    choices.slice(0,i).filter(c => text(c) === text(b)).length);
  const cur = choices.findIndex(active);
  const n = choices.length;
  const index = mode === 'auto' ? Math.max(0, keys.indexOf(preferred)) :
    mode === 'next' ? (cur+1)%n : cur <= 0 ? n-1 : cur-1;
  hebrewUntil = Date.now() + 15000;
  if (cur !== index) choices[index].click();
  return {ok:true, caption:keys[index], index, count:n};
}
function options(quality, requested) {
  const items = all(quality ? '#settingsPanel button[data-quality]' : '#serverPanel button[data-provider]');
  const values = items.map(b => {
    if (!quality) return text(b).slice(0,80);
    if (b.dataset.quality === 'auto') return 'Auto';
    return /\b4k\b/i.test(text(b)) ? '2160p' : text(b).match(/\d{3,4}p/i)?.[0].toLowerCase();
  });
  if (requested) {
    const item = items[values.indexOf(requested)];
    if (item) item.click();
    return {ok:!!item};
  }
  return {ok:true, [quality ? 'levels' : 'servers']:[...new Set(values.filter(Boolean))],
    selected: values[items.findIndex(active)]};
}
function controls(open) {
  original = open;
  const player = one('#player');
  player?.classList.toggle('hold-controls', open);
  player?.classList.toggle('controls-visible', open);
  document.documentElement.toggleAttribute('data-mf-tv', !touch && !open);
  const choices = () => buttons(one('.panel.show,.lb-menu.show') || player || document)
    .filter(b => perceived(b, player) && !b.matches('#lbDownload,#subtitleUploadBtn'));
  navigation.playbackScope(open ? choices : null, open ? choices()[0] : null);
}
async function command(d) {
  const v = one('video#video');
  if (!v) return {ok:false};
  switch(d.command) {
    case 'toggle': case 'play': case 'pause':
      if (d.command === 'pause' || d.command === 'toggle' && !v.paused) v.pause();
      else await v.play();
      break;
    case 'seek': case 'resume':
      if (!Number.isFinite(d.seconds) || d.seconds < 0 || d.seconds > v.duration) return {ok:false};
      v.currentTime = d.seconds;
      break;
    case 'caption': return caption(d.mode, d.preferred);
    case 'qualities': case 'quality': return options(true, d.level);
    case 'servers': case 'server': return options(false, d.server);
    case 'prompt': case 'next': {
      const target = one('#nextUpCard.show #nextUpPlay') || (d.command === 'prompt' && one('#introSkip.show')) ||
        one('#nextEpBtn:not([hidden]),#lbNext:not([hidden])');
      if (!target) return {ok:false};
      target.click();
      break;
    }
    case 'originalControls': controls(d.open === true); break;
    case 'originalMove': if (original) navigation.move(d.direction); break;
    case 'originalActivate': if (original) navigation.activate(); break;
    default: return {ok:false};
  }
  return {ok:true};
}
window.addEventListener('message', async event => {
  if (event.source !== parent || !parents.has(event.origin)) return;
  const d = event.data;
  if (!Number.isInteger(d?.movieFree)) return;
  if (d.command === 'start') {
    if (!session) {
      const style = document.createElement('style');
      style.textContent = '[data-mf-tv] :is(.bottom-bar,#labeledBar,.top-actions,#centerToggle,#centerBack,#centerFwd){visibility:hidden!important;pointer-events:none!important}';
      document.head?.append(style);
      setInterval(report, 400);
    }
    destination = event.origin;
    session = d.movieFree;
    touch = d.touch;
    previous = '';
    controls(false);
    report();
    return;
  }
  if (session !== d.movieFree) return;
  const response = await command(d).catch(() => ({ok:false}));
  if (session !== d.movieFree) return;
  if (d.request) reply({kind:'result', request:d.request, ...response});
  report();
});
