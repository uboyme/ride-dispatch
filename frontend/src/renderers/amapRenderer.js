import AMapLoader from '@amap/amap-jsapi-loader'
import { COLORS, driverInfoHtml, isPending, orderInfoHtml, showDriver } from '../colors.js'
import { DriverStatus } from '../api.js'
import { candidatesOf, spotlightOrder, spotText } from '../geo.js'

// 高德地图渲染：2000 个司机点用"海量点"图层（MassMarks）一次画完，
// 不能每个司机建一个 Marker，那样会创建 2000 个 DOM 元素，地图会很卡。

// 海量点的图标用位图（PNG）：一开始用的是 SVG，结果海量点一个都没画出来，底图也空白，
// 控制台在渲染循环里不停报 Uncaught (in promise) null（高德把图标转成 WebGL 纹理时，SVG 很可能解码失败）。
// 所以用 Canvas 画一个圆，再导出成 PNG。按 2 倍分辨率画，高分屏上不发虚
function dotIcon(color, r, ring = false) {
  const scale = 2
  const s = r * 2 + 4
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = s * scale
  const ctx = canvas.getContext('2d')
  ctx.scale(scale, scale)
  ctx.beginPath()
  ctx.arc(s / 2, s / 2, r, 0, Math.PI * 2)
  if (ring) {
    ctx.fillStyle = '#fff'; ctx.fill()
    ctx.strokeStyle = color; ctx.lineWidth = 2.5; ctx.stroke()
  } else {
    ctx.fillStyle = color; ctx.fill()
    ctx.strokeStyle = '#fff'; ctx.lineWidth = 1.5; ctx.stroke()
  }
  return canvas.toDataURL('image/png')
}

