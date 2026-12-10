const actionable = 'a[href],button,input:not([type="hidden"]),textarea,select,[contenteditable="true"],[role="button"],[role="tab"],[role="option"],[role="menuitem"],[role="menuitemradio"],[tabindex]:not([tabindex="-1"])';
const editorSelector = 'input:not([type="checkbox"]):not([type="radio"]):not([type="button"]):not([type="submit"]):not([type="range"]),textarea,[contenteditable="true"]';
const normalized = value => String(value || '').replace(/\s+/g, ' ').trim();
const spoken = element => normalized(element.getAttribute('aria-label') || element.title || element.innerText || element.textContent);
const enabled = element => !element.disabled && element.getAttribute('aria-disabled') !== 'true' &&
  !element.closest('[hidden],[inert],[aria-hidden="true"]');
function visible(element) {
  if (!enabled(element) || !element.getClientRects().length) return false;
  const style = getComputedStyle(element);
  return style.visibility === 'visible' && style.display !== 'none';
}
function perceived(element, root) {
  if (!visible(element)) return false;
  for (let node = element; node && node !== root; node = node.parentElement) {
    if (Number(getComputedStyle(node).opacity) === 0) return false;
  }
  return true;
}
const buttons = root => Array.from(root.querySelectorAll('button,[role="button"],[role="menuitem"],[role="menuitemradio"],[role="option"],a[href]'));

const navigation = (() => {
  let selected = null;
  let restored = '';
  let playbackCandidates = null;
  const remembered = 'cinejoy-tv:focus';
  const focusMap = (() => {
    try { return JSON.parse(sessionStorage.getItem(remembered) || '{}') || {}; }
    catch (_) { return {}; }
  })();
  const style = document.createElement('style');
  style.textContent = '[data-cinejoy-tv-focus]{outline:3px solid #ffcc79!important;outline-offset:-3px!important;box-shadow:0 0 0 1px #111,0 0 16px #1b1309!important;scroll-margin:14px!important}';
  const attach = () => (document.head || document.documentElement)?.append(style);
  if (document.documentElement) attach();
  else document.addEventListener('DOMContentLoaded', attach, {once: true});
  function dialog() {
    return Array.from(document.querySelectorAll('[aria-modal="true"],[role="dialog"],dialog[open]')).filter(element =>
      visible(element) && element.querySelector(actionable)).at(-1);
  }
  function candidates() {
    if (playbackCandidates) return playbackCandidates();
    return Array.from((dialog() || document).querySelectorAll(actionable)).filter(element => {
      if (!visible(element) || element.closest('[data-cinejoy-tv-quiet]')) return false;
      const parent = element.parentElement?.closest('a[href],button,[role="button"]');
      if (parent && !element.matches(editorSelector)) return false;
      const box = element.getBoundingClientRect();
      return box.width >= 8 && box.height >= 8 && !element.classList.contains('sr-only');
    });
  }
  function identity(element) {
    const link = element.getAttribute('href') || '';
    const label = spoken(element).slice(0, 140);
    return [link, element.id || '', element.getAttribute('name') || '', label].join('\n');
  }
  function capture(element) {
    const key = identity(element);
    if (!key.trim()) return;
    const page = location.pathname + location.search;
    delete focusMap[page];
    focusMap[page] = {key, y: scrollY, x: scrollX};
    const keys = Object.keys(focusMap);
    if (keys.length > 24) delete focusMap[keys[0]];
    try { sessionStorage.setItem(remembered, JSON.stringify(focusMap)); } catch (_) {}
  }
  function select(element, save = true) {
    if (!element) return false;
    selected?.removeAttribute('data-cinejoy-tv-focus');
    selected = element;
    element.setAttribute('data-cinejoy-tv-focus', '');
    if (element.matches(editorSelector)) {
      if (document.activeElement !== element && document.activeElement?.matches(editorSelector)) document.activeElement.blur();
    } else {
      if (element.tabIndex < 0 && !playbackCandidates) element.tabIndex = 0;
      element.focus({preventScroll: true});
    }
    element.scrollIntoView({block: 'nearest', inline: 'nearest', behavior: 'instant'});
    if (save && !playbackCandidates) capture(element);
    return true;
  }
  function initial() {
    if (playbackCandidates) {
      const all = candidates();
      return all.includes(selected) || select(all[0], false);
    }
    if (selected?.isConnected && visible(selected) && (!dialog() || dialog().contains(selected))) return true;
    const all = candidates();
    const page = location.pathname + location.search;
    if (restored !== page && focusMap[page]) {
      const saved = focusMap[page];
      const item = all.find(element => identity(element) === saved.key);
      if (item) {
        restored = page;
        scrollTo(saved.x, saved.y);
        return select(item, false);
      }
    }
    const nowOnScreen = all.filter(element => {
      const box = element.getBoundingClientRect();
      return box.bottom > 0 && box.top < innerHeight && box.right > 0 && box.left < innerWidth;
    });
    return select(nowOnScreen[0] || all[0], false);
  }
  function move(direction) {
    if (!initial()) return;
    const from = selected.getBoundingClientRect();
    const horizontal = direction === 'left' || direction === 'right';
    const sign = direction === 'left' || direction === 'up' ? -1 : 1;
    const axis = box => horizontal ? (box.left + box.right) / 2 : (box.top + box.bottom) / 2;
    const cross = box => horizontal ? (box.top + box.bottom) / 2 : (box.left + box.right) / 2;
    const overlaps = box => horizontal
      ? box.bottom - 3 > from.top && from.bottom - 3 > box.top
      : box.right - 3 > from.left && from.right - 3 > box.left;
    let best = null;
    let score = Infinity;
    for (const element of candidates()) {
      if (element === selected) continue;
      const box = element.getBoundingClientRect();
      const distance = (axis(box) - axis(from)) * sign;
      if (distance < 7) continue;
      if (horizontal && (!overlaps(box) || Math.abs(cross(box) - cross(from)) > Math.max(from.height, box.height) * 0.65)) continue;
      const value = distance + Math.abs(cross(box) - cross(from)) * (overlaps(box) ? .35 : 1.7) +
        (overlaps(box) ? 0 : 40);
      if (value < score) {
        best = element;
        score = value;
      }
    }
    if (best) select(best);
    else if (!horizontal && !playbackCandidates) {
      scrollBy({top: sign * innerHeight * 0.52, behavior: 'instant'});
      capture(selected);
    }
  }
  function activate() {
    if (!initial()) return false;
    if (!playbackCandidates) capture(selected);
    if (selected.matches(editorSelector)) {
      selected.focus();
      selected.click();
      return document.activeElement === selected;
    }
    selected.click();
    return false;
  }
  function back() {
    if (document.activeElement?.matches(editorSelector)) {
      document.activeElement.blur();
      return true;
    }
    const modal = dialog();
    const close = modal && buttons(modal).find(element => visible(element) &&
      /^(?:close|close .+|dismiss|cancel|back|סגור|סגירה|ביטול|חזרה)$/i.test(spoken(element)));
    if (!close) return false;
    close.click();
    return true;
  }
  function clear() {
    if (selected) selected.removeAttribute('data-cinejoy-tv-focus');
    selected = null;
    restored = '';
  }
  function playbackScope(candidates, preferred) {
    clear();
    playbackCandidates = candidates;
    if (preferred) select(preferred, false);
  }
  return {initial, move, activate, back, clear, playbackScope, target: () => selected,
    editing: () => !!document.activeElement?.matches(editorSelector)};
})();
