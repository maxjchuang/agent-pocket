#!/usr/bin/env node
// Send a message to a thread already open in the ChatGPT / Codex desktop app over its local CDP port.
// Usage: node codex_desktop_send.mjs <threadId> <base64Message>
// Needs ChatGPT started with: --remote-debugging-port=9222

const PORT = process.env.CODEX_DESKTOP_CDP_PORT || '9222'
const threadArg = process.argv[2] || ''
const b64 = process.argv[3] || ''
if (!threadArg || !b64) {
  console.log(JSON.stringify({ ok: false, error: 'usage: codex_desktop_send.mjs <threadId> <base64Message>' }))
  process.exit(2)
}
const message = Buffer.from(b64, 'base64').toString('utf8')
const bare = threadArg.replace(/^local:/, '')
const candidates = [...new Set([threadArg, bare, 'local:' + bare])]
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const norm = (x) => String(x || '').replace(/^local:/, '')
const isTarget = (x) => norm(x) === bare

async function findTarget() {
  const errors = []
  for (const host of ['[::1]', '127.0.0.1']) {
    try {
      const res = await fetch(`http://${host}:${PORT}/json/list`, { signal: AbortSignal.timeout(3000) })
      if (!res.ok) { errors.push(`${host} HTTP ${res.status}`); continue }
      const list = await res.json()
      const t = list.find((x) => x.type === 'page' && x.url === 'app://-/index.html')
      if (t) return t
      errors.push(`${host}: no app page`)
    } catch (e) { errors.push(`${host}: ${e.message}`) }
  }
  throw new Error(`ChatGPT 桌面版没有开启调试端口 ${PORT}（${errors.join('; ')}）。请用 --remote-debugging-port=${PORT} 重新启动 ChatGPT。`)
}

