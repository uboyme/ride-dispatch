import AMapLoader from '@amap/amap-jsapi-loader'
import { COLORS, DRIVER_STATUS_TEXT, ORDER_STATUS_TEXT, driverColor, isPending, showDriver } from '../colors.js'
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

const fmt = (n) => n.toFixed(5)

export async function createAmapRenderer(el, { key, securityCode, center, mapStyle }) {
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
  map.addControl(new AMap.ToolBar({ position: 'RT', offset: new AMap.Pixel(16, 72) }))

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

  // 点击司机 / 乘客：弹出信息窗体，显示编号、状态、坐标
  const info = new AMap.InfoWindow({ offset: new AMap.Pixel(0, -8), closeWhenClickMap: true })
  let latest = null   // 最近一次快照，用来在弹窗里查司机 → 订单的关系

  drivers.on('click', (e) => {
    const d = e.data
    const order = latest?.orders.find((o) => o.driverId === d.id)
    info.setContent(`<div class="info">
      <div class="info-title"><i class="dot" style="background:${driverColor(d.status)}"></i>司机 #${d.id}</div>
      <div class="info-row">状态：${DRIVER_STATUS_TEXT[d.status] ?? d.status}</div>
      <div class="info-row">位置：${fmt(d.lnglat[0])}, ${fmt(d.lnglat[1])}</div>
      ${order ? `<div class="info-row">正在去接：订单 #${order.id}</div>` : ''}
    </div>`)
    info.open(map, d.lnglat)
  })
  passengers.on('click', (e) => {
    const o = e.data
    info.setContent(`<div class="info">
      <div class="info-title"><i class="dot" style="background:${isPending(o) ? COLORS.pending : COLORS.pickup}"></i>订单 #${o.id}</div>
      <div class="info-row">状态：${ORDER_STATUS_TEXT[o.status] ?? o.status}</div>
      <div class="info-row">上车点：${fmt(o.lnglat[0])}, ${fmt(o.lnglat[1])}</div>
      ${o.driverId != null ? `<div class="info-row">司机：#${o.driverId}</div>` : ''}
    </div>`)
    info.open(map, o.lnglat)
  })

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