export async function createAmapRenderer(el, { key, securityCode, center, mapStyle, onSelect }) {
  // 安全密钥必须在加载 JS API 之前设置
  window._AMapSecurityConfig = { securityJsCode: securityCode }
  const AMap = await AMapLoader.load({ key, version: '2.0', plugins: ['AMap.Scale', 'AMap.ToolBar'] })

  const map = new AMap.Map(el, {
    zoom: 14,
    center,
    mapStyle: mapStyle || 'amap://styles/normal',
    viewMode: '2D',
    // 只显示底色、道路、建筑，不显示医院、商场这些兴趣点，地图更干净，司机的点更突出
    features: ['bg', 'road', 'building'],
  })
  map.addControl(new AMap.Scale({ position: 'LB', offset: new AMap.Pixel(16, 16) }))
  map.addControl(new AMap.ToolBar({ position: 'RT', offset: new AMap.Pixel(12, 12) }))

  const style = (color, r, ring) => ({
    url: dotIcon(color, r, ring),
    size: new AMap.Size(r * 2 + 4, r * 2 + 4),
    anchor: new AMap.Pixel(r + 2, r + 2),
  })

  // 司机：样式下标 0 空闲、1 已派单、2 服务中
  const drivers = new AMap.MassMarks([], {
    zIndex: 120,
    cursor: 'pointer',
    style: [style(COLORS.available, 5), style(COLORS.dispatched, 6), style(COLORS.inService, 4.5)],
  })
  drivers.setMap(map)

  // 司机正在去接的乘客：橙色圆环（数量多，用海量点）
  const passengers = new AMap.MassMarks([], {
    zIndex: 130,
    cursor: 'pointer',
    style: [style(COLORS.pickup, 6, true)],
  })
  passengers.setMap(map)

  // 等待派单的乘客：带"水波纹"动画的标记。同一时刻只有几单，用普通 Marker 就行，按订单号复用
  const pendingMarkers = new Map()
  function syncPendingMarkers(orders) {
    const alive = new Set()
    for (const o of orders) {
      alive.add(o.id)
      let m = pendingMarkers.get(o.id)
      if (!m) {
        m = new AMap.Marker({
          content: '<div class="ripple"><i></i></div>',
          offset: new AMap.Pixel(-9, -9),
          zIndex: 135,
          cursor: 'pointer',
          extData: o.id,
        })
        m.on('click', () => { selected = { type: 'order', id: o.id }; showSelected(false); onSelect?.(selected); drawSpotlight() })
        pendingMarkers.set(o.id, m)
        map.add(m)
      }
      m.setPosition([o.lng, o.lat])
    }
    for (const [id, m] of pendingMarkers) {
      if (!alive.has(id)) { map.remove(m); pendingMarkers.delete(id) }
    }
  }

  // 派单聚光：给一单等待派单的订单画出派单半径圈，连线指向圈内最近的 10 位空闲司机，
  // 也就是后端贪心派单会按顺序去尝试的候选人
  const radius = new AMap.Circle({
    radius: 400,
    strokeColor: COLORS.pending,
    strokeOpacity: 0.45,
    strokeWeight: 1.5,
    strokeStyle: 'dashed',
    strokeDasharray: [8, 6],
    fillColor: COLORS.pending,
    fillOpacity: 0.05,
    bubble: true,
    zIndex: 100,
  })
  const spotlightLabel = new AMap.Marker({ anchor: 'bottom-center', zIndex: 150, bubble: true })
  let spotlightLines = new AMap.OverlayGroup()
  let spotlightOn = false

  function drawSpotlight() {
    const o = spotlightOrder(latest, selected)
    map.remove(spotlightLines)
    spotlightLines = new AMap.OverlayGroup()
    if (!o || !currentLayers?.orders) {
      if (spotlightOn) { map.remove([radius, spotlightLabel]); spotlightOn = false }
      return
    }
    const { top, rangeKm } = candidatesOf(o, latest)
    top.forEach((c, i) => {
      spotlightLines.addOverlay(new AMap.Polyline({
        path: [[o.lng, o.lat], [c.driver.lng, c.driver.lat]],
        strokeColor: i === 0 ? COLORS.available : COLORS.pending,
        strokeOpacity: i === 0 ? 0.95 : 0.35,
        strokeWeight: i === 0 ? 3 : 1.2,
        strokeStyle: i === 0 ? 'solid' : 'dashed',
        showDir: i === 0,
        zIndex: 105,
        bubble: true,
      }))
    })
    radius.setCenter([o.lng, o.lat])
    radius.setRadius(rangeKm * 1000)
    // 标签放在圈的正上方（纬度 1 度约 111 公里）
    spotlightLabel.setPosition([o.lng, o.lat + rangeKm / 111])
    spotlightLabel.setContent(`<div class="spot-label">${spotText(o, top)}</div>`)
    if (!spotlightOn) { map.add([radius, spotlightLabel]); spotlightOn = true }
    map.add(spotlightLines)
  }
  let currentLayers = null

  // 选中的司机 / 乘客：外面套一个高亮圆圈，并弹出信息窗体
  const info = new AMap.InfoWindow({ offset: new AMap.Pixel(0, -12), closeWhenClickMap: true })
  const halo = new AMap.Marker({
    content: '<div class="halo"></div>',
    offset: new AMap.Pixel(-14, -14),
    zIndex: 140,
    bubble: true,
  })
  let latest = null      // 最近一次快照
  let selected = null    // { type: 'driver' | 'order', id }

  function find(sel) {
    if (!latest || !sel) return null
    return sel.type === 'driver'
      ? latest.drivers.find((d) => d.id === sel.id)
      : latest.orders.find((o) => o.id === sel.id)
  }
  function showSelected(move) {
    const item = find(selected)
    if (!item) { map.remove(halo); info.close(); return }
    const pos = [item.lng, item.lat]
    halo.setPosition(pos)
    map.add(halo)
    info.setContent(selected.type === 'driver'
      ? driverInfoHtml(item, latest.orders.find((o) => o.driverId === item.id))
      : orderInfoHtml(item))
    info.open(map, pos)
    // 订单放大到 17 级，派单圈和候选司机的连线看得清楚
    if (move) map.setZoomAndCenter(Math.max(map.getZoom(), selected.type === 'order' ? 17 : 16), pos)
  }
  info.on('close', () => { if (selected) { selected = null; map.remove(halo); onSelect?.(null); drawSpotlight() } })

  // 点击地图上的点：通知外面（列表跟着选中、滚动过去）
  drivers.on('click', (e) => { selected = { type: 'driver', id: e.data.id }; showSelected(false); onSelect?.(selected); drawSpotlight() })
  passengers.on('click', (e) => { selected = { type: 'order', id: e.data.id }; showSelected(false); onSelect?.(selected); drawSpotlight() })

  // 司机 → 乘客 的连线，每次刷新整组替换
  let lines = new AMap.OverlayGroup()
  map.add(lines)

  return {
    // layers：图层开关，{ available, dispatched, inService, orders, lines }
    render(snapshot, layers) {
      latest = snapshot
      const pos = new Map()
      const driverData = []
      for (const d of snapshot.drivers) {
        pos.set(d.id, [d.lng, d.lat])
        if (showDriver(d.status, layers)) {
          driverData.push({ lnglat: [d.lng, d.lat], style: d.status - DriverStatus.AVAILABLE, id: d.id, status: d.status })
        }
      }
      drivers.setData(driverData)

      currentLayers = layers
      passengers.setData(layers.orders ? snapshot.orders.filter((o) => !isPending(o)).map((o) => ({
        lnglat: [o.lng, o.lat], style: 0, id: o.id, status: o.status, driverId: o.driverId,
      })) : [])
      syncPendingMarkers(layers.orders ? snapshot.orders.filter(isPending) : [])
      drawSpotlight()

      const next = new AMap.OverlayGroup()
      for (const o of layers.lines ? snapshot.orders : []) {
        const from = o.driverId != null && pos.get(o.driverId)
        if (!from) continue
        next.addOverlay(new AMap.Polyline({
          path: [from, [o.lng, o.lat]],
          strokeColor: COLORS.pickup,
          strokeOpacity: 0.85,
          strokeWeight: 2,
          strokeStyle: 'dashed',
          strokeDasharray: [6, 4],
          zIndex: 110,
        }))
      }
      map.remove(lines)
      map.add(next)
      lines = next

      // 选中的司机会移动：高亮圈和弹窗跟着走
      if (selected) showSelected(false)
    },
    // 列表里点了某一项：地图飞过去并弹窗；传 null 取消选中
    focus(sel) {
      selected = sel
      if (sel) showSelected(true)
      else { map.remove(halo); info.close() }
      drawSpotlight()
    },
    // 底图风格：标准 / 浅色 / 深色
    setMapStyle(style) {
      map.setMapStyle(style)
    },
    destroy() {
      map.destroy()
    },
  }
}
