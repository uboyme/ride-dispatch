import { distanceKm } from './geo.js'

// 大屏上每辆车怎么动。快照 2 秒一次、只有位置：
//   两次之间匀速开过去，不瞬移；
//   车头朝向用前后两次的位置算。只挪了几十米的不算开动（空车在原地附近晃），保持原来的位置和朝向，不然车会原地打转

const MOVED_KM = 0.09
const JUMP_KM = 3            // 一下子跑出这么远，不是开过去的（重新上线、换了一批模拟车），直接放到新位置
export const GLIDE_MS = 2200 // 比快照间隔略长：下一次晚到一点，车也不会停顿

export function createFleet() {
  const cars = new Map()

  const place = (c, now) => {
    const t = Math.min(1, Math.max(0, (now - c.t0) / GLIDE_MS))
    return [c.from[0] + (c.to[0] - c.from[0]) * t, c.from[1] + (c.to[1] - c.from[1]) * t]
  }

  return {
    update(drivers, now) {
      const alive = new Set()
      for (const d of drivers) {
        alive.add(d.id)
        const next = [d.lng, d.lat]
        const c = cars.get(d.id)
        if (!c) { cars.set(d.id, { id: d.id, status: d.status, from: next, to: next, t0: now, angle: (d.id % 4) * 90 }); continue }
        c.status = d.status
        const km = distanceKm(...c.to, ...next)
        if (km < MOVED_KM) continue
        c.from = km > JUMP_KM ? next : place(c, now)
        c.angle = heading(c.to, next)
        c.to = next
        c.t0 = now
      }
      for (const id of cars.keys()) if (!alive.has(id)) cars.delete(id)
    },
    // 此刻每辆车在哪
    at: (now) => [...cars.values()].map((c) => ({ id: c.id, status: c.status, angle: c.angle, pos: place(c, now) })),
    moving: (now) => [...cars.values()].some((c) => c.from !== c.to && now - c.t0 < GLIDE_MS),
  }
}

// 车头朝向：正北是 0，顺时针。经度每度比纬度短，先换算成一样的单位
function heading(a, b) {
  const k = Math.cos((a[1] * Math.PI) / 180)
  return (Math.atan2((b[0] - a[0]) * k, b[1] - a[1]) * 180) / Math.PI
}
