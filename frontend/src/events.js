import { OrderStatus } from './api.js'
import { distanceKm } from './geo.js'

// 实时事件：比较前后两次快照，找出订单发生了什么变化。
// 快照每 2 秒一次，所以事件也是 2 秒一批；快照里只有"还没上车"的订单，上车后的事情看不到。
export function diffEvents(prev, next) {
  if (!prev) return []
  const t = next.generatedAt
  const before = new Map(prev.orders.map((o) => [o.id, o]))
  const after = new Map(next.orders.map((o) => [o.id, o]))
  const driverPos = new Map(next.drivers.map((d) => [d.id, d]))
  const events = []
  const add = (type, text) => events.push({ type, text, t, key: `${t}-${events.length}` })

  const dispatchText = (o) => {
    const d = driverPos.get(o.driverId)
    const km = d ? ` · ${distanceKm(d.lng, d.lat, o.lng, o.lat).toFixed(1)} km` : ''
    return `派单给司机 #${o.driverId}${km}`
  }

  for (const o of next.orders) {
    const old = before.get(o.id)
    if (!old) {
      add('order', `乘客下单 · 订单 #${o.id}`)
      if (o.driverId != null) add('dispatch', dispatchText(o))   // 2 秒内就派出去了
      continue
    }
    if (old.driverId == null && o.driverId != null) add('dispatch', dispatchText(o))
    else if (old.driverId != null && o.driverId == null) add('retry', `司机 #${old.driverId} 没接单，重新派单 · 订单 #${o.id}`)
    else if (old.driverId != null && o.driverId !== old.driverId) add('retry', `改派：${dispatchText(o)}`)
    else if (old.status !== OrderStatus.ARRIVED && o.status === OrderStatus.ARRIVED) add('arrive', `司机 #${o.driverId} 到达上车点 · 订单 #${o.id}`)
  }
  for (const o of prev.orders) {
    if (after.has(o.id)) continue
    // 从快照里消失：司机到了之后就是上车；还没接单就消失的是取消
    if (o.status >= OrderStatus.ACCEPTED) add('pickup', `乘客已上车 · 订单 #${o.id}`)
    else add('cancel', `订单 #${o.id} 已取消`)
  }
  return events
}
