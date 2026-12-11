import AMapLoader from '@amap/amap-jsapi-loader'
import { COLORS, isPending } from '../colors.js'
import { DriverStatus } from '../api.js'

// 高德地图渲染：2000 个司机点用"海量点"图层（MassMarks）一次画完，
// 不能每个司机建一个 Marker，那样会创建 2000 个 DOM 元素，地图会很卡。

function dotIcon(color, r, ring = false) {
  const s = r * 2 + 4
  const c = s / 2
  const svg = ring
    ? `<svg xmlns="http://www.w3.org/2000/svg" width="${s}" height="${s}"><circle cx="${c}" cy="${c}" r="${r}" fill="none" stroke="${color}" stroke-width="2"/></svg>`
    : `<svg xmlns="http://www.w3.org/2000/svg" width="${s}" height="${s}"><circle cx="${c}" cy="${c}" r="${r}" fill="${color}" stroke="#0b1220" stroke-width="1"/></svg>`
  return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg)
}

export async function createAmapRenderer(el, { key, securityCode, center }) {
  // 安全密钥必须在加载 JS API 之前设置
  window._AMapSecurityConfig = { securityJsCode: securityCode }
  const AMap = await AMapLoader.load({ key, version: '2.0', plugins: ['AMap.Scale'] })

  const map = new AMap.Map(el, {
    zoom: 14,
    center,
    mapStyle: 'amap://styles/darkblue',
    viewMode: '2D',
  })
  map.addControl(new AMap.Scale())

  const style = (color, r, ring) => ({
    url: dotIcon(color, r, ring),
    size: new AMap.Size(r * 2 + 4, r * 2 + 4),
    anchor: new AMap.Pixel(r + 2, r + 2),
  })

  // 司机：样式下标 0 空闲、1 已派单、2 服务中
  const drivers = new AMap.MassMarks([], {
    zIndex: 120,
    style: [style(COLORS.available, 3), style(COLORS.dispatched, 4), style(COLORS.inService, 3)],
  })
  drivers.setMap(map)

  // 乘客上车点：0 等待派单（实心红）、1 司机正在去接（橙色圆环）
  const passengers = new AMap.MassMarks([], {
    zIndex: 130,
    style: [style(COLORS.pending, 5), style(COLORS.pickup, 5, true)],
  })
  passengers.setMap(map)

  // 司机 → 乘客 的连线，每次刷新整组替换
  let lines = new AMap.OverlayGroup()
  map.add(lines)

  return {
    render(snapshot) {
      const pos = new Map()
      const driverData = snapshot.drivers.map((d) => {
        pos.set(d.id, [d.lng, d.lat])
        return { lnglat: [d.lng, d.lat], style: d.status - DriverStatus.AVAILABLE, id: d.id }
      })
      drivers.setData(driverData)

      passengers.setData(snapshot.orders.map((o) => ({
        lnglat: [o.lng, o.lat], style: isPending(o) ? 0 : 1, id: o.id,
      })))

      const next = new AMap.OverlayGroup()
      for (const o of snapshot.orders) {
        const from = o.driverId != null && pos.get(o.driverId)
        if (!from) continue
        next.addOverlay(new AMap.Polyline({
          path: [from, [o.lng, o.lat]],
          strokeColor: COLORS.pickup,
          strokeOpacity: 0.7,
          strokeWeight: 1.5,
          zIndex: 110,
        }))
      }
      map.remove(lines)
      map.add(next)
      lines = next
    },
    destroy() {
      map.destroy()
    },
  }
}
