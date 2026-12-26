import { OrderStatus } from './api.js'

// 实时事件：比较前后两次快照，找出订单发生了什么变化。
// 快照每 2 秒一次，所以事件也是 2 秒一批；快照里只有"还没上车"的订单，上车后的事情看不到。
export function diffEvents(prev, next) {
  if (!prev) return []
  const t = next.generatedAt
  const before = new Map(prev.orders.map((o) => [o.id, o]))
  const after = new Map(next.orders.map((o) => [o.id, o]))
  const events = []
  const add = (type, text) => events.push({ type, text, t, key: `${t}-${events.length}` })

  const dispatchText = (o) => `派给 ${o.driverId} 号车`

  for (const o of next.orders) {
    const old = before.get(o.id)
    if (!old) {
      add('order', `#${o.id} 正在找车`)
      if (o.driverId != null) add('dispatch', `#${o.id} ${dispatchText(o)}`)   // 2 秒内就派出去了
      continue
    }
    if (old.driverId == null && o.driverId != null) add('dispatch', `#${o.id} ${dispatchText(o)}`)
    else if (old.driverId != null && o.driverId == null) add('retry', `#${o.id} 没人接，换一辆`)
    else if (old.driverId != null && o.driverId !== old.driverId) add('retry', `#${o.id} 没人接，改${dispatchText(o)}`)
    else if (old.status !== OrderStatus.ARRIVED && o.status === OrderStatus.ARRIVED) add('arrive', `#${o.id} 车到上车点了`)
  }
  for (const o of prev.orders) {
    if (after.has(o.id)) continue
    // 从快照里消失：司机到了之后就是上车；还没接单就消失的是取消
    if (o.status >= OrderStatus.ACCEPTED) add('pickup', `#${o.id} 上车了，出发`)
    else add('cancel', `#${o.id} 取消了`)
  }
  return events
}
