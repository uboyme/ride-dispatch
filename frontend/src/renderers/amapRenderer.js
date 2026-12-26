import { driverInfoHtml, isBusy, isPending, orderInfoHtml, PALETTE, showDriver } from '../colors.js'
import { createFleet } from '../fleet.js'
import { candidatesOf, spotlightOrder, spotText } from '../geo.js'
import { loadAmap } from '../shared/amapBase.js'
import { CAR, frameOf, framePosition } from '../shared/carSprite.js'

// 大屏的高德渲染。车少时一辆一个标记：有朝向、会平滑地开；
// 压测时有几千辆，那样会创建几千个 DOM 元素，地图会很卡，改用一次画完的"海量点"
const FEW = 150

// 海量点只认位图：SVG 会让整层画不出来，控制台不停报错，所以用 Canvas 画好再导出 PNG。按 2 倍画，高分屏上不发虚
function dotIcon(color, r, ring = false) {
  const s = r * 2 + 4
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = s * 2
  const ctx = canvas.getContext('2d')
  ctx.scale(2, 2)
  ctx.arc(s / 2, s / 2, r, 0, Math.PI * 2)
  ctx.fillStyle = ring ? '#fff' : color
  ctx.fill()
  ctx.strokeStyle = ring ? color : '#fff'
  ctx.lineWidth = ring ? 3 : 1.5
  ctx.stroke()
  return canvas.toDataURL('image/png')
}

