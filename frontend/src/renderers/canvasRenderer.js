import { isBusy, isPending, PALETTE, showDriver } from '../colors.js'
import { createFleet } from '../fleet.js'
import { candidatesOf, spotlightOrder, spotText } from '../geo.js'

// 备用渲染：没配置高德 Key，或者高德加载失败时用。没有街道（只有网格），车、乘客、派单过程都一样

const SPAN = 0.045        // 以中心点为准，经纬度各显示约 ±0.045 度
const LAT_RATIO = 1.3     // 纬度 1 度的距离比经度大（北京约 1.3 倍），纵向乘上去，图形才不会被压扁

export function createCanvasRenderer(el, { center, theme }) {
  const canvas = document.createElement('canvas')
  canvas.style.cssText = 'width:100%;height:100%;display:block'
  el.appendChild(canvas)
  const ctx = canvas.getContext('2d')
  const fleet = createFleet()
  let color = PALETTE[theme], latest = null, layers = null, frame = 0

  const project = (lng, lat) => {
    const w = el.clientWidth, h = el.clientHeight
    const k = Math.max((w * 0.5) / SPAN, (h * 0.5) / (SPAN * LAT_RATIO))
    return [w / 2 + (lng - center[0]) * k, h / 2 - (lat - center[1]) * k * LAT_RATIO]
  }

  function grid() {
    const w = el.clientWidth, h = el.clientHeight
    ctx.fillStyle = color.ground
    ctx.fillRect(0, 0, w, h)
    ctx.strokeStyle = color.road
    ctx.beginPath()
    for (let i = -20; i <= 20; i++) {
      const [x] = project(center[0] + i * 0.006, 0), [, y] = project(0, center[1] + i * 0.0046)
      ctx.moveTo(x, 0); ctx.lineTo(x, h)
      ctx.moveTo(0, y); ctx.lineTo(w, y)
    }
    ctx.lineWidth = 9
    ctx.stroke()
  }

  function car(x, y, angle, busy) {
    ctx.save()
    ctx.translate(x, y)
    ctx.rotate((angle * Math.PI) / 180)
    ctx.globalAlpha = busy ? 0.45 : 1
    ctx.fillStyle = color.car
    ctx.strokeStyle = color.carEdge
    ctx.lineWidth = 1
    ctx.beginPath(); ctx.roundRect(-6, -13, 12, 26, 4); ctx.fill(); ctx.stroke()
    ctx.fillStyle = color.glass
    ctx.beginPath(); ctx.roundRect(-4.5, -6, 9, 11, 2); ctx.fill()
    ctx.restore()
  }

  function draw() {
    frame = 0
    if (!latest) return
    const now = performance.now()
    grid()
    const cars = fleet.at(now)
    const pos = new Map(cars.map((c) => [c.id, project(...c.pos)]))

    const spot = layers.orders ? spotlightOrder(latest, null) : null
    let label = null
    if (spot) {
      const { top, rangeKm } = candidatesOf(spot, latest)
      const [x, y] = project(spot.lng, spot.lat)
      const r = y - project(spot.lng, spot.lat + rangeKm / 111)[1]
      ctx.fillStyle = color.wait; ctx.globalAlpha = 0.1
      ctx.beginPath(); ctx.arc(x, y, r, 0, Math.PI * 2); ctx.fill()
      ctx.strokeStyle = color.wait; ctx.globalAlpha = 0.75; ctx.lineWidth = 1.5; ctx.setLineDash([8, 7]); ctx.stroke()
      ctx.lineCap = 'round'
      top.forEach((c, i) => {
        ctx.setLineDash(i ? [] : [1, 9]); ctx.globalAlpha = i ? 0.28 : 1; ctx.lineWidth = i ? 1.5 : 4
        ctx.beginPath(); ctx.moveTo(x, y); ctx.lineTo(...project(c.driver.lng, c.driver.lat)); ctx.stroke()
      })
      label = { x, y: y - 24, text: spotText(spot, top) }
    }

    ctx.setLineDash([6, 5]); ctx.globalAlpha = 0.75; ctx.lineWidth = 2; ctx.strokeStyle = color.wait
    for (const o of layers.orders && layers.busy ? latest.orders : []) {
      const from = o.driverId != null && pos.get(o.driverId)
      if (from) { ctx.beginPath(); ctx.moveTo(...from); ctx.lineTo(...project(o.lng, o.lat)); ctx.stroke() }
    }
    ctx.setLineDash([]); ctx.globalAlpha = 1

    for (const c of cars) if (showDriver(c.status, layers)) car(...pos.get(c.id), c.angle, isBusy(c.status))

    for (const o of layers.orders ? latest.orders : []) {
      const [x, y] = project(o.lng, o.lat), wait = isPending(o)
      if (wait) { ctx.globalAlpha = 0.25; ctx.fillStyle = color.wait; ctx.beginPath(); ctx.arc(x, y, 18, 0, Math.PI * 2); ctx.fill(); ctx.globalAlpha = 1 }
      ctx.beginPath(); ctx.arc(x, y, 7, 0, Math.PI * 2)
      ctx.fillStyle = wait ? color.wait : '#fff'; ctx.strokeStyle = wait ? '#fff' : color.wait; ctx.lineWidth = 3
      ctx.fill(); ctx.stroke()
    }

    if (label) {
      ctx.font = '600 15px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
      const w = ctx.measureText(label.text).width + 30
      const x = Math.min(Math.max(label.x - w / 2, 8), el.clientWidth - w - 8), y = Math.max(label.y - 34, 8)
      ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.roundRect(x, y, w, 34, 13); ctx.fill()
      ctx.fillStyle = '#1d2b4f'; ctx.fillText(label.text, x + 15, y + 22)
    }
    if (fleet.moving(now)) frame = requestAnimationFrame(draw)
  }
  const redraw = () => { if (!frame) frame = requestAnimationFrame(draw) }

  const observer = new ResizeObserver(() => {
    const dpr = window.devicePixelRatio || 1
    canvas.width = el.clientWidth * dpr
    canvas.height = el.clientHeight * dpr
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
    redraw()
  })
  observer.observe(el)

  return {
    render(snapshot, on) {
      if (snapshot !== latest) fleet.update(snapshot.drivers, performance.now())
      latest = snapshot
      layers = on
      redraw()
    },
    setTheme(next) { color = PALETTE[next]; redraw() },
    destroy() { cancelAnimationFrame(frame); observer.disconnect(); canvas.remove() },
  }
}
