const strictSubtitleUtf8 = new TextDecoder('utf-8', {fatal: true});
const latinSubtitleBytes = new Map(Array.from(new TextDecoder('windows-1252').decode(
  Uint8Array.from({length: 32}, (_, index) => index + 0x80)),
(char, index) => [char, index + 0x80]));

function isHebrewMisreadAsLatin(text) {
  const damagedWords = text.match(/[à-ú]{2,}/g) || [];
  const damaged = damagedWords.reduce((count, word) => count + word.length, 0);
  const hebrew = (text.match(/[א-ת]/g) || []).length;
  const letters = (text.match(/\p{L}/gu) || []).length;
  return damagedWords.length >= 4 && damaged >= 16 && hebrew <= damaged / 8 && damaged * 2 >= letters;
}

function repairHebrewSubtitle(text, latin = isHebrewMisreadAsLatin(text)) {
  // Some providers pass Hebrew bytes through a Latin decoder before making WebVTT.
  const repaired = text.replace(/(?:×[\u0080-\u00bf\u0152\u0153\u0160\u0161\u0178\u017d\u017e\u0192\u02c6\u02dc\u2013-\u203a\u20ac\u2122]){2,}/g, run => {
    try {
      const decoded = strictSubtitleUtf8.decode(Uint8Array.from(run, char => latinSubtitleBytes.get(char) ?? char.charCodeAt(0)));
      return /^[א-ת\u0591-\u05bd]+$/.test(decoded) ? decoded : run;
    } catch (_) { return run; }
  });
  return latin ? repaired.replace(/[à-ú]/g, char => String.fromCharCode(char.charCodeAt(0) + 0x04f0)) : repaired;
}

function subtitleDecoder(shouldRepairHebrew) {
  const readText = Response.prototype.text;

  function decode(bytes, contentType, hebrew) {
    let text;
    const [a, b] = bytes;
    if (a === 0xff && b === 0xfe || a === 0xfe && b === 0xff) {
      text = new TextDecoder(a === 0xff ? 'utf-16le' : 'utf-16be').decode(bytes);
    } else {
      try { text = strictSubtitleUtf8.decode(bytes); }
      catch (_) {
        const declaredHebrew = /charset\s*=\s*["']?(?:windows-1255|iso-8859-8)/i.test(contentType);
        text = new TextDecoder(hebrew || declaredHebrew ? 'windows-1255' : 'utf-8').decode(bytes);
      }
    }
    return hebrew ? repairHebrewSubtitle(text) : text;
  }

  Response.prototype.text = function() {
    const contentType = this.headers.get('content-type') || '';
    const timedText = /^text\/vtt\b/i.test(contentType) || /\.(?:srt|vtt|ass|ssa|sub)(?:[?#]|$)/i.test(this.url);
    if (!timedText || Number(this.headers.get('content-length')) > 2_000_000) return readText.call(this);
    const hebrew = shouldRepairHebrew();
    if (hebrew === null) return readText.call(this);
    return this.arrayBuffer().then(buffer => decode(new Uint8Array(buffer), contentType, hebrew));
  };
}
