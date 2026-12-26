'use strict';
(() => {
  const byId = id => document.getElementById(id);
  const button = byId('approve');
  const cancel = byId('cancel');
  const ticket = location.hash.slice(1);
  const query = new URLSearchParams(location.search);
  // Do not keep the QR ticket, authorization code or state in history.
  history.replaceState(null, '', location.pathname);
  function show(title, hint) {
    byId('title').textContent = title;
    byId('hint').textContent = hint;
  }
  function finish(title, hint) {
    byId('details').hidden = byId('actions').hidden = true;
    show(title, hint);
  }
  async function post(action, body) {
    const csrf = document.cookie.split(';').map(s => s.trim()).find(s => s.startsWith('norman-user-csrf='));
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 15000);
    try {
      const response = await fetch('/api/v1/auth/wechat/h5/staff/' + action, {
        method: 'POST', credentials: 'same-origin', redirect: 'error', cache: 'no-store',
        headers: {'Content-Type':'application/json', 'X-Session-Audience':'user', 'X-Client-Type':'h5',
          ...(csrf ? {'X-CSRF-Token': csrf.split('=')[1]} : {})},
        signal: controller.signal, body: JSON.stringify(body)
      });
      const result = await response.json();
      if (!response.ok || result.code !== 0) throw new Error(result.message || '请刷新二维码后重试');
      return result.data;
    } finally { clearTimeout(timer); }
  }

  async function start() {
    if (!/MicroMessenger/i.test(navigator.userAgent)) {
      return finish('请使用微信扫一扫', '请在电脑上打开管理后台，用微信扫描登录或绑定二维码。');
    }
    if (query.has('state')) {
      const state = query.get('state'), code = query.get('code');
      if (!code || code === 'authdeny') return finish('授权已取消', '请返回电脑重新扫码。');
      const result = await post('identify', {state, code});
      const official = result.workspace === 'official';
      if (official) document.documentElement.style.setProperty('--accent', '#f0c975');
      const login = result.operation === '登录';
      show(login ? (official ? '登录官方工作站' : '登录俱乐部管理后台') : result.operation,
        login ? '请核对登录设备和域名。若非本人操作，请取消登录。' : '请确认这是你本人的管理账号。请勿向任何人提供配对码。');
      for (const field of ['account', 'club', 'host', 'device']) byId(field).textContent = result[field];
      button.textContent = '确认' + result.operation;
      byId('details').hidden = byId('actions').hidden = false;

      async function decide(approve) {
        if (button.disabled) return;
        button.disabled = cancel.disabled = true;
        (approve ? button : cancel).textContent = '处理中…';
        try {
          const response = await post('decision', {proof: result.proof, approve});
          if (!approve) return finish('已取消', '可以关闭此页面。');
          if (login) return finish('已确认登录', '请返回电脑查看登录结果。');
          finish('请在电脑输入配对码', '在发起绑定的页面完成配对。请勿转发或截图分享。');
          byId('pairing').textContent = response.pairingCode;
          byId('pairing').hidden = false;
        } catch (e) { fail(e); }
      }
      button.onclick = () => decide(true);
      cancel.onclick = () => decide(false);
      return;
    }
    if (!/^[A-Za-z0-9_-]{43}$/.test(ticket)) return finish('二维码已失效', '请在电脑上刷新二维码后重新扫描。');
    const {url} = await post('authorize', {ticket});
    const target = new URL(url);
    if (target.origin !== 'https://open.weixin.qq.com' || target.pathname !== '/connect/oauth2/authorize'
        || target.searchParams.get('redirect_uri') !== location.origin + location.pathname
        || target.searchParams.get('scope') !== 'snsapi_base') throw new Error('微信授权地址无效');
    location.replace(target.href);
  }
  function fail(error) {
    finish('操作未完成', error instanceof TypeError || error instanceof SyntaxError || error.name === 'AbortError'
      ? '连接中断，请返回电脑核对结果后重试。' : error.message);
  }
  window.addEventListener('pageshow', event => {
    if (event.persisted) {
      byId('pairing').textContent = '';
      byId('pairing').hidden = true;
      finish('请重新扫码', '请返回电脑核对操作结果。');
    }
  });
  start().catch(fail);
})();
