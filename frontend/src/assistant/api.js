// 乘客页面用到的接口。身份是游客登录拿到的 token，存在浏览器里，刷新后还是同一个乘客
const BASE = '/api'
const TOKEN_KEY = 'ride.passenger.token'

export class ApiError extends Error {
  constructor(code, message) { super(message); this.code = code }
}

let token = read(TOKEN_KEY)
let signingIn = null

function read(key) { try { return localStorage.getItem(key) } catch { return null } }
function write(key, value) { try { localStorage.setItem(key, value) } catch { /* 无痕模式可能不让存，这次打开期间照样能用 */ } }

// 同时有几个请求都发现没登录时，只登录一次
function signIn() {
  signingIn ??= fetch(`${BASE}/auth/guest`, { method: 'POST' })
    .then(unwrap)
    .then((d) => { token = d.token; write(TOKEN_KEY, token) })
    .finally(() => { signingIn = null })
  return signingIn
}

async function unwrap(res) {
  let body = null
  try { body = await res.json() } catch { /* 不是 JSON：多半是后端没起来，网关返回了错误页 */ }
  if (body?.code === 0) return body.data
  throw new ApiError(body?.code ?? res.status, body?.message ?? '连不上服务器，请稍后再试')
}

async function send(path, options = {}, retried = false) {
  if (!token) await signIn()
  let res
  try {
    res = await fetch(BASE + path, {
      ...options,
      headers: {
        Authorization: `Bearer ${token}`,
        ...(options.body ? { 'Content-Type': 'application/json' } : {}),
      },
    })
  } catch (e) {
    if (e.name === 'AbortError') throw e
    throw new ApiError(0, '网络好像断了，请检查后再试')
  }
  // token 过期：换一个新游客身份，再试一次
  if (res.status === 401 && !retried) {
    token = null
    await signIn()
    return send(path, options, true)
  }
  return res
}

const get = (path) => send(path).then(unwrap)
const post = (path, body) => send(path, { method: 'POST', body: body && JSON.stringify(body) }).then(unwrap)

export const assistantStatus = () => get('/assistant/status')
export const confirmCard = (cardId) => post(`/assistant/cards/${encodeURIComponent(cardId)}/confirm`)
export const currentTrip = () => get('/orders/current')
export const trackTrip = () => get('/orders/current/track')
export const tripRoute = () => get('/orders/current/route')
export const getOrder = (id) => get(`/orders/${id}`)
export const createOrder = (order) => post('/orders', order)
// maxFee：乘客看到的取消费。实际已经涨价的话后端不取消，返回 40906
export const cancelOrder = (id, maxFee) => post(`/orders/${id}/cancel?maxFee=${maxFee}`)

// 公开的地图快照（和派单大屏同一个接口），用来画附近的空闲车
export const nearbyCars = () => fetch(`${BASE}/admin/map/snapshot`).then(unwrap)
  .then((s) => s.drivers.filter((d) => d.status === 1).map((d) => [d.lng, d.lat, d.id]))

// 对话：边处理边收到进展，最后收到回复
export async function chat(body, onStage) {
  const res = await send('/assistant/chat/stream', { method: 'POST', body: JSON.stringify(body) })
  if (!res.headers.get('content-type')?.includes('text/event-stream')) return unwrap(res)   // 限流、关闭等：普通的 JSON 错误
  let reply = null
  await readEvents(res, (event, data) => {
    if (event === 'stage') onStage(data.text)
    else if (event === 'error') throw new ApiError(data.code, data.message)
    else if (event === 'reply') reply = data
  })
  if (!reply) throw new ApiError(0, '连接中断了，请再说一次')
  return reply
}

// 行程推送。浏览器自带的 EventSource 不能带登录信息，所以用 fetch 自己读。断了会自己重连
export function watchTrip({ onTrip, onConnected }) {
  const abort = new AbortController()
  let failures = 0
  const wait = (ms) => new Promise((r) => setTimeout(r, ms))
  ;(async () => {
    while (!abort.signal.aborted) {
      try {
        const res = await send('/orders/events', { signal: abort.signal })
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        failures = 0
        onConnected()      // 断开期间可能错过了消息，重连后要主动查一次
        await readEvents(res, (event, data) => { if (event === 'trip') onTrip(data) })
      } catch (e) {
        if (abort.signal.aborted) return
        failures++
      }
      // 越连不上等得越久，加一点随机，避免服务器重启后所有页面同时冲上来
      await wait(Math.min(30_000, 1000 * 2 ** Math.min(failures, 5)) * (0.5 + Math.random() / 2))
    }
  })()
  return () => abort.abort()
}

// 读 SSE：事件之间用空行隔开，每个事件里 event: 是名字、data: 是内容，冒号开头的是心跳
export async function readEvents(res, onEvent) {
  const reader = res.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer = ''
  try {
    while (true) {
      const { value, done } = await reader.read()
      if (done) return
      buffer += value.replaceAll('\r', '')
      let end
      while ((end = buffer.indexOf('\n\n')) >= 0) {
        const block = buffer.slice(0, end)
        buffer = buffer.slice(end + 2)
        let name = 'message'
        const data = []
        for (const line of block.split('\n')) {
          if (line.startsWith('event:')) name = line.slice(6).trim()
          else if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''))
        }
        if (data.length) onEvent(name, JSON.parse(data.join('\n')))
      }
    }
  } finally {
    reader.cancel().catch(() => {})
  }
}
