// 路线上的计算：一条线是一串 [经度, 纬度]，车的位置用"从起点沿路开了多少米"表示。
// 这样车在两次上报之间也是沿着马路走，不会在拐弯处斜穿楼房。

// 北京的纬度上，1 度经度约是 1 度纬度的 0.77；1 度纬度约 111 公里。几十公里内够准了
const LNG = 0.77 * 111_000
const LAT = 111_000

export const meters = (a, b) => Math.hypot((a[0] - b[0]) * LNG, (a[1] - b[1]) * LAT)

// 车头朝向：正北是 0，顺时针增加
export const heading = (a, b) => (Math.atan2((b[0] - a[0]) * LNG, (b[1] - a[1]) * LAT) * 180) / Math.PI

// 量好每个点离起点多远，后面反复用
export function measure(points) {
  const at = [0]
  for (let i = 1; i < points.length; i++) at.push(at[i - 1] + meters(points[i - 1], points[i]))
  return { points, at, total: at[at.length - 1] }
}

// 沿路开了 along 米时在哪、车头朝哪
export function pointAt(line, along) {
  const d = Math.min(Math.max(along, 0), line.total)
  let i = 1
  while (i < line.points.length - 1 && line.at[i] < d) i++
  const a = line.points[i - 1], b = line.points[i]
  const len = line.at[i] - line.at[i - 1]
  const t = len ? (d - line.at[i - 1]) / len : 0
  return { pos: [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t], next: i, angle: heading(a, b) }
}

// 一个位置对应路上的哪一处：返回沿路多少米、离路多远。
// from：车不会倒着开，只在已经开过的地方之后找；路线绕回来经过同一个路口时，才不会认错
export function locate(line, p, from = 0) {
  let best = { along: from, off: Infinity }
  for (let i = 1; i < line.points.length; i++) {
    if (line.at[i] < from) continue
    const a = line.points[i - 1], b = line.points[i]
    const dx = (b[0] - a[0]) * LNG, dy = (b[1] - a[1]) * LAT
    const len2 = dx * dx + dy * dy
    const px = (p[0] - a[0]) * LNG, py = (p[1] - a[1]) * LAT
    const t = len2 ? Math.min(1, Math.max(0, (px * dx + py * dy) / len2)) : 0
    const off = Math.hypot(px - dx * t, py - dy * t)
    const along = Math.max(from, line.at[i - 1] + Math.sqrt(len2) * t)
    if (off < best.off - 0.5) best = { along, off }
  }
  return best
}

// 前面还没走的那段路，从车现在的位置开始画
export function ahead(line, along) {
  const { pos, next } = pointAt(line, along)
  return [pos, ...line.points.slice(next)]
}

// 从一个角度转到另一个，走近的那边：从 350° 转到 10° 是转 20°，不是倒转 340°
export function turnTowards(from, to, ratio) {
  const diff = ((((to - from) % 360) + 540) % 360) - 180
  return from + diff * ratio
}
