import { DriverStatus } from './api.js'
import { isPending } from './colors.js'

// 和后端 application.yml 保持一致：派单时在多大半径内找司机、最多取几个候选
export const DISPATCH_RADIUS_KM = 3
export const CANDIDATE_LIMIT = 10

// 两点之间的球面距离（公里），和 Redis GEO 算距离用的是同一个公式（Haversine）
export function distanceKm(lng1, lat1, lng2, lat2) {
  const R = 6371
  const rad = Math.PI / 180
  const dLat = (lat2 - lat1) * rad
  const dLng = (lng2 - lng1) * rad
  const a = Math.sin(dLat / 2) ** 2 + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLng / 2) ** 2
  return 2 * R * Math.asin(Math.sqrt(a))
}

// 聚光的订单：选中的是等待派单的订单就用它，否则用最新的一单等待派单
export function spotlightOrder(snapshot, selected) {
  if (!snapshot) return null
  if (selected?.type === 'order') {
    const o = snapshot.orders.find((x) => x.id === selected.id)
    if (o && isPending(o)) return o
  }
  let newest = null
  for (const o of snapshot.orders) if (isPending(o) && (!newest || o.id > newest.id)) newest = o
  return newest
}

// 聚光标签的文字
export function spotText(order, top) {
  if (!top.length) return `订单 #${order.id} 派单中 · ${DISPATCH_RADIUS_KM} 公里内暂无空闲司机`
  return `订单 #${order.id} 派单中 · 最近 ${top.length} 位候选司机，最近的 ${Math.round(top[0].km * 1000)} 米`
}

// 模拟派单算法看到的候选：半径内的空闲司机，按距离从近到远取前 N 个
// （后端的 GEOSEARCH 做的就是这件事；后端还会排除拒过这一单的司机，这里不知道，所以没排除）
export function candidatesOf(order, snapshot) {
  const inRange = []
  for (const d of snapshot.drivers) {
    if (d.status !== DriverStatus.AVAILABLE) continue
    const km = distanceKm(order.lng, order.lat, d.lng, d.lat)
    if (km <= DISPATCH_RADIUS_KM) inRange.push({ driver: d, km })
  }
  inRange.sort((a, b) => a.km - b.km)
  const top = inRange.slice(0, CANDIDATE_LIMIT)
  // 圈画多大：刚好圈住这几位候选（第 N 位的距离再放大一点），最小 400 米。
  // 不直接画 3 公里：模拟器的司机都在约 4 公里见方的范围里，3 公里的圈会把整座"城市"都罩住，什么也看不出来
  const rangeKm = Math.max(top.length ? top[top.length - 1].km * 1.15 : 0, 0.4)
  return { total: inRange.length, top, rangeKm }
}
