// 앱 안 브라우저의 모든 프레임에서 돈다. 재생되는 미디어 주소와 DRM 재생 요청만 앱에 알리고, 재생은 건드리지 않는다.
(() => {
  const app = window.mtMedia;
  if (!app || window.mtProbe) return;
  Object.defineProperty(window, 'mtProbe', { value: true });
  const send = (m) => { try { app.postMessage(JSON.stringify(m)); } catch {} };

  const played = (e) => {
    const v = e.target;
    if (!(v instanceof HTMLMediaElement) || !/^https?:/.test(v.currentSrc)) return;
    send({ type: 'media', url: v.currentSrc, duration: Number.isFinite(v.duration) ? v.duration : 0 });
  };
  for (const name of ['loadedmetadata', 'playing']) document.addEventListener(name, played, true);

  // 확장자가 없는 HLS·DASH 목록은 응답 형식으로만 알 수 있다
  const manifest = (url, type) => {
    if (/mpegurl|dash\+xml/i.test(type || '')) send({ type: 'manifest', url, mime: type });
  };
  const open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function () {
    this.addEventListener('load', () => manifest(this.responseURL, this.getResponseHeader('content-type')), { once: true });
    return open.apply(this, arguments);
  };
  const orig = window.fetch;
  window.fetch = function () {
    const p = orig.apply(this, arguments);
    p.then((r) => manifest(r.url, r.headers.get('content-type')), () => {});
    return p;
  };

  const eme = navigator.requestMediaKeySystemAccess;
  if (eme) {
    navigator.requestMediaKeySystemAccess = function (keySystem) {
      send({ type: 'drm', system: String(keySystem).slice(0, 64) });
      return eme.apply(this, arguments);
    };
  }
})();
