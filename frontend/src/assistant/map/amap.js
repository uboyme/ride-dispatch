import { loadAmap } from '../../shared/amapBase.js'
import { carEl, carIcons, pinEl, pulseEl } from './marks.js'

// 高德底图。只负责把东西画上去，什么时候画什么由 scene.js 决定

const CASING = { day: '#ffffff', night: '#ffb03a' }      // 路线的描边：白天白边，夜里发光

export async function createAmap(el, { key, securityCode, center, theme }) {
  const base = await loadAmap(el, { key, securityCode, center, zoom: 14, theme, plugins: ['AMap.Driving', 'AMap.AutoComplete'] })
  const { AMap, map } = base
  const icons = await carIcons()

  const lines = new Map()
  const pins = new Map()

  // 看不见的线，只用来告诉地图"把这些点都放进视野"
  const frame = new AMap.Polyline({ path: [center, center], strokeOpacity: 0, strokeWeight: 1, bubble: true })
  map.add(frame)

  const mark = carEl()
  const car = new AMap.Marker({ content: mark.el, anchor: 'top-left', zIndex: 140, bubble: true })
  let carOn = false
  const pulse = new AMap.Marker({ content: pulseEl(), anchor: 'center', zIndex: 110, bubble: true })

  // 空闲车可能有上千辆，用一次画完的"海量点"，不能一辆一个标记
  const dots = new AMap.MassMarks([], {
    zIndex: 90, cursor: 'default',
    style: icons.map((url) => ({ url, size: new AMap.Size(40, 40), anchor: new AMap.Pixel(20, 20) })),
  })
  dots.setMap(map)

  function polyline(z) {
    const l = new AMap.Polyline({ path: [center, center], lineJoin: 'round', lineCap: 'round', zIndex: z, bubble: true })
    map.add(l)
    return l
  }

  const api = {
    setTheme(next) {
      theme = next
      base.setTheme(next)
      mark.setTheme(next)
    },
    line(id, points, style) {
      let l = lines.get(id)
      if (!points || points.length < 2) { l?.all.forEach((x) => x.hide()); return }
      if (!l) {
        const z = id === 'ahead' ? 74 : 70
        // 从下到上：外圈光、内圈光（或白边）、线本身
        l = { all: [polyline(z), polyline(z + 1), polyline(z + 2)] }
        lines.set(id, l)
      }
      // 车在动时每秒来几十次，没变的线和样式不重设
      if (l.points !== points) { l.points = points; l.all.forEach((x) => x.setPath(points)) }
      const sig = `${theme}|${style.color}|${style.width}|${!!style.dashed}|${!!style.glow}`
      if (l.sig !== sig) {
        l.sig = sig
        const casing = CASING[theme], w = style.width, night = theme === 'night'
        const dash = { strokeStyle: style.dashed ? 'dashed' : 'solid', strokeDasharray: [12, 9] }
        const halo = night && style.glow
        l.all[0].setOptions({ strokeColor: casing, strokeWeight: w * 4.4, strokeOpacity: halo ? 0.13 : 0 })
        l.all[1].setOptions({ strokeColor: casing, strokeWeight: halo ? w * 2.4 : w + 5, strokeOpacity: halo ? 0.28 : night ? 0 : 1 })
        l.all[2].setOptions({ strokeColor: style.color, strokeWeight: w, strokeOpacity: 1, ...dash })
      }
      l.all.forEach((x) => x.show())
    },
    pin(kind, pos, label) {
      let p = pins.get(kind)
      if (!pos) { if (p) { map.remove(p.marker); pins.delete(kind) } return }
      if (!p) {
        const m = pinEl(kind)
        p = { ...m, marker: new AMap.Marker({ content: m.el, anchor: 'bottom-center', zIndex: 120, bubble: true, position: pos }) }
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
    tag: mark.setTag,
    pulse(pos) {
      if (!pos) { map.remove(pulse); return }
      pulse.setPosition(pos)
      map.add(pulse)
    },
    dots: (list) => dots.setData(list.map(([lng, lat, id]) => ({ lnglat: [lng, lat], style: id % icons.length }))),
    // pad：气泡挡住的部分不算视野。高德的顺序是 上、下、左、右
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
    // 直接下单时的地点提示
    searchPlace: (words) => new Promise((resolve) => {
      new AMap.AutoComplete({ city: '北京', citylimit: true }).search(words, (status, result) => {
        const tips = status === 'complete' ? result.tips ?? [] : []
        resolve(tips.filter((t) => t.location?.lng).slice(0, 6)
          .map((t) => ({ name: t.name, district: t.district || '', lng: t.location.lng, lat: t.location.lat })))
      })
    }),
    destroy: () => map.destroy(),
  }
  api.setTheme(theme)
  return api
}
