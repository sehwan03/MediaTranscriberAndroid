// 앱이 실행한 노트북을 멈추고 GPU 런타임을 Colab 에 돌려준다. 붙잡고 있으면 무료 사용량이 줄 수 있다.
((force, waitMs) => {
  const mt = window.mt;
  const kernel = window.colab?.global?.notebook?.kernel;
  if (!mt?.ran || !kernel) return 'none';
  const busy = kernel.getState?.() === 'busy';
  // 끝난 지 한참 뒤에 돌고 있으면 다른 기기(Windows 앱 등)가 쓰는 중이다
  if (busy && !force) return 'busy';
  mt.ran = null;
  mt.released = '';
  if (busy) kernel.interrupt();
  const until = Date.now() + waitMs;
  const token = mt.token = {};
  const settle = (result) => { if (mt.token === token && mt.released === 'asked') mt.released = result; };
  const go = () => {
    if (mt.token !== token || mt.ran) return; // 새 변환이 시작됐다
    if (kernel.getEndpoint?.()) {
      mt.released = 'asked';
      setTimeout(() => settle('failed'), 15000);
      try {
        Promise.resolve(kernel.unassignCurrentVm({ skipConfirm: true })).then(() => settle('ok'), () => settle('failed'));
      } catch { settle('failed'); }
    } else if (Date.now() < until) setTimeout(go, 500); // 연결 중에 취소하면 곧 GPU 가 배정될 수 있다
  };
  go();
  return mt.released || 'waiting';
})(FORCE, 60000)
