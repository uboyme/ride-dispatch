import { COLORS, driverColor, isPending, showDriver } from '../colors.js'

// 备用渲染：没配置高德 Key，或者高德加载失败时，用 Canvas 在深色背景上画点。
// 没有真实底图（只有网格），但司机、乘客、连线和高德版一样，方便本地调试。

const SPAN = 0.025   // 以中心点为准，经纬度各显示 ±0.025 度（约 ±2.5 公里）

export function createCanvasRenderer(el, { center, onSelect }) {
  const canvas = document.createElement('canvas')
  canvas.style.width = '100%'
  canvas.style.height = '100%'
  canvas.style.display = 'block'
  el.appendChild(canvas)
  const ctx = canvas.getContext('2d')
  let last = null
  let lastLayers = null
  let selected = null   // { type: 'driver' | 'order', id }

  const resize = () => {
    const dpr = window.devicePixelRatio || 1
    canvas.width = el.clientWidth * dpr
    canvas.height = el.clientHeight * dpr
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
    if (last) draw(last, lastLayers)
  }
  const observer = new ResizeObserver(resize)
  observer.observe(el)

  // 经纬度 → 画布坐标。纬度 1 度的距离比经度大（北京约 1.3 倍），纵向要乘上去，图形才不会被压扁；
  // 缩放取能同时放下横向和纵向的那个
  const LAT_RATIO = 1.3
  function project(lng, lat) {
    const w = el.clientWidth, h = el.clientHeight
    const cx = w / 2, cy = h / 2
    const pxPerDeg = Math.min((w * 0.46) / SPAN, (h * 0.46) / (SPAN * LAT_RATIO))
    return [cx + (lng - center[0]) * pxPerDeg, cy - (lat - center[1]) * pxPerDeg * LAT_RATIO]
  }

  // 点击画布：找离鼠标最近的点（8 像素以内），通知外面选中它
  canvas.addEventListener('click', (e) => {
    if (!last) return
    const rect = canvas.getBoundingClientRect()
    const mx = e.clientX - rect.left, my = e.clientY - rect.top
    let best = null, bestDist = 64
    const check = (type, item) => {
      const [x, y] = project(item.lng, item.lat)
      const dist = (x - mx) ** 2 + (y - my) ** 2
      if (dist < bestDist) { bestDist = dist; best = { type, id: item.id } }
    }
    if (lastLayers.orders) last.orders.forEach((o) => check('order', o))
    last.drivers.forEach((d) => { if (showDriver(d.status, lastLayers)) check('driver', d) })
    selected = best
    draw(last, lastLayers)
    onSelect?.(best)
  })

  function draw(snapshot, layers) {
    const w = el.clientWidth, h = el.clientHeight
    ctx.fillStyle = '#f1f5f9'
    ctx.fillRect(0, 0, w, h)

    // 网格：每 0.005 度一条线，约 500 米
    ctx.strokeStyle = 'rgba(100, 116, 139, 0.15)'
    ctx.lineWidth = 1
    for (let d = -SPAN; d <= SPAN + 1e-9; d += 0.005) {
      const [x] = project(center[0] + d, center[1])
      const [, y] = project(center[0], center[1] + d)
      ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, h); ctx.stroke()
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke()
    }

    const pos = new Map(snapshot.drivers.map((d) => [d.id, project(d.lng, d.lat)]))

    // 连线：司机 → 乘客上车点
    ctx.strokeStyle = COLORS.pickup
    ctx.globalAlpha = 0.85
    ctx.lineWidth = 1.5
    ctx.setLineDash([5, 3])
    for (const o of layers.lines ? snapshot.orders : []) {
      const from = o.driverId != null && pos.get(o.driverId)
      if (!from) continue
      const [x, y] = project(o.lng, o.lat)
      ctx.beginPath(); ctx.moveTo(from[0], from[1]); ctx.lineTo(x, y); ctx.stroke()
    }
    ctx.globalAlpha = 1
    ctx.setLineDash([])

    // 司机
    for (const d of snapshot.drivers) {
      if (!showDriver(d.status, layers)) continue
      const [x, y] = pos.get(d.id)
      ctx.fillStyle = driverColor(d.status)
      ctx.strokeStyle = '#fff'
      ctx.lineWidth = 1
      ctx.beginPath(); ctx.arc(x, y, 3.5, 0, Math.PI * 2); ctx.fill(); ctx.stroke()
    }

    // 乘客：等待派单实心红点，司机在路上的画橙色圆环
    for (const o of layers.orders ? snapshot.orders : []) {
      const [x, y] = project(o.lng, o.lat)
      ctx.beginPath(); ctx.arc(x, y, 5.5, 0, Math.PI * 2)
      if (isPending(o)) { ctx.fillStyle = COLORS.pending; ctx.strokeStyle = '#fff'; ctx.lineWidth = 1.5; ctx.fill(); ctx.stroke() }
      else { ctx.fillStyle = '#fff'; ctx.strokeStyle = COLORS.pickup; ctx.lineWidth = 2.5; ctx.fill(); ctx.stroke() }
    }
    drawHalo(snapshot)
  }

  function drawHalo(snapshot) {
    if (!selected) return
    const item = selected.type === 'driver'
      ? snapshot.drivers.find((d) => d.id === selected.id)
      : snapshot.orders.find((o) => o.id === selected.id)
    if (!item) return
    const [x, y] = project(item.lng, item.lat)
    ctx.strokeStyle = '#111827'
    ctx.lineWidth = 2
    ctx.beginPath(); ctx.arc(x, y, 11, 0, Math.PI * 2); ctx.stroke()
  }

  return {
    render(snapshot, layers) {
      last = snapshot
      lastLayers = layers
      draw(snapshot, layers)
    },
    focus(sel) {
      selected = sel
      if (last) draw(last, lastLayers)
    },
    setMapStyle() {},
    destroy() {
      observer.disconnect()
      canvas.remove()
    },
  }
}
