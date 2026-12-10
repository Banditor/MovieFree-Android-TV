const host = window.CinejoyTvHost;
if (!host || window.top !== window) return;
const documentId = Math.random().toString(36).slice(2);
const emit = (type, payload = {}) => host.postMessage(JSON.stringify({
  type, document: documentId, page: location.href, ...payload,
}));
const mediaPath = /^\/watch\/(?:movie\/\d{1,12}|(?:tv|series)\/\d{1,12}\/\d{1,3}\/\d{1,4})\/?$/;
const episodePath = /^\/watch\/(?:tv|series)\/(\d+)\/(\d+)\/(\d+)\/?$/;
const captionName = /^(?:subtitles|captions|כתוביות)$/i;
const offName = /^(?:off|disabled|none|כבוי|ללא כתוביות)$/i;
const hebrewName = /^(?:he|heb|iw)(?:[-_].*)?$|^(?:hebrew|עברית)(?=$|[\s(\d])/i;
const hebrewGroup = /^(?:hebrew|עברית)\s*(?:\(\s*\d+\s*\)|\d+|external)?$/i;
const nextName = /^(?:play\s+)?(?:next\s+episode|episode\s+next|הפרק הבא)(?:\s|$)|^play next$/i;
const introName = /^(?:skip (?:the )?(?:intro|opening(?: credits)?|title sequence)|(?:דלג|דילוג) על הפתיח)(?:$|[\s:])/i;
const label = node => normalized(node.innerText || node.textContent);
const controlLabel = node => normalized(node.getAttribute('aria-label') || node.title || node.textContent);
const failure = reason => ({ok: false, reason});
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const checked = node => node.matches('[aria-checked="true"],[aria-selected="true"],[aria-current="true"],[aria-pressed="true"],[data-selected="true"],[data-state="checked"],[data-state="active"],.selected');
const selectionNodes = 'button,[role="button"],[role="option"],[role="radio"],[role="menuitemradio"],[role="menuitem"],[data-value]';
const playerScope = node => node?.closest('.player-root,[data-player-root],[data-media-player]') || node?.parentElement?.parentElement || document;
let route = '';
let mediaNode = null;
let root = null;
let monitor = null;
let serial = 0;
let published = '';
let captionPick = null;
let siteCaptionStatus = null;
let siteCaptionTrackLabel = '';
let hebrewLoadUntil = 0;
let originalHebrew = false;
const repairedTracks = new WeakMap();
let renderedHebrew = null;
let nativeClock = null;
let qualityChoice = '';
let qualityRestore = null;
let resumeTo = null;
let nextHref = '';
let nextUnavailable = false;
let pendingJobs = 0;
let jobs = Promise.resolve();
let toolbar = null;
let titleBar = null;
let activeFrame = false;
let playbackFocus = false;
let fullscreenArm = null;
let originalControls = false;
let originalRequest = 0;
let originalOpener = null;
let selectingOriginalSource = false;
const originalMenuSelector = '[role="dialog"],[role="menu"],[role="listbox"],.settings-popover';
const seekSelector = 'input[aria-label="Seek Video" i],[role="slider"][aria-label="Seek Video" i]';
const subtitleFile = /\.(?:srt|vtt|ass|ssa|sub)(?:\s|$)/i;
subtitleDecoder(() => mediaPath.test(location.pathname) ? Date.now() < hebrewLoadUntil : null);

if (typeof PerformanceObserver === 'function' && PerformanceObserver.supportedEntryTypes.includes('resource')) {
  const streams = new PerformanceObserver(list => {
    if (!mediaPath.test(location.pathname)) return;
    for (const entry of list.getEntries()) {
      const url = new URL(entry.name);
      if (url.protocol === 'https:' && url.hostname === 'lightspeed.st' &&
          /^\/hls\/.+\/master\.m3u8$/.test(url.pathname)) emit('stream', {url: url.href});
    }
  });
  streams.observe({type: 'resource', buffered: true});
}

function startNativeClock(data) {
  const node = mediaNode;
  if (!node || !Number.isFinite(data.seconds)) return false;
  const names = ['currentTime', 'paused', 'ended', 'play', 'pause'];
  const descriptors = names.map(name => [name, Object.getOwnPropertyDescriptor(node, name)]);
  const clock = {node, descriptors, seconds: data.seconds, paused: Boolean(data.paused), ended: false};
  node.pause();
  nativeClock = clock;
  qualityRestore = null;
  try {
    Object.defineProperties(node, {
      currentTime: {
        configurable: true,
        get: () => clock.seconds,
        set: seconds => {
          if (Number.isFinite(seconds)) {
            clock.seconds = Math.max(0, seconds);
            emit('nativeSeek', {player: String(serial), seconds: clock.seconds});
          }
        },
      },
      paused: {configurable: true, get: () => clock.paused},
      ended: {configurable: true, get: () => clock.ended},
      play: {configurable: true, value: () => {
        if (originalControls) nativeControl('play');
        return Promise.resolve();
      }},
      pause: {configurable: true, value: () => { if (originalControls) nativeControl('pause'); }},
    });
    return true;
  } catch (_) {
    stopNativeClock();
    return false;
  }
}

function stopNativeClock() {
  const clock = nativeClock;
  if (!clock) return;
  nativeClock = null;
  for (const [name, descriptor] of clock.descriptors) {
    if (descriptor) Object.defineProperty(clock.node, name, descriptor);
    else delete clock.node[name];
  }
}

function updateNativeClock(data) {
  if (!nativeClock || !Number.isFinite(data.seconds)) return;
  const ended = !nativeClock.ended && data.ended;
  const changed = nativeClock.paused !== Boolean(data.paused);
  nativeClock.seconds = data.seconds;
  nativeClock.paused = Boolean(data.paused);
  nativeClock.ended = Boolean(data.ended);
  mediaNode.dispatchEvent(new Event('timeupdate'));
  if (changed) mediaNode.dispatchEvent(new Event(nativeClock.paused ? 'pause' : 'play'));
  if (ended) mediaNode.dispatchEvent(new Event('ended'));
}

function nativeCaptionText() {
  if (!nativeClock || !captionsEnabled()) return '';
  const tracks = Array.from(mediaNode.textTracks || []);
  const selected = tracks.find(track => track.cues?.length && matchesCaptionTrack(track.label)) ||
    tracks.find(track => track.mode === 'showing' && track.cues?.length);
  if (!selected) return '';
  const time = nativeClock.seconds;
  return Array.from(selected.cues)
    .filter(cue => cue.startTime <= time && cue.endTime > time)
    .map(cue => cue.getCueAsHTML?.().textContent || cue.text)
    .join('\n').slice(0, 1200);
}

function matchesCaptionTrack(trackLabel) {
  const name = normalized(trackLabel);
  if (!name || !siteCaptionTrackLabel) return false;
  if (siteCaptionTrackLabel === name) return true;
  // Cinejoy appends the vote counters to the file button's visible text.
  return siteCaptionTrackLabel.startsWith(name + ' ') &&
    /^[+−-]?\d+(?:\s+[+−-]?\d+)*$/.test(siteCaptionTrackLabel.slice(name.length + 1));
}

function repairLoadedHebrew() {
  if (siteCaptionStatus === false) return;
  const track = Array.from(mediaNode.textTracks || []).find(item => item.mode !== 'disabled' && item.cues?.length &&
    (hebrewName.test(item.language) || hebrewName.test(item.label)) &&
    (siteCaptionTrackLabel ? matchesCaptionTrack(item.label) : item.mode === 'showing'));
  if (!track) {
    renderedHebrew = null;
    return;
  }
  const cues = track.cues;
  const previous = repairedTracks.get(track);
  if (previous?.first === cues[0] && previous.length === cues.length) {
    renderedHebrew = previous;
    return;
  }
  const sample = Array.from(cues).slice(0, 100).map(cue => cue.text).join('\n');
  const latin = previous?.first === cues[0] && previous.latin || isHebrewMisreadAsLatin(sample);
  for (const cue of cues) {
    const repaired = repairHebrewSubtitle(cue.text, latin);
    if (repaired !== cue.text) cue.text = repaired;
  }
  renderedHebrew = {first: cues[0], length: cues.length, latin};
  repairedTracks.set(track, renderedHebrew);
  root.querySelectorAll('.lp-subtitle').forEach(repairRenderedSubtitle);
}

function repairRenderedSubtitle(node) {
  if (!renderedHebrew || siteCaptionStatus === false) return;
  const element = node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement;
  if (!element) return;
  const caption = element.closest('.lp-subtitle');
  if (!caption) return;
  const walker = document.createTreeWalker(caption, NodeFilter.SHOW_TEXT);
  for (let text = walker.nextNode(); text; text = walker.nextNode()) {
    const repaired = repairHebrewSubtitle(text.data, renderedHebrew.latin);
    if (repaired !== text.data) text.data = repaired;
  }
}

function clearFullscreenArm() {
  fullscreenArm?.button.remove();
  fullscreenArm = null;
}

function armFullscreen() {
  if (!root?.requestFullscreen || document.fullscreenElement) return false;
  clearFullscreenArm();
  const button = document.createElement('button');
  button.type = 'button';
  button.tabIndex = -1;
  button.setAttribute('aria-hidden', 'true');
  button.style.cssText = 'position:fixed;inset:calc(50% - 20px) auto auto calc(50% - 20px);width:40px;height:40px;margin:0;padding:0;opacity:0;z-index:2147483647;pointer-events:auto';
  document.documentElement.append(button);
  const arm = {button, identity: sourceTag()};
  fullscreenArm = arm;
  setTimeout(() => { if (fullscreenArm === arm) clearFullscreenArm(); }, 900);
  return true;
}

window.addEventListener('click', event => {
  if (!event.isTrusted || !fullscreenArm || event.target !== fullscreenArm.button) return;
  event.preventDefault();
  event.stopImmediatePropagation();
  const arm = fullscreenArm;
  clearFullscreenArm();
  if (current(arm.identity) && !document.fullscreenElement) root.requestFullscreen().catch(() => {});
}, true);

function perform(task) {
  if (pendingJobs >= 16) return Promise.resolve(failure('busy'));
  pendingJobs++;
  const queued = jobs.then(task).catch(() => failure('unavailable'));
  jobs = queued.finally(() => { pendingJobs--; });
  return queued;
}

function sourceTag() {
  return [route, serial, mediaNode];
}

function current([page, player, node]) {
  return location.href === page && player === serial && node === mediaNode && node?.isConnected;
}

function resetPage() {
  navigation.clear();
  bind(null);
  route = location.href;
  nextHref = '';
  nextUnavailable = false;
  captionPick = null;
  qualityChoice = '';
  qualityRestore = null;
  resumeTo = null;
  published = '';
  emit('ready');
}

function bind(node) {
  if (node === mediaNode) return;
  originalRequest++;
  setOriginalControls(false);
  stopNativeClock();
  monitor?.abort();
  clearFullscreenArm();
  toolbar?.removeAttribute('data-cinejoy-tv-transport');
  titleBar?.removeAttribute('data-cinejoy-tv-title-bar');
  toolbar = null;
  titleBar = null;
  root?.removeAttribute?.('data-cinejoy-tv-frame');
  root = node && playerScope(node);
  mediaNode = node;
  serial++;
  activeFrame = false;
  playbackFocus = false;
  captionPick = null;
  siteCaptionStatus = null;
  siteCaptionTrackLabel = '';
  hebrewLoadUntil = 0;
  renderedHebrew = null;
  if (!node) return;
  root?.setAttribute?.('data-cinejoy-tv-frame', '');
  monitor = new AbortController();
  const options = {signal: monitor.signal};
  const rendered = new MutationObserver(records => {
    if (!renderedHebrew) return;
    for (const record of records) {
      repairRenderedSubtitle(record.target);
      for (const added of record.addedNodes) {
        if (added instanceof Element) added.querySelectorAll('.lp-subtitle').forEach(repairRenderedSubtitle);
        repairRenderedSubtitle(added);
      }
    }
  });
  rendered.observe(root, {childList: true, subtree: true, characterData: true});
  monitor.signal.addEventListener('abort', () => rendered.disconnect(), {once: true});
  node.textTracks?.addEventListener('change', () => sync(), options);
  node.addEventListener('volumechange', () => {
    if (nativeClock) nativeControl('volume', node.muted ? 0 : node.volume);
  }, options);
  node.addEventListener('ratechange', () => {
    if (nativeClock) nativeControl('speed', node.playbackRate);
  }, options);
  for (const event of ['playing', 'play', 'pause', 'seeked', 'ended', 'loadedmetadata', 'loadeddata', 'resize', 'durationchange', 'emptied']) {
    node.addEventListener(event, () => {
      if (event === 'playing') activeFrame = true;
      if (event === 'emptied') activeFrame = false;
      sync(event, true);
    }, options);
  }
}

function videoOnPage() {
  if (!mediaPath.test(location.pathname)) return null;
  if (nativeClock && mediaNode?.isConnected) return mediaNode;
  return Array.from(document.querySelectorAll('video')).filter(node => {
    const box = node.getBoundingClientRect();
    return box.width >= 120 && box.height >= 70 && (node.readyState > 0 || node.currentSrc || node.src) && visible(node);
  }).sort((a, b) => Number(a.paused) - Number(b.paused) || b.clientWidth * b.clientHeight - a.clientWidth * a.clientHeight)[0] || null;
}

function positive(value) {
  return Number.isFinite(value) && value >= 0 ? value : 0;
}

function seek(seconds) {
  if (!Number.isFinite(seconds) || !mediaNode || !mediaNode.seekable.length) return false;
  for (let index = 0; index < mediaNode.seekable.length; index++) {
    const low = mediaNode.seekable.start(index);
    const high = mediaNode.seekable.end(index);
    if (seconds >= low && seconds <= high) {
      mediaNode.currentTime = seconds;
      return true;
    }
  }
  return false;
}

function catalogTitle() {
  const control = root && buttons(root).find(node => /^view details for /i.test(controlLabel(node)));
  const candidates = [
    control ? controlLabel(control).replace(/^view details for /i, '') : '',
    document.title,
    document.querySelector('meta[property="og:title"]')?.content || '',
  ];
  return candidates
    .map(title => normalized(title.replace(/\s*[-|–]\s*Cinejoy.*$/i, '').replace(/^Watch (?:Movie|TV Show).*$/i, '')))
    .find(title => title && !/^Cinejoy(?:\.pk)?$/i.test(title)) || '';
}

function posterUrl() {
  try {
    const href = new URL(mediaNode?.poster || document.querySelector('meta[property="og:image"]')?.content || '', location.href);
    return href.protocol === 'https:' && href.href !== location.href ? href.href : '';
  } catch (_) { return ''; }
}

function nextControls() {
  const matches = node => (nextName.test(controlLabel(node)) || nextName.test(normalized(node.textContent))) && visible(node);
  const portal = document.querySelector('[data-next-episode-overlay],[role="dialog"][aria-modal="true"]');
  return [...(portal ? buttons(portal) : []), ...(root ? buttons(root) : [])].filter(matches);
}

function activeNext() {
  return nextControls()[0] || null;
}

function nextPrompt() {
  return nextControls().find(control => {
    if (!perceived(control, root)) return false;
    const panel = control.closest('[role="dialog"],[aria-modal="true"],[data-next-episode-overlay],[class*="autoplay" i],[class*="up-next" i],[class*="next-episode" i]');
    if (panel && panel !== control) return true;
    const container = control.parentElement;
    if (container?.parentElement === root && container.matches('.absolute.pointer-events-none') &&
        control.matches('button.pointer-events-auto') && control.querySelector('.animate-fill-progress')) return true;
    const text = normalized(container?.parentElement?.textContent);
    return /(?:next episode|playing next|הפרק הבא).{0,40}(?:in \d|\d+\s*(?:second|שניות))|(?:cancel|ביטול).{0,24}(?:next episode|הפרק הבא)/i.test(text);
  }) || null;
}

function introPrompt() {
  return root && buttons(root).find(node => introName.test(controlLabel(node)) && perceived(node, root)) || null;
}

function activatePrompt(type) {
  if (type && type !== 'intro' && type !== 'next') return false;
  const next = type !== 'intro' && episodePath.test(location.pathname) ? nextPrompt() : null;
  const control = next || (type !== 'next' && introPrompt());
  if (!control) return false;
  control.click();
  return true;
}

function linkedNext(scope) {
  const here = location.pathname.match(episodePath);
  if (!here || !scope) return '';
  const [, series, season, episode] = here;
  let cross = '';
  for (const link of scope.querySelectorAll('a[href]')) {
    const dest = new URL(link.href, location.href);
    if (!enabled(link) || /coming soon|unavailable|בקרוב/i.test(spoken(link)) || dest.origin !== location.origin) continue;
    const match = dest.pathname.match(episodePath);
    if (!match || match[1] !== series) continue;
    if (+match[2] === +season && +match[3] === +episode + 1) return dest.href;
    if (link.matches('[rel="next"],[data-next-episode]') && +match[2] === +season + 1 && +match[3] === 1) cross = dest.href;
  }
  return cross;
}

function menuOpener(names) {
  return root && buttons(root).find(node => enabled(node) && names.test(normalized(node.getAttribute('aria-label') || node.title)));
}

async function availableOpener(names) {
  const identity = sourceTag();
  let opener = menuOpener(names);
  if (opener && visible(opener)) return opener;
  if (!wakeSiteControls()) return null;
  for (let attempt = 0; attempt < 4; attempt++) {
    await sleep(65);
    if (!current(identity)) return null;
    hideOriginalTransport();
    opener = menuOpener(names);
    if (opener && visible(opener)) return opener;
  }
  return null;
}

function wakeSiteControls() {
  const box = root?.getBoundingClientRect?.();
  if (!box || !mediaNode) return false;
  root.dispatchEvent(new MouseEvent('mousemove', {
    bubbles: true, clientX: box.x + box.width / 2, clientY: box.y + box.height * .85,
  }));
  return true;
}

function hideOriginalTransport() {
  if (!root || !mediaNode || !activeFrame && mediaNode.readyState < 2) return;
  const settings = menuOpener(/^settings$|^הגדרות$/i);
  const subtitles = menuOpener(captionName);
  if (!settings || !subtitles) return;
  const seekControl = root.querySelector(seekSelector);
  const playControl = !seekControl && menuOpener(/^(?:play|pause|נגן|השהה)$/i);
  let controls = settings.parentElement;
  while (controls && controls !== root && (!controls.contains(subtitles) ||
      seekControl && !controls.contains(seekControl) || playControl && !controls.contains(playControl))) {
    controls = controls.parentElement;
  }
  if (controls && controls !== toolbar && controls !== root && !controls.contains(mediaNode) &&
      !controls.querySelector('[role="dialog"],[aria-modal="true"]')) {
    toolbar?.removeAttribute('data-cinejoy-tv-transport');
    toolbar = controls;
    toolbar.setAttribute('data-cinejoy-tv-transport', '');
  }
  if (!titleBar?.isConnected) {
    const back = menuOpener(/^(?:back|חזרה)$/i);
    const details = menuOpener(/^view details for /i);
    let header = back?.parentElement;
    while (header && header !== root && details && !header.contains(details)) header = header.parentElement;
    if (header && details && header !== root && !header.contains(mediaNode) && !header.contains(toolbar)) {
      titleBar = header;
      titleBar.setAttribute('data-cinejoy-tv-title-bar', '');
    }
  }
}

const playerStyle = document.createElement('style');
playerStyle.textContent = '[data-cinejoy-tv-quiet]{opacity:0!important;pointer-events:none!important}' +
  '.player-root[data-cinejoy-tv-frame],[data-player-root][data-cinejoy-tv-frame]{position:fixed!important;inset:0!important;width:100%!important;height:100%!important;max-width:none!important;max-height:none!important}' +
  '[data-cinejoy-tv-frame] > .absolute.inset-0.pointer-events-none[style*="linear-gradient(90deg"]:has(:is(img[alt],h1,h2,h3)):not(:has(video,[role="dialog"],[data-next-episode-overlay])){display:none!important}' +
  '[data-cinejoy-tv-transport],[data-cinejoy-tv-title-bar]{opacity:0!important;pointer-events:none!important}' +
  '[data-cinejoy-tv-transport]:has([data-next-episode-overlay],[role="dialog"]:not([data-cinejoy-tv-quiet])){opacity:1!important;pointer-events:auto!important}' +
  '[data-cinejoy-tv-original] [data-cinejoy-tv-transport]{opacity:1!important;pointer-events:auto!important;visibility:visible!important}' +
  'html[data-cinejoy-tv-native-ui],html[data-cinejoy-tv-native-ui] body{background:transparent!important}' +
  'html[data-cinejoy-tv-native-ui] body{visibility:hidden}' +
  `html[data-cinejoy-tv-native-ui] [data-cinejoy-tv-original] :is(${originalMenuSelector}){visibility:visible}` +
  'html[data-cinejoy-tv-native-ui] [data-cinejoy-tv-transport] :is([aria-label="Fullscreen" i],[aria-label="Picture in Picture" i]){visibility:hidden}' +
  'video::cue,.lp-subtitle{font-family:system-ui,"Noto Sans Hebrew",Arial,sans-serif}' +
  '[data-cinejoy-tv-caption-task]:not([data-cinejoy-tv-original]) div:has(button[aria-label="Subtitles" i]):has(button[aria-label="Settings" i]):has(:is(input,[role="slider"])[aria-label="Seek Video" i]):not(:has(video)){opacity:0!important}';
const attachPlayerStyle = () => (document.head || document.documentElement)?.append(playerStyle);
if (document.documentElement) attachPlayerStyle();
else document.addEventListener('DOMContentLoaded', attachPlayerStyle, {once: true});

function nativeControl(action, value) {
  emit('nativeControl', {player: String(serial), action, value});
}

function originalMenu() {
  return [...(root?.querySelectorAll(originalMenuSelector) || [])].filter(node =>
    perceived(node, root) && !node.closest('[data-cinejoy-tv-quiet]')).at(-1);
}

function originalCandidates() {
  const scope = originalMenu() || toolbar;
  if (!scope?.isConnected) return [];
  return [...scope.querySelectorAll(actionable)].filter(node => {
    if (!perceived(node, root) || node.closest('[data-cinejoy-tv-quiet]')) return false;
    const {left, top, width, height} = node.getBoundingClientRect();
    return width >= 8 && height >= 8 && node.contains(document.elementFromPoint(left + width / 2, top + height / 2));
  });
}

function setOriginalControls(show, native = false) {
  if (!show) {
    if (!originalControls) return true;
    originalControls = false;
    if (originalMenu() && originalOpener?.isConnected) originalOpener.click();
    originalOpener = null;
    selectingOriginalSource = false;
    originalHebrew = false;
    root?.removeAttribute('data-cinejoy-tv-original');
    document.documentElement.removeAttribute('data-cinejoy-tv-native-ui');
    if (root?.contains(document.activeElement)) document.activeElement.blur();
    navigation.playbackScope(null);
    return true;
  }
  hideOriginalTransport();
  if (!toolbar?.isConnected) return false;
  originalControls = true;
  root.setAttribute('data-cinejoy-tv-original', '');
  document.documentElement.toggleAttribute('data-cinejoy-tv-native-ui', native);
  const play = originalCandidates().find(node => /^(?:play|pause|נגן|השהה)$/i.test(controlLabel(node)));
  navigation.playbackScope(originalCandidates, play);
  return true;
}

document.addEventListener('click', event => {
  if (!originalControls) return;
  const button = event.target.closest?.(selectionNodes);
  if (!button || !root?.contains(button)) return;
  if (toolbar?.contains(button) && /^(?:settings|subtitles|servers|כתוביות|הגדרות|שרתים)$/i.test(controlLabel(button))) {
    originalOpener = button;
    selectingOriginalSource = /^(?:servers|שרתים)$/i.test(controlLabel(button));
    originalHebrew = false;
  }
  if (!originalMenu()?.contains(button)) return;
  const level = qualityLabel(button);
  const name = label(button);
  const sourceChanged = selectingOriginalSource && /^[A-Z][\w -]{1,31}$/i.test(name) &&
    !/^(?:close|back|servers|cancel)$/i.test(name);
  if (/^(?:server|שרת)\s/i.test(name)) selectingOriginalSource = true;
  if (level || sourceChanged) {
    qualityChoice = level || 'Auto';
    if (nativeClock && level !== '2160p') nativeControl('source');
    else if (!nativeClock) qualityRestore = {
      position: mediaNode.currentTime, paused: mediaNode.paused, until: Date.now() + 7000,
    };
  }
  if (hebrewName.test(name)) {
    originalHebrew = true;
    hebrewLoadUntil = Date.now() + 10_000;
  } else if (subtitleFile.test(name)) {
    const fileName = captionFileName(button);
    if (originalHebrew) {
      hebrewLoadUntil = Date.now() + 10_000;
      const files = buttons(originalMenu()).filter(node => subtitleFile.test(captionFileName(node)) && visible(node));
      const picked = captionOptions(files, 'site', captionFileName).find(item => item.node === button);
      if (picked) {
        captionSuccess(picked, files.length);
        rememberCaption(picked.key);
      }
    } else hebrewLoadUntil = 0;
    siteCaptionStatus = true;
    siteCaptionTrackLabel = fileName;
  } else if (offName.test(name)) {
    siteCaptionStatus = false;
    siteCaptionTrackLabel = '';
    captionPick = null;
  } else if (/^(?:go )?back\b|^חזרה$/i.test(controlLabel(button))) {
    originalHebrew = false;
  }
}, true);

function quietMenu(scope, before) {
  const marked = new Set();
  function mark(node) {
    if (!(node instanceof Element) || before.has(node) || node.contains(mediaNode) || node.contains(toolbar) ||
      node.matches('video,track,[class*="caption-render" i]') || node.querySelector('[data-next-episode-overlay]')) return;
    if (node.matches(selectionNodes + ',[role="menu"],[role="dialog"],[role="listbox"]') ||
        node.querySelector(selectionNodes)) {
      node.setAttribute('data-cinejoy-tv-quiet', '');
      marked.add(node);
    }
  }
  const watch = new MutationObserver(records => {
    for (const record of records) {
      if (record.type === 'attributes') mark(record.target);
      else for (const node of record.addedNodes) mark(node);
    }
  });
  watch.observe(scope, {childList: true, subtree: true, attributes: true, attributeFilter: ['hidden', 'aria-hidden', 'class', 'style']});
  return () => {
    watch.disconnect();
    marked.forEach(node => node.removeAttribute('data-cinejoy-tv-quiet'));
  };
}

async function useMenu(opener, work) {
  if (!opener || !root) return failure('unavailable');
  const identity = sourceTag();
  const scope = root;
  const before = new Set(Array.from(scope.querySelectorAll(selectionNodes)).filter(visible));
  before.add(opener);
  const stop = quietMenu(scope, before);
  let lastMenu = null;
  const newlyVisible = () => Array.from(scope.querySelectorAll(selectionNodes)).filter(node => !before.has(node) && visible(node));
  const choices = async (predicate, attempts = 7) => {
    for (let attempt = 0; attempt < attempts; attempt++) {
      await sleep(85 + attempt * 20);
      if (!current(identity)) return [];
      const fresh = newlyVisible();
      const found = fresh.filter(predicate);
      if (found.length) {
        lastMenu = found[0].closest('[role="menu"],[role="listbox"],[role="dialog"]') || lastMenu;
        return found;
      }
    }
    return [];
  };
  try {
    opener.click();
    return await work(choices, scope, identity);
  } finally {
    // The site can logically close a popover while its closing animation keeps the old controls mounted.
    // Keep our popover concealed through that animation before deciding whether it still needs closing.
    await sleep(330);
    if (current(identity)) {
      const fresh = newlyVisible();
      const close = fresh.find(node => /^(?:close(?: subtitles| settings| episodes)?|dismiss|סגירה)$/i.test(spoken(node)));
      if (close) close.click();
      else if ((lastMenu?.isConnected && visible(lastMenu)) || fresh.length > 0) opener.click();
      if (close || fresh.length > 0) await sleep(330);
    }
    stop();
  }
}

function captionKey(prefix, name, index) {
  return (prefix + ':' + normalized(name).normalize('NFC').toLowerCase().slice(0, 170) + ':' + index).slice(0, 190);
}

function captionFileName(node) {
  const title = node.querySelector('.menu-link-title');
  return normalized(title ? label(title) : spoken(node))
    .replace(/(\.(?:srt|vtt|ass|ssa|sub))(?:\s+[+−-]?\d+)+$/i, '$1');
}

function captionOptions(nodes, prefix, describe) {
  const count = new Map();
  return nodes.map((node, index) => {
    const name = describe(node);
    const normalizedName = name.normalize('NFC').toLowerCase();
    const duplicate = count.get(normalizedName) || 0;
    count.set(normalizedName, duplicate + 1);
    return {node, index, key: captionKey(prefix, name, duplicate), name};
  });
}

function chooseCaption(list, active, mode, preferred) {
  if (mode === 'auto') return list.find(item => item.key === preferred) || list[0];
  const step = mode === 'previous' ? -1 : 1;
  const index = active?.index ?? (step === 1 ? -1 : 0);
  return list[(index + step + list.length) % list.length];
}

function captionSuccess(option, count) {
  captionPick = {key: option.key, name: option.name, index: option.index, count};
  return {ok: true, ...captionPick};
}

function rememberCaption(key) {
  emit('captionSelected', {player: String(serial), key});
}

function captionsEnabled() {
  const showing = Array.from(mediaNode?.textTracks || []).some(track =>
    track.mode === 'showing' && /^(?:subtitles|captions)$/i.test(track.kind));
  if (showing) return true;
  if (siteCaptionStatus === null) {
    const cue = root?.querySelector('.lp-subtitle');
    if (cue && normalized(cue.textContent) && perceived(cue, root)) siteCaptionStatus = true;
  }
  return siteCaptionStatus === true;
}

function fixed2160p() {
  if (qualityChoice) return qualityChoice === '2160p';
  try {
    const value = JSON.parse(localStorage.getItem('cinejoy_player_local') || '{}').quality;
    return /^2160p?$/.test(String(value));
  } catch (_) { return false; }
}

function standardCaptions(mode, preferred) {
  const tracks = Array.from(mediaNode?.textTracks || []).filter(track => /^(?:subtitles|captions)$/i.test(track.kind));
  const available = tracks.filter(track => {
    if (!hebrewName.test(track.language) && !hebrewName.test(track.label)) return false;
    const element = Array.from(mediaNode.querySelectorAll('track')).find(node => node.track === track);
    return element?.readyState !== 3;
  });
  if (!available.length && !tracks.length) return failure('unavailable');
  const list = captionOptions(available, 'track', item => item.label || item.language);
  const active = list.find(item => item.node.mode === 'showing') || list.find(item => item.key === captionPick?.key);
  if (!list.length) return failure('noHebrew');
  const target = chooseCaption(list, active, mode, preferred);
  tracks.forEach(track => { track.mode = track === target.node ? 'showing' : 'disabled'; });
  return captionSuccess(target, list.length);
}

async function siteCaptions(opener, mode, preferred) {
  return useMenu(opener, async (choices, scope, identity) => {
    let options = await choices(node => hebrewName.test(label(node)));
    if (!current(identity)) return failure('stale');
    if (!options.length) return failure('noHebrew');
    const group = options.find(node => hebrewGroup.test(label(node)) && (/\d|external/i.test(label(node)) || !checked(node)));
    if (group && options.length === 1) {
      const languages = new Set(scope.querySelectorAll(selectionNodes));
      hebrewLoadUntil = Date.now() + 10_000;
      group.click();
      let files = await choices(node => {
        if (languages.has(node)) return false;
        if (node.parentElement?.closest('button.selectable-link,[role="option"],[role="menuitemradio"]')) return false;
        const name = label(node);
        if (!name || offName.test(name)) return false;
        if (node.matches('button.selectable-link,[role="option"],[role="menuitemradio"]') ||
            node.matches('button') && subtitleFile.test(name)) return true;
        return !node.querySelector(selectionNodes) &&
          !/^(?:back|go back|close.*|on|customize|upload.*|sync.*|settings|subtitles|captions|hebrew|עברית|חזרה|סגור)$/i.test(spoken(node));
      });
      if (!files.length && checked(group)) files = [group];
      options = files;
    }
    if (!current(identity)) return failure('stale');
    if (!options.length) return failure(group ? 'unavailable' : 'noHebrew');
    const list = captionOptions(options, 'site', captionFileName);
    const active = list.find(item => item.key === captionPick?.key) || list.find(item => checked(item.node));
    const target = chooseCaption(list, active, mode, preferred);
    if (!checked(target.node)) {
      hebrewLoadUntil = Date.now() + 10_000;
      target.node.click();
      await sleep(100);
    }
    if (!current(identity)) return failure('stale');
    siteCaptionStatus = true;
    siteCaptionTrackLabel = target.name;
    return captionSuccess(target, list.length);
  });
}

async function applyCaptions(mode, preferred) {
  if (mode === 'auto' && preferred?.startsWith('track:')) {
    const result = standardCaptions(mode, preferred);
    if (result.key === preferred) return result;
  }
  const opener = await availableOpener(captionName);
  if (opener) {
    const result = await siteCaptions(opener, mode, preferred);
    if (result.ok || result.reason === 'stale') return result;
  }
  return standardCaptions(mode, preferred);
}

function qualityLabel(node) {
  for (const value of [spoken(node), label(node)]) {
    if (/^(?:auto|automatic|אוטומטי)(?:\b|$)/i.test(value)) return 'Auto';
    if (/^(?:4\s*k|uhd|ultra\s*hd)(?:\b|$)|^3840\s*[x×]\s*2160/i.test(value)) return '2160p';
    const row = value.match(/^(\d{3,4})\s*p\b/i);
    if (row) return row[1] + 'p';
  }
  return '';
}

async function qualityOptions(requested) {
  return useMenu(await availableOpener(/^(?:settings|הגדרות)$/i), async (choices, scope, identity) => {
    const panels = await choices(node => /^(?:quality|איכות)(?:\s|$)/i.test(spoken(node)) ||
      /^(?:quality|איכות)(?:\s|$)/i.test(label(node)) || Boolean(qualityLabel(node)));
    if (!current(identity)) return failure('stale');
    const qualityButton = panels.find(node => /^(?:quality|איכות)(?:\s|$)/i.test(label(node)) && !qualityLabel(node)) ||
      panels.find(node => /^(?:quality|איכות)$/i.test(spoken(node)));
    if (qualityButton) qualityButton.click();
    const list = qualityButton ? await choices(node => Boolean(qualityLabel(node))) : panels;
    const levels = Array.from(new Set(list.map(qualityLabel).filter(Boolean)))
      .sort((a, b) => a === 'Auto' ? -1 : b === 'Auto' ? 1 : parseInt(b) - parseInt(a));
    if (!levels.length || !current(identity)) return failure('unavailable');
    const selected = list.find(node => qualityLabel(node) && checked(node));
    if (selected) qualityChoice = qualityLabel(selected);
    if (!requested) return {ok: true, levels, selected: qualityChoice};
    const target = list.find(node => qualityLabel(node) === requested);
    if (!target) return failure('unavailable');
    qualityRestore = {position: mediaNode.currentTime, paused: mediaNode.paused, until: Date.now() + 5500};
    target.click();
    qualityChoice = requested;
    await sleep(120);
    return location.href === identity[0] ? {ok: true, selected: requested} : failure('stale');
  });
}

async function serverOptions(requested) {
  const opener = await availableOpener(/^(?:servers|video servers|שרתים)$/i);
  return useMenu(opener, async (choices, scope, identity) => {
    const options = await choices(node => {
      const name = label(node);
      return /^[A-Z][A-Za-z0-9 -]{1,32}$/i.test(name) && !/^(?:server|servers|back|close|cancel|loading)$/i.test(name);
    });
    if (!current(identity) || !options.length) return failure('unavailable');
    const servers = [...new Set(options.map(label))];
    const selected = options.find(checked);
    if (!requested) return {ok: true, servers, selected: selected ? label(selected) : ''};
    const target = options.find(node => label(node) === requested);
    if (!target) return failure('unavailable');
    qualityChoice = '';
    captionPick = null;
    siteCaptionStatus = null;
    qualityRestore = {position: mediaNode.currentTime, paused: mediaNode.paused, until: Date.now() + 9000};
    target.click();
    return {ok: true};
  });
}

function episodeCard(node) {
  if (!node.matches('[role="button"][aria-label]') || !/^play\s/i.test(spoken(node))) return null;
  const match = label(node).match(/^S(\d+)\s*E(\d+)\b/i);
  return match ? {season: Number(match[1]), episode: Number(match[2]), node} : null;
}

async function discoverNextEpisode() {
  const match = location.pathname.match(episodePath);
  if (!match) return failure('next');
  const season = Number(match[2]);
  const episode = Number(match[3]);
  const opener = await availableOpener(/^(?:episodes|episode list|פרקים)$/i);
  return useMenu(opener, async (choices, scope, identity) => {
    const list = (await choices(node => Boolean(episodeCard(node)))).map(episodeCard);
    let target = list.find(item => item.season === season && item.episode === episode + 1);
    const link = linkedNext(scope);
    if (link) {
      nextHref = link;
      return {ok: true};
    }
    if (!target && list.some(item => item.season === season && item.episode === episode) &&
        !list.some(item => item.season === season && item.episode > episode)) {
      const selectSeason = scope.querySelector('[aria-label="Change season" i]');
      if (selectSeason && visible(selectSeason) && current(identity)) {
        selectSeason.click();
        const seasons = await choices(node => {
          const value = label(node).match(/^(?:S\d+\s+)?Season\s+(\d+)$/i);
          return Number(value?.[1]) === season + 1;
        });
        if (seasons.length && current(identity)) {
          seasons[0].click();
          const first = await choices(node => {
            const card = episodeCard(node);
            return card?.season === season + 1 && card.episode === 1;
          });
          if (first.length) target = episodeCard(first[0]);
        }
      }
    }
    if (!target || !current(identity)) return failure('next');
    // The site's playable card confirms both numbers. Use the same watch route as its catalog links.
    nextHref = new URL('/watch/tv/' + match[1] + '/' + target.season + '/' + target.episode, location.origin).href;
    return {ok: true};
  });
}

function refreshMedia() {
  if (nativeClock) return;
  if (resumeTo && Date.now() > resumeTo.until) {
    emit('result', {request: resumeTo.id, ...failure('unavailable')});
    resumeTo = null;
  }
  if (resumeTo && !mediaNode.seeking && mediaNode.readyState >= 1) {
    const request = resumeTo;
    resumeTo = null;
    if (seek(request.seconds)) {
      mediaNode.play().catch(() => {});
      emit('result', {request: request.id, ok: true});
    } else resumeTo = request;
  }
  if (qualityRestore && Date.now() > qualityRestore.until) qualityRestore = null;
  if (qualityRestore && qualityRestore.paused && !mediaNode.paused) mediaNode.pause();
  if (qualityRestore && !mediaNode.seeking && mediaNode.currentTime + 4 < qualityRestore.position) {
    const previous = qualityRestore;
    qualityRestore = null;
    if (seek(previous.position)) {
      if (!previous.paused) mediaNode.play().catch(() => {});
    } else qualityRestore = previous;
  }
}

function sync(event = '', force = false) {
  if (route !== location.href) resetPage();
  const found = videoOnPage();
  if (found !== mediaNode) bind(found);
  if (!mediaNode) {
    if (published !== 'none') {
      published = 'none';
      emit('browse');
    }
    return;
  }
  const hasPlayback = activeFrame || mediaNode.readyState >= 2;
  if (hasPlayback && !playbackFocus) {
    playbackFocus = true;
    navigation.clear();
    if (document.activeElement?.matches(actionable)) document.activeElement.blur();
  }
  if (originalControls && !mediaNode.paused) wakeSiteControls();
  hideOriginalTransport();
  const episode = episodePath.test(location.pathname);
  if (episode && !nextHref) nextHref = linkedNext(root) || linkedNext(document);
  refreshMedia();
  repairLoadedHebrew();
  const ranges = [];
  for (let index = 0; index < Math.min(mediaNode.seekable.length, 32); index++) {
    ranges.push([mediaNode.seekable.start(index), mediaNode.seekable.end(index)]);
  }
  const state = {
    player: String(serial), title: catalogTitle(), poster: posterUrl(), ready: mediaNode.readyState,
    position: positive(mediaNode.currentTime), duration: positive(mediaNode.duration), seekable: ranges,
    paused: mediaNode.paused, ended: mediaNode.ended, hasPlayback,
    width: mediaNode.videoWidth, height: mediaNode.videoHeight, quality: qualityChoice,
    captionsOn: captionsEnabled(),
    fixed2160p: fixed2160p(),
    nativeCaption: nativeCaptionText(),
    nextAvailable: episode && (!nextUnavailable || Boolean(activeNext() || nextHref)),
    prompt: episode && nextPrompt() ? 'next' : introPrompt() ? 'intro' : '',
  };
  const text = JSON.stringify(state);
  if (force || text !== published) {
    published = text;
    emit('watch', {...state, event});
  }
}

async function goNext() {
  const control = nextPrompt() || activeNext();
  if (control) {
    control.click();
    return true;
  }
  if (!nextHref) {
    const identity = sourceTag();
    const result = await perform(() => current(identity) ? discoverNextEpisode() : failure('stale'));
    if (!current(identity)) return false;
    if (result.reason === 'next') nextUnavailable = true;
  }
  if (!nextHref) return false;
  const link = Array.from(document.querySelectorAll('a[href]')).find(node => node.href === nextHref);
  if (link) link.click();
  else location.assign(nextHref);
  return true;
}

function closeSitePrompt() {
  const prompt = nextPrompt();
  if (!prompt) return false;
  const panel = prompt.closest('[role="dialog"],[aria-modal="true"],[data-next-episode-overlay],[class*="autoplay" i]') || prompt.parentElement;
  const cancel = buttons(panel).find(node => perceived(node, panel) && /^(?:cancel|stay|close|dismiss|ביטול|סגירה)(?:\s|$)/i.test(spoken(node)));
  if (!cancel) return false;
  cancel.click();
  return true;
}

host.onmessage = async event => {
  let data;
  try { data = JSON.parse(event.data); } catch (_) { return; }
  if (data.document !== documentId || data.page !== location.href) return;
  let result = {ok: true};
  const sendResult = () => data.request && emit('result', {request: data.request, ...result});
  switch (data.command) {
    case 'focus': navigation.initial(); break;
    case 'move': navigation.move(data.direction); break;
    case 'activate': result.editing = navigation.activate(); break;
    case 'back': result.handled = closeSitePrompt() || navigation.back(); break;
    case 'resume':
      if (!(data.seconds >= 0)) result = failure('unavailable');
      else {
        resumeTo = {seconds: data.seconds, until: Date.now() + 18_000, id: data.request};
        if (mediaNode) refreshMedia();
        return;
      }
      break;
    default:
      if (!mediaNode || (data.player && data.player !== String(serial))) {
        result = failure('stale');
        break;
      }
      switch (data.command) {
        case 'nativeStart':
          if (!nativeClock && !startNativeClock(data)) result = failure('unavailable');
          break;
        case 'nativeClock':
          updateNativeClock(data);
          return;
        case 'nativeStop':
          stopNativeClock();
          if (data.restoreSource) qualityRestore = {position: data.seconds, paused: data.paused, until: Date.now() + 7000};
          if (data.seconds >= 0) seek(data.seconds);
          if (data.paused === false) mediaNode.play().catch(() => {});
          break;
        case 'originalControls': {
          const request = ++originalRequest;
          if (data.open === true) {
            const identity = sourceTag();
            if (!toolbar?.isConnected) {
              wakeSiteControls();
              await sleep(100);
            }
            if (request !== originalRequest || !current(identity) || !setOriginalControls(true, data.native === true)) {
              result = failure('unavailable');
            }
          } else setOriginalControls(false);
          break;
        }
        case 'originalMove': {
          if (!originalControls) break;
          const item = navigation.target();
          if (item?.matches(seekSelector) && ['left', 'right'].includes(data.direction)) {
            seek(Math.max(0, Math.min(mediaNode.duration, mediaNode.currentTime + (data.direction === 'right' ? 10 : -10))));
          } else navigation.move(data.direction);
          break;
        }
        case 'originalActivate': if (originalControls) navigation.activate(); break;
        case 'prepareFullscreen':
          if (!armFullscreen()) result = failure('unavailable');
          break;
        case 'toggle': case 'play': case 'pause':
          qualityRestore = null;
          if (data.command === 'play' || (data.command === 'toggle' && mediaNode.paused)) {
            if (mediaNode.paused) result = await mediaNode.play().then(() => ({ok: true}), () => failure('play'));
          } else if (!mediaNode.paused) mediaNode.pause();
          break;
        case 'seek':
          qualityRestore = null;
          if (!seek(data.seconds)) result = failure('seek');
          break;
        case 'next': if (!(await goNext())) result = failure('next'); break;
        case 'prompt': if (!activatePrompt(data.action)) result = failure('unavailable'); break;
        case 'caption': {
          const identity = sourceTag();
          if (!['next', 'previous', 'auto'].includes(data.mode)) result = failure('unavailable');
          else result = await perform(async () => {
            if (!current(identity)) return failure('stale');
            if (data.mode === 'auto' && originalControls) return failure('unavailable');
            const scope = root;
            scope.setAttribute('data-cinejoy-tv-caption-task', '');
            try {
              const picked = await applyCaptions(data.mode, data.preferred);
              if (current(identity) && picked.ok && (data.mode !== 'auto' || !data.preferred)) rememberCaption(picked.key);
              return picked;
            } finally {
              scope.removeAttribute('data-cinejoy-tv-caption-task');
            }
          });
          break;
        }
        case 'qualities': case 'quality': {
          const identity = sourceTag();
          result = await perform(() => current(identity) ? qualityOptions(data.level) : failure('stale'));
          break;
        }
        case 'servers': case 'server': {
          const identity = sourceTag();
          result = await perform(() => current(identity) ? serverOptions(data.server) : failure('stale'));
          break;
        }
        default: result = failure('unavailable');
      }
  }
  sendResult();
  sync('', true);
};

function onDocument() {
  sync();
  setInterval(sync, 450);
}
if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', onDocument, {once: true});
else onDocument();
window.addEventListener('pagehide', () => mediaNode && sync('pagehide', true));
document.addEventListener('focusin', () => {
  if (navigation.editing()) emit('editingStarted');
});
document.addEventListener('click', event => {
  const option = event.target?.closest?.(selectionNodes);
  if (!option || !root?.contains(option) || !offName.test(label(option))) return;
  const panel = option.closest('[role="menu"],[role="dialog"],[role="listbox"]');
  if (!panel || !buttons(panel).some(node => hebrewName.test(label(node)) || /^English(?:\s|$)/i.test(label(node)))) return;
  captionPick = null;
  siteCaptionStatus = false;
  siteCaptionTrackLabel = '';
}, true);
document.addEventListener('focusout', () => {
  queueMicrotask(() => { if (!navigation.editing()) emit('editingEnded'); });
});
