((stem) => {
  if (location.hostname !== 'colab.research.google.com' || !location.pathname.endsWith('/MediaTranscriber.ipynb')) return 'other';
  const account = document.querySelector('#gb');
  // 휴대폰 폭에서는 「모두 실행」 버튼이 없다. 코드 셀이 하나뿐일 때만 그 셀의 실행 버튼을 쓴다.
  const cells = document.querySelectorAll('.cell.code .cell-execution-container colab-run-button');
  const button = document.querySelector('colab-notebook-toolbar-run-button')?.shadowRoot?.querySelector('#toolbar-run-button')
    ?? (cells.length === 1 ? cells[0].shadowRoot?.querySelector('#run-button') : null);
  if (!account || !button || !document.querySelector('.cell')) return 'loading';
  if (account.querySelector('a[href*="ServiceLogin"]')) return 'login';
  // GPU 를 돌려주는 중이면 기다리고, 돌려준 페이지는 새로 열어서 쓴다
  if (window.mt && window.mt.ran !== stem) {
    if (window.mt.released === 'asked') return 'connecting';
    if (window.mt.released === 'ok') return 'stale';
  }
  const dialogs = [...document.querySelectorAll('md-dialog[open], mwc-dialog[open]')];
  if (dialogs.length) {
    // 실행하기도 전에 떠 있으면 이전 변환이 남긴 창이다. 앱이 페이지를 새로 연다.
    if (window.mt?.ran !== stem) return 'stale';
    // 사용량 제한으로 GPU 를 못 받으면 노트북이 돌지 않으므로 이유를 알리고 끝낸다
    const read = (node) => node.nodeType === Node.TEXT_NODE ? node.data
      : [node.getAttribute?.('heading') ?? '', ...[...(node.shadowRoot?.childNodes ?? []), ...node.childNodes].map(read)].join(' ');
    if (/GPU 백엔드에 연결할 수 없|사용량 제한으로 인해 GPU|cannot connect to GPU backend|connect to a GPU due to usage limits/i
      .test(dialogs.map(read).join(' ').replace(/\s+/g, ' '))) return 'nogpu';
    // 앱이 실행한 노트북이 GitHub 에서 왔다는 경고만 넘긴다. 다른 창은 사용자가 판단한다.
    const [dialog] = dialogs;
    const mt = window.mt;
    const source = NOTEBOOK.replace('https://colab.research.google.com/github/', 'https://github.com/');
    const ours = dialogs.length === 1 && mt?.ran === stem && location.href.startsWith(NOTEBOOK)
      && dialog.querySelector('#external-notebook-authored-dialog a')?.href === source;
    const ok = ours && dialog.querySelector('[slot=actions] [value=ok]');
    if (!ok) return 'confirm';
    // 열리는 중에는 눌러도 무시되므로 잠깐 두었다가 누르고, 남아 있으면 몇 번 더 누른다
    if (mt.warned !== stem) Object.assign(mt, { warned: stem, warnedAt: Date.now(), clicks: 0 });
    if (Date.now() - mt.warnedAt < 1000) return 'running';
    if (++mt.clicks > 5) return 'confirm';
    ok.click();
    return 'running';
  }
  const kernel = window.colab?.global?.notebook?.kernel;
  const state = String(kernel?.getState?.() ?? 'unknown');
  const now = Date.now();
  const mt = window.mt ??= { state: '', since: now, tries: 0 };
  if (mt.state !== state) { mt.state = state; mt.since = now; }
  const busy = state === 'busy';
  if (mt.ran === stem) {
    if (busy) mt.worked = true;
    if (busy || state === 'unknown') return 'running';
    if (!['connected', 'kernel idle'].includes(state)) return 'connecting';
    return mt.worked && now - mt.since > 5000 ? 'ended' : 'running';
  }
  if (mt.next !== stem) { mt.next = stem; mt.seen = now; }
  if (busy) {
    if (now - mt.seen < 3000) return 'connecting'; // 바로 앞 변환이 마무리되는 중일 수 있다
    if (!mt.asked || now - mt.asked > 5000) {
      mt.asked = now;
      if (++mt.tries <= 3) kernel.interrupt(); else kernel.restart();
    }
    return 'clearing';
  }
  if (!['connect', 'connected', 'kernel idle', 'unknown'].includes(state)) return 'connecting';
  if (now - mt.since < 3000) return mt.tries ? 'clearing' : 'connecting';
  Object.assign(mt, { ran: stem, worked: false, tries: 0, asked: 0 });
  button.click();
  return 'running';
})(STEM)
