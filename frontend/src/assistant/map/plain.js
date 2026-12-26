import { carEl, pinEl, pulseEl } from './marks.js'

// 简易底图：没配高德 Key，或者高德加载失败时用。没有街道，但路线、车和镜头都一样，叫车不受影响

const NS = 'http://www.w3.org/2000/svg'
const LNG = 0.77 * 111_000, LAT = 111_000

export function createPlainMap(el, { center, theme }) {
  const root = document.createElement('div')
  root.className = 'tm-plain'
  const svg = document.createElementNS(NS, 'svg')
  root.append(svg)
  el.append(root)

  const lines = {}
  const pins = {}
  const mark = carEl()
  const pulse = pulseEl()
  let carState = null, pulsePos = null, dotList = []
  const dotLayer = document.createElementNS(NS, 'g')
  svg.append(dotLayer)
  // view：屏幕中心对应的位置、每米几个像素。want 是要去的视野，慢慢靠过去
  let view = { c: center, k: 0.09, x: 0, y: 0 }
  let want = null
  let raf = 0

  const px = (p) => [
    root.clientWidth / 2 + (p[0] - view.c[0]) * LNG * view.k + view.x,
    root.clientHeight / 2 - (p[1] - view.c[1]) * LAT * view.k + view.y,
  ]
  const place = (node, p) => { const [x, y] = px(p); node.style.transform = `translate(${x}px, ${y}px)` }

  function drawLine(l) {
    const d = 'M' + l.points.map((p) => px(p).map((v) => v.toFixed(1)).join(' ')).join('L')
    l.casing.setAttribute('d', d)
    l.body.setAttribute('d', d)
  }
  function drawAll() {
    Object.values(lines).forEach((l) => l.points && drawLine(l))
    Object.values(pins).forEach((p) => place(p.el, p.pos))
    if (carState) place(mark.el, carState)
    if (pulsePos) place(pulse, pulsePos)
    ;[...dotLayer.children].forEach((c, i) => {
      const [x, y] = px(dotList[i])
      c.setAttribute('transform', `translate(${x} ${y}) rotate(${(dotList[i][2] % 8) * 45})`)
    })
  }
  function animate() {
    raf = 0
    if (!want) return
    const e = 0.14
    view = {
      c: view.c.map((v, i) => v + (want.c[i] - v) * e),
      k: view.k + (want.k - view.k) * e, x: view.x + (want.x - view.x) * e, y: view.y + (want.y - view.y) * e,
    }
    if (Math.abs(view.k / want.k - 1) < 0.001 && Math.abs(view.x - want.x) + Math.abs(view.y - want.y) < 0.5
      && Math.abs(view.c[0] - want.c[0]) < 1e-6) { view = want; want = null }
    drawAll()
    if (want) raf = requestAnimationFrame(animate)
  }
  const observer = new ResizeObserver(drawAll)
  observer.observe(root)

  const api = {
    setTheme(next) {
      theme = next
      el.dataset.theme = next
      mark.setTheme(next)
    },
    tag: mark.setTag,
    line(id, points, style) {
      let l = lines[id]
      if (!points || points.length < 2) { if (l) { l.points = null; l.g.style.display = 'none' } return }
      if (!l) {
        const g = document.createElementNS(NS, 'g')
        const make = () => {
          const p = document.createElementNS(NS, 'path')
          p.setAttribute('fill', 'none'); p.setAttribute('stroke-linejoin', 'round'); p.setAttribute('stroke-linecap', 'round')
          g.append(p)
          return p
        }
        l = lines[id] = { g, casing: make(), body: make() }
        id === 'base' ? svg.insertBefore(g, dotLayer) : svg.append(g)
      }
      l.points = points
      l.g.style.display = ''
      l.casing.setAttribute('stroke', theme === 'day' ? '#fff' : style.glow ? '#ffb03a40' : 'none')
      l.casing.setAttribute('stroke-width', style.width + (theme === 'night' ? 14 : 5))
      l.body.setAttribute('stroke-width', style.width)
      l.body.setAttribute('stroke', style.color)
      l.body.setAttribute('stroke-dasharray', style.dashed ? '10 9' : 'none')
      drawLine(l)
    },
    pin(kind, pos, label) {
      let p = pins[kind]
      if (!pos) { p?.el.remove(); delete pins[kind]; return }
      if (!p) { p = pins[kind] = pinEl(kind); root.append(p.el) }
      p.pos = pos
      p.setLabel(label)
      place(p.el, pos)
    },
    car(pos, angle) {
      carState = pos
      if (!pos) { mark.el.remove(); return }
      if (!mark.el.isConnected) root.append(mark.el)
      mark.turn(angle)
      place(mark.el, pos)
    },
    pulse(pos) {
      pulsePos = pos
      if (!pos) { pulse.remove(); return }
      root.prepend(pulse)
      place(pulse, pos)
    },
    dots(list) {
      dotList = list
      dotLayer.replaceChildren(...list.map(() => {
        const c = document.createElementNS(NS, 'g')
        c.innerHTML = '<rect x="-5" y="-10" width="10" height="20" rx="4" fill="#fff" stroke="#8fa0b8"/><rect x="-3.6" y="-4" width="7.2" height="8" rx="2" fill="#26324a"/>'
        return c
      }))
      drawAll()
    },
    fit(points, pad, maxZoom) {
      const xs = points.map((p) => p[0]), ys = points.map((p) => p[1])
      const lo = [Math.min(...xs), Math.min(...ys)], hi = [Math.max(...xs), Math.max(...ys)]
      const w = Math.max(80, root.clientWidth - pad.left - pad.right), h = Math.max(80, root.clientHeight - pad.top - pad.bottom)
      const most = 2 ** maxZoom / 156543 / 0.77      // 和高德的缩放级别大致对应
      const k = Math.min(w / Math.max(1, (hi[0] - lo[0]) * LNG), h / Math.max(1, (hi[1] - lo[1]) * LAT), most)
      want = { c: [(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2], k, x: (pad.left - pad.right) / 2, y: (pad.top - pad.bottom) / 2 }
      if (!raf) raf = requestAnimationFrame(animate)
    },
    onUserMove() {},
    planRoute: async () => null,
    searchPlace: null,
    destroy() { cancelAnimationFrame(raf); observer.disconnect(); root.remove() },
  }
  api.setTheme(theme)
  return api
}
