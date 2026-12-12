import { COLORS, driverColor, isPending, showDriver } from '../colors.js'
import { candidatesOf, spotlightOrder, spotText } from '../geo.js'

// 备用渲染：没配置高德 Key，或者高德加载失败时，用 Canvas 在深色背景上画点。
// 没有真实底图（只有网格），但司机、乘客、连线和高德版一样，方便本地调试。

const SPAN = 0.025        // 总览：以中心点为准，经纬度各显示 ±0.025 度（约 ±2.5 公里）
const FOCUS_SPAN = 0.004  // 选中某个点后放大：±0.004 度（约 ±400 米）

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
  let view = { center, span: SPAN }   // 当前视野：选中时放大到选中的点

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
    const pxPerDeg = Math.min((w * 0.46) / view.span, (h * 0.46) / (view.span * LAT_RATIO))
    return [cx + (lng - view.center[0]) * pxPerDeg, cy - (lat - view.center[1]) * pxPerDeg * LAT_RATIO]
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
    ctx.fillStyle = '#fafaf8'
    ctx.fillRect(0, 0, w, h)

    // 网格：视野的十分之一一格
    ctx.strokeStyle = 'rgba(120, 120, 110, 0.10)'
    ctx.lineWidth = 1
    const step = view.span / 5
    for (let d = -view.span * 2; d <= view.span * 2 + 1e-9; d += step) {
      const [x] = project(view.center[0] + d, view.center[1])
      const [, y] = project(view.center[0], view.center[1] + d)
      ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, h); ctx.stroke()
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke()
    }

    const pos = new Map(snapshot.drivers.map((d) => [d.id, project(d.lng, d.lat)]))

    // 派单聚光：半径圈 + 指向最近 10 位空闲司机的连线
    const spot = layers.orders ? spotlightOrder(snapshot, selected) : null
    if (spot) {
      const { top, rangeKm } = candidatesOf(spot, snapshot)
      const [ox, oy] = project(spot.lng, spot.lat)
      const [, ry] = project(spot.lng, spot.lat + rangeKm / 111)
      const r = oy - ry
      ctx.fillStyle = 'rgba(216, 90, 48, 0.05)'
      ctx.strokeStyle = 'rgba(216, 90, 48, 0.45)'
      ctx.lineWidth = 1.5
      ctx.setLineDash([8, 6])
      ctx.beginPath(); ctx.arc(ox, oy, r, 0, Math.PI * 2); ctx.fill(); ctx.stroke()
      top.forEach((c, i) => {
        const [dx, dy] = project(c.driver.lng, c.driver.lat)
        ctx.setLineDash(i === 0 ? [] : [5, 4])
        ctx.strokeStyle = i === 0 ? COLORS.available : 'rgba(216, 90, 48, 0.4)'
        ctx.lineWidth = i === 0 ? 3 : 1.2
        ctx.beginPath(); ctx.moveTo(ox, oy); ctx.lineTo(dx, dy); ctx.stroke()
      })
      ctx.setLineDash([])
      spotLabel = { x: ox, y: oy - r, text: spotText(spot, top) }
    } else {
      spotLabel = null
    }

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
      if (isPending(o)) {
        // 水波纹的静态版本：外面一圈淡红
        ctx.fillStyle = 'rgba(216, 90, 48, 0.18)'
        ctx.beginPath(); ctx.arc(x, y, 11, 0, Math.PI * 2); ctx.fill()
      }
      ctx.beginPath(); ctx.arc(x, y, 5.5, 0, Math.PI * 2)
      if (isPending(o)) { ctx.fillStyle = COLORS.pending; ctx.strokeStyle = '#fff'; ctx.lineWidth = 1.5; ctx.fill(); ctx.stroke() }
      else { ctx.fillStyle = '#fff'; ctx.strokeStyle = COLORS.pickup; ctx.lineWidth = 2.5; ctx.fill(); ctx.stroke() }
    }
    drawHalo(snapshot)
    drawSpotLabel()
  }

  // 聚光标签：圆角白底小胶囊，放在半径圈的正上方
  let spotLabel = null
  function drawSpotLabel() {
    if (!spotLabel) return
    ctx.font = '12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    const w = ctx.measureText(spotLabel.text).width + 24
    const x = Math.min(Math.max(spotLabel.x - w / 2, 8), el.clientWidth - w - 8)
    const y = Math.max(spotLabel.y - 34, 8)
    ctx.fillStyle = '#fff'
    ctx.shadowColor = 'rgba(15, 23, 42, 0.15)'; ctx.shadowBlur = 8
    ctx.beginPath(); ctx.roundRect(x, y, w, 26, 13); ctx.fill()
    ctx.shadowBlur = 0
    ctx.fillStyle = '#303133'
    ctx.fillText(spotLabel.text, x + 12, y + 17)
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
      const item = sel && last && (sel.type === 'driver'
        ? last.drivers.find((d) => d.id === sel.id)
        : last.orders.find((o) => o.id === sel.id))
      view = item ? { center: [item.lng, item.lat], span: FOCUS_SPAN } : { center, span: SPAN }
      if (last) draw(last, lastLayers)
    },
    setMapStyle() {},
    destroy() {
      observer.disconnect()
      canvas.remove()
    },
  }
}
