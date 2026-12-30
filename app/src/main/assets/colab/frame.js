// 노트북 출력 영역(*.googleusercontent.com)에서 돈다.
// 업로드 칸이 나오면 앱에서 음성을 받아 넣고, 노트북이 내려주는 TXT 는 앱으로 넘긴다.
(() => {
  const app = window.mtApp;
  if (!app || window.mtFrame || !location.hostname.endsWith('.googleusercontent.com')) return;
  window.mtFrame = true;
  let input = null, file = null, percent = -1;

  app.onmessage = ({ data }) => {
    if (typeof data !== 'string') { file?.parts.push(data); return; }
    const m = JSON.parse(data);
    if (m.type === 'begin') file = { name: m.name, mime: m.mime, size: m.size, parts: [] };
    if (m.type === 'chunk' && file) file.parts.push(Uint8Array.from(atob(m.data), (c) => c.charCodeAt(0)));
    if (m.type === 'end' && file && input) {
      const f = new File(file.parts, file.name, { type: file.mime });
      const ok = f.size === file.size;
      file = null;
      if (ok) {
        const dt = new DataTransfer();
        dt.items.add(f);
        input.files = dt.files;
        input.dispatchEvent(new Event('change', { bubbles: true }));
      }
      app.postMessage(JSON.stringify({ type: 'uploaded', ok }));
      if (ok) percent = 0;
    }
  };

  // 노트북은 변환하면서 "30%" 처럼 한 줄에 진행률만 찍는다
  setInterval(() => {
    if (percent < 0) return;
    const last = [...document.body.textContent.matchAll(/^[ \t]*(\d{1,3})%[ \t]*$/gm)].pop();
    if (!last || +last[1] <= percent) return;
    percent = +last[1];
    app.postMessage(JSON.stringify({ type: 'progress', percent }));
  }, 1000);

  setInterval(() => {
    // files.upload() 의 input 은 id 가 files- 로 시작한다. 버튼마다 한 번만 넣는다.
    const next = document.querySelector('input[type=file][id^="files-"]:not(:disabled):not([data-mt-seen])');
    if (!next) return;
    next.dataset.mtSeen = '1';
    input = next;
    app.postMessage(JSON.stringify({ type: 'ready' }));
  }, 500);

  // files.download() 는 blob 주소를 가진 <a download> 를 누른다. WebView 는 blob 을 내려받지 못하므로 내용을 읽어 넘긴다.
  const blobs = new Map();
  const create = URL.createObjectURL;
  URL.createObjectURL = function (b) {
    const url = create.call(URL, b);
    if (b instanceof Blob) {
      blobs.set(url, b);
      if (blobs.size > 8) blobs.delete(blobs.keys().next().value);
    }
    return url;
  };
  const take = (a) => {
    if (!a.download || !a.href.startsWith('blob:') || !a.download.endsWith('.txt')) return false;
    const [name, url] = [a.download, a.href];
    (blobs.has(url) ? Promise.resolve(blobs.get(url)) : fetch(url).then((r) => r.blob()))
      .then((b) => (b.size > 50 * 1024 * 1024 ? Promise.reject() : b.text()))
      .then((text) => app.postMessage(JSON.stringify({ type: 'result', name, url, text })))
      .catch(() => app.postMessage(JSON.stringify({ type: 'result-failed' })));
    return true;
  };
  const click = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () { if (!take(this)) click.call(this); };
  document.addEventListener('click', (e) => {
    const a = e.target?.closest?.('a[download]');
    if (a && take(a)) e.preventDefault();
  }, true);
})();
