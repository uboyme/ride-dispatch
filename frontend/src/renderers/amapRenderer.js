import AMapLoader from '@amap/amap-jsapi-loader'
import { COLORS, driverInfoHtml, isPending, orderInfoHtml, showDriver } from '../colors.js'
import { DriverStatus } from '../api.js'

// 高德地图渲染：2000 个司机点用"海量点"图层（MassMarks）一次画完，
// 不能每个司机建一个 Marker，那样会创建 2000 个 DOM 元素，地图会很卡。

function dotIcon(color, r, ring = false) {
  const s = r * 2 + 4
  const c = s / 2
  const svg = ring
    ? `<svg xmlns="http://www.w3.org/2000/svg" width="${s}" height="${s}"><circle cx="${c}" cy="${c}" r="${r}" fill="#fff" stroke="${color}" stroke-width="2.5"/></svg>`
    : `<svg xmlns="http://www.w3.org/2000/svg" width="${s}" height="${s}"><circle cx="${c}" cy="${c}" r="${r}" fill="${color}" stroke="#fff" stroke-width="1.5"/></svg>`
  return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg)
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
    style: [style(COLORS.available, 4), style(COLORS.dispatched, 5), style(COLORS.inService, 4)],
  })
  drivers.setMap(map)

  // 乘客上车点：0 等待派单（实心红）、1 司机正在去接（橙色圆环）
  const passengers = new AMap.MassMarks([], {
    zIndex: 130,
    cursor: 'pointer',
    style: [style(COLORS.pending, 6), style(COLORS.pickup, 6, true)],
  })
  passengers.setMap(map)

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
    if (move) map.setZoomAndCenter(Math.max(map.getZoom(), 16), pos)
  }
  info.on('close', () => { if (selected) { selected = null; map.remove(halo); onSelect?.(null) } })

  // 点击地图上的点：通知外面（列表跟着选中、滚动过去）
  drivers.on('click', (e) => { selected = { type: 'driver', id: e.data.id }; showSelected(false); onSelect?.(selected) })
  passengers.on('click', (e) => { selected = { type: 'order', id: e.data.id }; showSelected(false); onSelect?.(selected) })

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

      passengers.setData(layers.orders ? snapshot.orders.map((o) => ({
        lnglat: [o.lng, o.lat], style: isPending(o) ? 0 : 1, id: o.id, status: o.status, driverId: o.driverId,
      })) : [])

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
