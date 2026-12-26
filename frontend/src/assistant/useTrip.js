import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { ApiError, cancelOrder, currentTrip, getOrder, trackTrip, tripRoute, watchTrip } from './api.js'

// 这一单现在怎么样了。三个来源：
//   推送：状态一变马上知道（司机接单、到达……）
//   每 3 秒查一次位置：车在哪；顺便带着状态，万一推送漏了也能发现
//   /orders/current：刚打开、刷新、状态变化时查，拿到地址、车牌、取消费

const POLL_MS = 3000
const S = { ACCEPTED: 30, EN_ROUTE: 40, ARRIVED: 50, RIDING: 60, COMPLETED: 70, CANCELLED: 80 }

export function stageOf(status) {
  if (status == null) return null
  if (status < S.ACCEPTED) return 'finding'
  if (status < S.ARRIVED) return 'coming'
  return { [S.ARRIVED]: 'arrived', [S.RIDING]: 'riding', [S.COMPLETED]: 'done' }[status] ?? null
}

// say(status, text)：有值得告诉乘客的变化
export function useTrip({ say }) {
  const trip = ref(null)            // 当前这一单，行程结束后保留到乘客点"再叫一辆"
  const track = shallowRef(null)    // 最近一次位置
  const route = shallowRef(null)    // { leg, planned, points }
  const since = ref(0)              // 什么时候进入这个阶段的；刷新后恢复的行程不知道，记 0
  const stage = computed(() => stageOf(trip.value?.status))
  let timer = null, stop = null, loading = null, polling = false
  const ended = new Set()           // 已经收尾的订单，推送和轮询谁先发现都只处理一次

  const legOf = (st) => (st === 'coming' ? 'PICKUP' : 'TRIP')

  function load() {
    loading ??= currentTrip()
      .then((t) => {
        if (!t || ended.has(t.orderId)) return
        const now = trip.value
        // 查询比推送慢，可能带回来旧状态：接单之后状态只会往前走，留新的那个
        const newer = now?.orderId === t.orderId && now.status >= S.ACCEPTED && now.status > t.status
        trip.value = newer ? { ...t, status: now.status } : t
      })
      .finally(() => { loading = null })
    return loading
  }

  // 进入新的一段：路线重新要
  watch(stage, (now, before) => {
    since.value = before || now === 'finding' ? Date.now() : 0
    fetchRoute()
  })

  // 每段路只要一次；刚接单时可能还不知道车在哪，拿不到就等下一次轮询再试
  async function fetchRoute() {
    const st = stage.value
    if (!st || st === 'done' || route.value?.leg === legOf(st)) return
    const id = trip.value.orderId
    const r = await tripRoute().catch(() => null)
    if (r && trip.value?.orderId === id && r.leg === legOf(stage.value)) route.value = r
  }

  async function poll() {
    if (document.hidden || polling || !trip.value || trip.value.status >= S.COMPLETED) return
    polling = true
    const id = trip.value.orderId
    try {
      const t = await trackTrip()
      if (trip.value?.orderId !== id) return
      if (!t || t.orderId !== id) { await finish(id); return }
      if (t.status !== trip.value.status) await load()      // 推送漏了，从这里补上
      if (t.status !== trip.value?.status) return
      track.value = t
      if (route.value?.leg !== legOf(stage.value)) fetchRoute()
    } catch { /* 查不到就等下一次，地图先停在原地 */ } finally { polling = false }
  }

  // 查不到进行中的订单了：看它是跑完了还是取消了
  async function finish(id) {
    if (ended.has(id)) return
    const o = await getOrder(id)
    if (ended.has(id)) return
    if (o.status === S.COMPLETED) complete(id, '行程已结束，感谢乘坐。')
    else if (o.status === S.CANCELLED) cancelled(id, '订单已取消。')
  }
  function complete(id, text) {
    ended.add(id)
    if (trip.value?.orderId === id) trip.value = { ...trip.value, status: S.COMPLETED, canCancel: false }
    say(S.COMPLETED, text)
  }
  function cancelled(id, text) {
    ended.add(id)
    if (trip.value?.orderId === id) clear()
    say(S.CANCELLED, text)
  }

  function onPush(p) {
    if (ended.has(p.orderId)) return
    if (p.status === S.COMPLETED) return complete(p.orderId, p.text)
    if (p.status === S.CANCELLED) return cancelled(p.orderId, p.text)
    say(p.status, p.text)
    if (trip.value?.orderId === p.orderId) trip.value = { ...trip.value, status: p.status }
    load().catch(() => {})
  }

  function clear() {
    trip.value = null
    track.value = null
    route.value = null
  }

  // 先看最新的取消费，给乘客确认；确认时把看到的价带上，涨了就不取消
  async function cancel(fee) {
    const id = trip.value.orderId
    try {
      await cancelOrder(id, fee)
      // 一般推送会先到；没到的话自己收尾
      setTimeout(() => { if (!ended.has(id)) finish(id).catch(() => {}) }, 1500)
    } catch (e) {
      await load().catch(() => {})
      throw e instanceof ApiError ? e : new ApiError(0, '没取消成功，请再试一次')
    }
  }

  const onVisible = () => { if (!document.hidden) load().then(poll).catch(() => {}) }
  onMounted(() => {
    stop = watchTrip({ onTrip: onPush, onConnected: () => load().then(poll).catch(() => {}) })
    timer = setInterval(poll, POLL_MS)
    document.addEventListener('visibilitychange', onVisible)
  })
  onBeforeUnmount(() => {
    stop?.(); clearInterval(timer)
    document.removeEventListener('visibilitychange', onVisible)
  })

  return { trip, track, route, stage, since, load, cancel, clear }
}