async function main() {
  const target = await findTarget()
  const ws = new WebSocket(target.webSocketDebuggerUrl)
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true })
    ws.addEventListener('error', () => reject(new Error('CDP 连接失败')), { once: true })
  })
  let seq = 0
  const pending = new Map()
  ws.addEventListener('message', (ev) => {
    let m
    try { m = JSON.parse(typeof ev.data === 'string' ? ev.data : Buffer.from(ev.data).toString()) } catch (_) { return }
    if (m.id && pending.has(m.id)) {
      const p = pending.get(m.id); pending.delete(m.id)
      if (m.error) p.reject(new Error(m.error.message || 'CDP error')); else p.resolve(m.result)
    }
  })
  const cdp = (method, params = {}) => new Promise((resolve, reject) => {
    const id = ++seq; pending.set(id, { resolve, reject })
    ws.send(JSON.stringify({ id, method, params }))
  })
  const evaluate = async (expression) => {
    const r = await cdp('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true })
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text || 'evaluate failed')
    return r.result?.value
  }

  const STATE_EXPR = `(() => {
    const rows = [...document.querySelectorAll('[data-app-action-sidebar-thread-row]')];
    const row = rows.find(r => r.getAttribute('data-app-action-sidebar-thread-selected') === 'true' || r.getAttribute('aria-current') === 'page');
    const composer = document.querySelector('[data-codex-composer="true"][contenteditable="true"]');
    const ann = document.querySelector('[data-response-annotation-conversation]');
    const main = document.querySelector('main');
    return {
      selected: row ? row.getAttribute('data-app-action-sidebar-thread-id') : '',
      conversation: ann ? (ann.getAttribute('data-response-annotation-conversation') || '') : '',
      composer: !!composer,
      draft: composer ? (composer.textContent || '').trim() : '',
      stop: !!document.querySelector('main button[aria-label="Stop"]'),
      loading: !!(main && (main.innerText || '').includes('Loading task…')),
      title: document.title
    };
  })()`

  let st = await evaluate(STATE_EXPR)
  if (!(isTarget(st.selected) || isTarget(st.conversation))) {
    const openExpr = `(() => {
      const cands = ${JSON.stringify(candidates)};
      const rows = [...document.querySelectorAll('[data-app-action-sidebar-thread-row]')];
      const row = rows.find(el => cands.includes(el.getAttribute('data-app-action-sidebar-thread-id') || ''));
      if (row) { row.click(); return { ok: true, via: 'click' }; }
      return { ok: false, error: 'thread-not-found' };
    })()`
    let opened = await evaluate(openExpr)
    if (!opened?.ok) {
      // Desktop uses a memory router: walk the React fiber tree to find the router and navigate.
      const navExpr = `(async () => {
        const root = window.__codexRoot?._internalRoot?.current;
        const queue = [root]; let scanned = 0;
        while (queue.length && scanned++ < 10000) {
          const fiber = queue.shift(); if (!fiber) continue;
          const router = fiber.memoizedProps?.router;
          if (router?.navigate && router?.state?.location) {
            await router.navigate(${JSON.stringify(`/local/${bare}`)});
            return { ok: true, via: 'router' };
          }
          if (fiber.child) queue.push(fiber.child);
          if (fiber.sibling) queue.push(fiber.sibling);
        }
        return { ok: false, error: 'router-not-found' };
      })()`
      opened = await evaluate(navExpr)
    }
    if (!opened?.ok) throw new Error(`在桌面版打开会话失败：${opened?.error || 'unknown'}`)
    const deadline = Date.now() + 30000
    let ready = false
    while (Date.now() < deadline) {
      await sleep(250)
      st = await evaluate(STATE_EXPR)
      if ((isTarget(st.selected) || isTarget(st.conversation)) && st.composer && !st.loading) { ready = true; break }
    }
    if (!ready) throw new Error('等待桌面版会话加载超时（30s）')
  } else {
    // Already selected, but wait for any loading to finish / composer to exist.
    const deadline = Date.now() + 15000
    while (Date.now() < deadline && (!st.composer || st.loading)) {
      await sleep(250); st = await evaluate(STATE_EXPR)
    }
  }
  if (!st.composer) throw new Error('桌面版找不到输入框（会话可能没加载完）')

  const FOCUS_EXPR = `(() => {
    const composer = document.querySelector('[data-codex-composer="true"][contenteditable="true"]');
    if (!composer) return { ok: false, error: 'composer-not-found' };
    if ((composer.textContent || '').trim()) return { ok: false, error: 'composer-has-draft' };
    if (document.querySelector('main button[aria-label="Stop"]')) return { ok: false, error: 'reply-in-progress' };
    composer.focus();
    return { ok: true };
  })()`
  const focused = await evaluate(FOCUS_EXPR)
  if (!focused?.ok) {
    const map = {
      'composer-has-draft': '桌面版输入框里已有草稿，请先在电脑上清空或发送',
      'reply-in-progress': '桌面版当前正在回复，等它结束后再试',
      'composer-not-found': '桌面版找不到输入框（会话可能没加载完）',
    }
    throw new Error(map[focused?.error] || `桌面版输入框不可用：${focused?.error || 'unknown'}`)
  }
  await cdp('Input.insertText', { text: message })
  await sleep(120)
  const base = { windowsVirtualKeyCode: 13, code: 'Enter', key: 'Enter', text: '\r', unmodifiedText: '\r' }
  await cdp('Input.dispatchKeyEvent', { type: 'rawKeyDown', ...base })
  await cdp('Input.dispatchKeyEvent', { type: 'keyUp', ...base })
  const confirmDeadline = Date.now() + 3000
  let cleared = false
  while (Date.now() < confirmDeadline) {
    await sleep(100)
    const s = await evaluate(STATE_EXPR)
    if (!s.draft) { cleared = true; break }
  }
  if (!cleared) throw new Error('桌面版输入框没有清空，消息可能没发出去')
  console.log(JSON.stringify({ ok: true, via: 'desktop-cdp', threadId: bare }))
  ws.close()
}

main().catch((e) => {
  console.log(JSON.stringify({ ok: false, error: e?.message || String(e) }))
  process.exit(1)
})
