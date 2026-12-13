// Runs only at the catalog origin. The embedded player never receives the Android message port.
const host = window.CinejoyTvHost;
if (!host || window.top !== window) return;
const origin = 'https://embed.vidrift.net';
const doc = Math.random().toString(36).slice(2);
let page = '', frame = null, serial = 0, playing = false;
const send = (type, data = {}) => host.postMessage(JSON.stringify({...data, type, page, document: doc}));
const post = data => frame?.contentWindow?.postMessage({movieFree: serial, ...data}, origin);
const result = (request, ok) => request && send('result', {request, ok});
const commands = new Set(['play', 'pause', 'toggle', 'seek', 'resume', 'next', 'prompt', 'caption',
  'quality', 'qualities', 'server', 'servers', 'originalControls', 'originalMove', 'originalActivate']);
function update() {
  const match = location.pathname.match(/^\/(movie|tv)\/(\d{1,12})\/watch\/?$/);
  const target = match && [...document.querySelectorAll('iframe[src]')].find(el => {
    try {
      const url = new URL(el.src);
      const args = new URLSearchParams(url.hash.slice(1));
      return url.origin === origin && url.pathname === '/embed2/play' &&
        args.get('id') === match[2] && args.get('type') === match[1];
    } catch (_) { return false; }
  });
  if (page !== location.href || frame !== target) {
    frame?.removeAttribute('data-mf-screen');
    frame = target;
    playing = false;
    page = location.href;
    serial++;
    send('ready');
    send('browse');
  }
  if (frame && !playing) post({command: 'start', touch: movieFreeTouchPlayback});
}
window.addEventListener('message', event => {
  if (!frame || event.origin !== origin || event.source !== frame.contentWindow || page !== location.href) return;
  const d = event.data;
  if (d?.movieFree !== serial) return;
  const player = String(serial);
  if (d.kind === 'watch') {
    if (!Number.isFinite(d.duration) || d.duration <= 0 || !Number.isFinite(d.position)) return;
    playing = true;
    if (!movieFreeTouchPlayback) frame.setAttribute('data-mf-screen', '');
    const title = document.title.replace(/^Watch\s+/i, '').replace(/\s*[-–|]\s*7Movies.*$/i, '');
    const poster = document.querySelector('meta[property="og:image"]')?.content || '';
    send('watch', {player, title, poster, hasPlayback: true, position: d.position, duration: d.duration,
      width: d.width, height: d.height, paused: d.paused, ended: d.ended, event: d.event,
      seekable: [[0, d.duration]], captionsOn: d.captionsOn, nextAvailable: d.nextAvailable, prompt: d.prompt});
  } else if (d.kind === 'result' && Number.isInteger(d.request)) {
    send('result', {request: d.request, ok: d.ok, index: d.index, count: d.count,
      levels: d.levels, servers: d.servers, selected: d.selected});
    if (typeof d.caption === 'string' && d.caption.startsWith('site:7:')) {
      send('captionSelected', {player, key: d.caption});
    }
  }
});
host.onmessage = event => {
  const d = JSON.parse(event.data);
  if (d.document !== doc || d.page !== location.href || d.page !== page) return;
  if (!frame || !commands.has(d.command) || d.player && d.player !== String(serial)) {
    result(d.request, false);
    return;
  }
  post({command: d.command, request: d.request, seconds: d.seconds, direction: d.direction,
    open: d.open, mode: d.mode, level: d.level, server: d.server,
    preferred: d.preferred?.startsWith('site:7:') ? d.preferred : ''});
};
function start() {
  const style = document.createElement('style');
  style.textContent = 'iframe[data-mf-screen]{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;z-index:2147483647!important;border:none!important}' +
    'body:has(iframe[data-mf-screen]){overflow:hidden!important}body *:has(iframe[data-mf-screen]){transform:none!important;contain:none!important;overflow:visible!important;z-index:2147483646!important}';
  document.head?.append(style);
  update();
  setInterval(update, 450);
}
if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, {once: true});
else start();
document.addEventListener('focusin', e => { if (e.target.matches('input,textarea,[contenteditable=true]')) send('editingStarted'); });
document.addEventListener('focusout', () => send('editingEnded'));
