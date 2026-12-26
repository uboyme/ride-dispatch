import AMapLoader from '@amap/amap-jsapi-loader'
import { carEl, pinEl, pulseEl } from './marks.js'

// 高德底图。只负责把东西画上去，什么时候画什么由 scene.js 决定

export async function createAmap(el, { key, securityCode, center }) {
  window._AMapSecurityConfig = { securityJsCode: securityCode }   // 必须在加载之前设置
  const AMap = await AMapLoader.load({ key, version: '2.0', plugins: ['AMap.Driving', 'AMap.AutoComplete'] })

  const map = new AMap.Map(el, {
    zoom: 13.5, center, viewMode: '2D',
    mapStyle: 'amap://styles/whitesmoke',
    features: ['bg', 'road', 'building'],      // 不显示商店、医院这些点，路线和车更清楚
  })

  const lines = new Map()
  const pins = new Map()

  // 看不见的线，只用来告诉地图"把这些点都放进视野"
  const frame = new AMap.Polyline({ path: [center, center], strokeOpacity: 0, strokeWeight: 1, bubble: true })
  map.add(frame)

  const mark = carEl()
  const car = new AMap.Marker({ content: mark.el, anchor: 'center', zIndex: 140, bubble: true })
  let carOn = false

  const pulse = new AMap.Marker({ content: pulseEl(), anchor: 'center', zIndex: 110, bubble: true })

  // 空闲车可能有上千辆，用一次画完的"海量点"，不能一辆一个标记
  const dots = new AMap.MassMarks([], {
    zIndex: 90, cursor: 'default',
    style: [{ url: dotPng(), size: new AMap.Size(14, 14), anchor: new AMap.Pixel(7, 7) }],
  })
  dots.setMap(map)

  return {
    line(id, points, style) {
      let l = lines.get(id)
      if (!points || points.length < 2) { if (l) l.hide(); return }
      if (!l) {
        l = new AMap.Polyline({
          path: points, isOutline: true, outlineColor: '#ffffff', borderWeight: 2.5,
          lineJoin: 'round', lineCap: 'round', zIndex: id === 'ahead' ? 60 : 50, bubble: true,
        })
        lines.set(id, l)
        map.add(l)
      }
      if (l.__points !== points) { l.__points = points; l.setPath(points) }      // 车在动时每秒来几十次，没变的线不重画
      // 样式没变就不重复设：车在动的时候这里每秒会走几十次
      const sig = `${style.color}|${style.width}|${!!style.dashed}`
      if (l.__sig !== sig) {
        l.__sig = sig
        l.setOptions({
          strokeColor: style.color, strokeWeight: style.width,
          strokeStyle: style.dashed ? 'dashed' : 'solid', strokeDasharray: [10, 8],
        })
      }
      l.show()
    },
    pin(kind, pos, label) {
      let p = pins.get(kind)
      if (!pos) { if (p) { map.remove(p.marker); pins.delete(kind) } return }
      if (!p) {
        const m = pinEl(kind)
        p = { ...m, marker: new AMap.Marker({ content: m.el, anchor: 'center', zIndex: 120, bubble: true, position: pos }) }
        pins.set(kind, p)
        map.add(p.marker)
      }
      p.marker.setPosition(pos)
      p.setLabel(label)
    },
    car(pos, angle) {
      if (!pos) { if (carOn) { map.remove(car); carOn = false } return }
      car.setPosition(pos)
      mark.turn(angle)
      if (!carOn) { map.add(car); carOn = true }
    },
    pulse(pos) {
      if (!pos) { map.remove(pulse); return }
      pulse.setPosition(pos)
      map.add(pulse)
    },
    dots: (list) => dots.setData(list.map((p) => ({ lnglat: p, style: 0 }))),
    // pad：面板挡住的部分不算视野。高德的顺序是 上、下、左、右
    fit(points, pad, maxZoom) {
      frame.setPath(points.length > 1 ? points : [points[0], points[0]])
      map.setFitView([frame], false, [pad.top, pad.bottom, pad.left, pad.right], maxZoom)
    },
    onUserMove(cb) {
      map.on('dragstart', cb)
      el.addEventListener('wheel', cb, { passive: true })
    },
    // 下单前看看大概怎么走。下单后用后端给的路线（司机走的也是那条）
    planRoute: (from, to) => new Promise((resolve) => {
      new AMap.Driving({}).search(new AMap.LngLat(...from), new AMap.LngLat(...to), (status, result) => {
        const steps = status === 'complete' ? result.routes?.[0]?.steps ?? [] : []
        const path = steps.flatMap((s) => s.path.map((p) => [p.lng, p.lat]))
        resolve(path.length > 1 ? [from, ...path, to] : null)
      })
    }),
    // 直接下单页的地点提示
    searchPlace: (words) => new Promise((resolve) => {
      new AMap.AutoComplete({ city: '北京', citylimit: true }).search(words, (status, result) => {
        const tips = status === 'complete' ? result.tips ?? [] : []
        resolve(tips.filter((t) => t.location?.lng).slice(0, 6)
          .map((t) => ({ name: t.name, district: t.district || '', lng: t.location.lng, lat: t.location.lat })))
      })
    }),
    destroy: () => map.destroy(),
  }
}

// 海量点只认位图。按 2 倍画，高分屏上不发虚
function dotPng() {
  const c = document.createElement('canvas')
  c.width = c.height = 28
  const g = c.getContext('2d')
  g.arc(14, 14, 9.5, 0, Math.PI * 2)
  g.fillStyle = '#1d9e75'; g.fill()
  g.strokeStyle = '#fff'; g.lineWidth = 4; g.stroke()
  return c.toDataURL('image/png')
}