export async function createAmapRenderer(el, { key, securityCode, center, theme }) {
  const { AMap, map, setTheme } = await loadAmap(el, { key, securityCode, center, zoom: 14.5, theme })
  const fleet = createFleet()
  let color = PALETTE[theme]
  let latest = null, layers = null, selected = null      // selected：{ type: 'driver' | 'order', id }

  const style = (c, r, ring) => ({ url: dotIcon(c, r, ring), size: new AMap.Size(r * 2 + 4, r * 2 + 4), anchor: new AMap.Pixel(r + 2, r + 2) })
  const carStyles = () => [style(color.car, 5), style(color.busyDot, 4.5)]      // 空车、忙碌
  const ringStyles = () => [style(color.wait, 6, true)]
  const crowd = new AMap.MassMarks([], { zIndex: 120, cursor: 'pointer', style: carStyles() })
  const pickups = new AMap.MassMarks([], { zIndex: 110, cursor: 'pointer', style: ringStyles() })      // 车正在去接的乘客
  crowd.setMap(map)
  pickups.setMap(map)
  crowd.on('click', (e) => select({ type: 'driver', id: e.data.id }))
  pickups.on('click', (e) => select({ type: 'order', id: e.data.id }))

  // ---------- 一辆一个标记 ----------
  const cars = new Map()
  function carMarker(id) {
    const box = document.createElement('div')
    box.className = 'bd-car'
    box.innerHTML = '<i></i>'
    const marker = new AMap.Marker({ content: box, anchor: 'top-left', zIndex: 120, cursor: 'pointer', position: center })
    marker.on('click', () => select({ type: 'driver', id }))
    map.add(marker)
    const c = { marker, box, img: box.firstElementChild, frame: -1, at: null }
    cars.set(id, c)
    return c
  }
  // 拉远时车画小一点，不然挤成一团
  const resize = () => el.style.setProperty('--car', `${Math.min(52, Math.max(16, 20 + (map.getZoom() - 12) * 7.5))}px`)
  map.on('zoomchange', resize)
  resize()

  function drawCars(now) {
    const few = latest.drivers.length <= FEW
    const visible = few ? fleet.at(now).filter((c) => showDriver(c.status, layers)) : []
    const alive = new Set()
    for (const v of visible) {
      alive.add(v.id)
      const c = cars.get(v.id) ?? carMarker(v.id)
      if (c.at?.[0] !== v.pos[0] || c.at?.[1] !== v.pos[1]) { c.at = v.pos; c.marker.setPosition(v.pos) }
      const frame = frameOf(v.angle)
      if (c.frame !== frame) { c.frame = frame; c.img.style.backgroundPosition = framePosition(frame) }
      c.box.classList.toggle('busy', isBusy(v.status))
    }
    for (const [id, c] of cars) if (!alive.has(id)) { map.remove(c.marker); cars.delete(id) }
    return new Map(visible.map((v) => [v.id, v.pos]))
  }
  function drawCrowd() {
    crowd.setData(latest.drivers.length <= FEW ? [] : latest.drivers.filter((d) => showDriver(d.status, layers))
      .map((d) => ({ lnglat: [d.lng, d.lat], style: isBusy(d.status) ? 1 : 0, id: d.id })))
  }

  // ---------- 车 → 要接的乘客 ----------
  const lines = new Map()
  function drawLines(posOf) {
    const alive = new Set()
    for (const o of layers.orders && layers.busy ? latest.orders : []) {
      const from = o.driverId != null && posOf.get(o.driverId)
      if (!from) continue
      alive.add(o.id)
      const path = [from, [o.lng, o.lat]]
      let l = lines.get(o.id)
      if (!l) {
        l = new AMap.Polyline({ path, strokeColor: color.wait, strokeOpacity: 0.75, strokeWeight: 2, strokeStyle: 'dashed', strokeDasharray: [6, 5], zIndex: 100, bubble: true })
        lines.set(o.id, l)
        map.add(l)
      } else l.setPath(path)
    }
    for (const [id, l] of lines) if (!alive.has(id)) { map.remove(l); lines.delete(id) }
  }

  // ---------- 等车的人：往外扩的水波纹。同一时刻只有几单，用标记就行 ----------
  const waiting = new Map()
  function drawWaiting() {
    const alive = new Set()
    for (const o of layers.orders ? latest.orders.filter(isPending) : []) {
      alive.add(o.id)
      let m = waiting.get(o.id)
      if (!m) {
        m = new AMap.Marker({ content: '<div class="bd-wait"><b></b><b></b><i></i></div>', anchor: 'center', zIndex: 135, cursor: 'pointer', position: [o.lng, o.lat] })
        m.on('click', () => select({ type: 'order', id: o.id }))
        waiting.set(o.id, m)
        map.add(m)
      }
    }
    for (const [id, m] of waiting) if (!alive.has(id)) { map.remove(m); waiting.delete(id) }
  }

  // ---------- 派单聚光：最新等车的那一单，画出找车范围，连向圈里最近的几辆空车（后端会按这个顺序去派）----------
  let spot = []
  function drawSpotlight() {
    map.remove(spot)
    spot = []
    const o = layers.orders ? spotlightOrder(latest, selected) : null
    if (!o) return
    const { top, rangeKm } = candidatesOf(o, latest)
    spot.push(new AMap.Circle({ center: [o.lng, o.lat], radius: rangeKm * 1000, strokeColor: color.wait, strokeOpacity: 0.75, strokeWeight: 1.5,
      strokeStyle: 'dashed', strokeDasharray: [8, 7], fillColor: color.wait, fillOpacity: 0.09, bubble: true, zIndex: 90 }))
    top.forEach((c, i) => spot.push(new AMap.Polyline({ path: [[o.lng, o.lat], [c.driver.lng, c.driver.lat]], strokeColor: color.wait,
      strokeOpacity: i ? 0.28 : 1, strokeWeight: i ? 1.5 : 4, strokeStyle: i ? 'solid' : 'dashed', strokeDasharray: [2, 9], lineCap: 'round', zIndex: 95, bubble: true })))
    const label = document.createElement('div')
    label.className = 'bd-tip'
    label.textContent = spotText(o, top)
    // 贴在等车的人头顶。放在圈的顶上的话，圈一大就跑出屏幕了
    spot.push(new AMap.Marker({ content: label, anchor: 'bottom-center', position: [o.lng, o.lat], offset: new AMap.Pixel(0, -24), zIndex: 150, bubble: true }))
    map.add(spot)
  }

  // ---------- 点车或订单看详情 ----------
  const info = new AMap.InfoWindow({ offset: new AMap.Pixel(0, -18), closeWhenClickMap: true })
  info.on('close', () => { if (selected) { selected = null; drawSpotlight() } })
  function showInfo() {
    if (!selected) return
    const item = (selected.type === 'driver' ? latest.drivers : latest.orders).find((x) => x.id === selected.id)
    if (!item) { info.close(); return }
    info.setContent(selected.type === 'driver' ? driverInfoHtml(item, latest.orders.find((o) => o.driverId === item.id)) : orderInfoHtml(item))
    info.open(map, [item.lng, item.lat])
  }
  function select(sel) { selected = sel; showInfo(); drawSpotlight() }

  // ---------- 动画：有车在开时才跑 ----------
  let frame = 0
  function tick() {
    frame = 0
    const now = performance.now()
    drawLines(drawCars(now))
    if (latest.drivers.length <= FEW && fleet.moving(now)) frame = requestAnimationFrame(tick)
  }

  const paint = () => {
    const { url, zoom } = CAR[theme]
    el.style.setProperty('--sheet', `url(${url})`)
    el.style.setProperty('--sheet-zoom', zoom)
    setTheme(theme)
  }
  paint()

  return {
    // layers：图层开关，{ available, busy, orders }
    render(snapshot, on) {
      const first = latest !== snapshot
      latest = snapshot
      layers = on
      if (first) fleet.update(snapshot.drivers, performance.now())
      drawCrowd()
      pickups.setData(on.orders ? snapshot.orders.filter((o) => !isPending(o)).map((o) => ({ lnglat: [o.lng, o.lat], style: 0, id: o.id })) : [])
      drawWaiting()
      drawSpotlight()
      showInfo()
      if (snapshot.drivers.length > FEW) {
        drawLines(new Map(snapshot.drivers.map((d) => [d.id, [d.lng, d.lat]])))
        drawCars(0)                                            // 从车少变成车多：把标记撤掉
      } else if (!frame) frame = requestAnimationFrame(tick)
    },
    setTheme(next) {
      theme = next
      color = PALETTE[next]
      paint()
      crowd.setStyle(carStyles())
      pickups.setStyle(ringStyles())
      lines.forEach((l) => l.setOptions({ strokeColor: color.wait }))
      if (latest) drawSpotlight()
    },
    destroy() { cancelAnimationFrame(frame); map.destroy() },
  }
}
