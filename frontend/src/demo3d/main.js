import AMapLoader from '@amap/amap-jsapi-loader'
import { ahead, measure, meters, pointAt, turnTowards } from '../assistant/map/path.js'
import { FACES } from './xiaopai.js'
import carDay from './car-day.webp'
import carNight from './car-night.webp'

// 小样：只为了看真的高德 3D 底图好不好看，不接后端。看完就删，不合进主分支

const $ = (id) => document.getElementById(id)
const fail = (t) => { $('err').style.display = 'block'; $('err').textContent += t + '\n' }
window.addEventListener('error', (e) => fail(e.message))
window.addEventListener('unhandledrejection', (e) => fail(String(e.reason?.message ?? e.reason ?? '未知错误')))

const FROM = [116.4395, 39.9235], TO = [116.459288, 39.910882]      // 东大桥附近 → 国贸商城
const THEMES = {
  day: { styles: [['whitesmoke', '远山黛'], ['macaron', '马卡龙'], ['fresh', '草色青'], ['light', '月光银'], ['normal', '标准']],
    sky: '#bfe0fa', roof: 'ffffffff', wall: 'ffdfe8f3', line: '#ff5a36', casing: '#ffffff', pin: '#ff5a36', sheet: carDay, size: 84 },
  night: { styles: [['darkblue', '极夜蓝'], ['blue', '靛青蓝'], ['dark', '幻影黑'], ['grey', '雅士灰']],
    sky: '#0d1330', roof: 'ff3d4a92', wall: 'ff232c63', line: '#ffd24a', casing: '#ffb03a', pin: '#ffd24a', sheet: carNight, size: 84 * 112 / 34 },
}
const h = new Date().getHours()
let theme = h >= 18 || h < 6 ? 'night' : 'day'
let chase = true

if (!import.meta.env.VITE_AMAP_KEY) fail('没有读到高德 Key：确认 frontend/.env.local 在，然后重新 npm run dev')
window._AMapSecurityConfig = { securityJsCode: import.meta.env.VITE_AMAP_SECURITY_CODE }
const AMap = await AMapLoader.load({ key: import.meta.env.VITE_AMAP_KEY, version: '2.0', plugins: ['AMap.Driving', 'AMap.Buildings'] })

let map, buildings, parts
const mk = (html) => { const d = document.createElement('div'); d.innerHTML = html; return d.firstElementChild }
const carBox = mk('<div class="car"><i></i><div class="tag"><em>京A·12345</em><span></span></div></div>')

function build() {
  map?.destroy()
  const t = THEMES[theme]
  document.body.className = theme
  $('theme').textContent = theme === 'night' ? '现在是夜景，切到白天' : '现在是白天，切到夜景'
  $('style').innerHTML = t.styles.map(([v, n]) => `<option value="${v}">${n}</option>`).join('')
  map = new AMap.Map('map', {
    viewMode: '3D', pitch: Number($('pitch').value), zoom: Number($('zoom').value), center: FROM,
    mapStyle: `amap://styles/${t.styles[0][0]}`, skyColor: t.sky, features: ['bg', 'road'], showBuildingBlock: false,
    zooms: [3, 20], rotateEnable: true, pitchEnable: true,
  })
  setBuildings()
  const line = (color, width, opacity, z) => new AMap.Polyline({ path: [FROM, TO], strokeColor: color, strokeWeight: width, strokeOpacity: opacity, lineJoin: 'round', lineCap: 'round', zIndex: z })
  const glow = theme === 'night' ? [line(t.casing, 34, 0.1, 50), line(t.casing, 24, 0.16, 51), line(t.casing, 15, 0.3, 52)] : [line(t.casing, 15, 1, 52)]
  parts = { lines: [...glow, line(t.line, theme === 'night' ? 7 : 9, 1, 53)] }
  map.add(parts.lines)
  const i = carBox.querySelector('i')
  i.style.cssText = `width:${t.size}px;height:${t.size}px;background-image:url(${t.sheet})`
  parts.car = new AMap.Marker({ position: FROM, content: carBox, anchor: 'top-left', offset: new AMap.Pixel(0, 0), zIndex: 200 })
  parts.pin = new AMap.Marker({ position: TO, anchor: 'bottom-center', zIndex: 150,
    content: `<div class="pin"><svg width="40" height="52" viewBox="-20 -50 40 52"><ellipse cy="1" rx="9" ry="3.5" fill="#0004"/><path d="M0 0 C-4 -13 -18 -19 -18 -32 A18 18 0 0 1 18 -32 C18 -19 4 -13 0 0Z" fill="${t.pin}"/><circle cy="-32" r="7" fill="${theme === 'night' ? '#1a1f45' : '#fff'}"/></svg><span>你在国贸商城</span></div>` })
  map.add([parts.car, parts.pin])
}

function setBuildings() {
  const t = THEMES[theme]
  if (buildings) { try { map.remove(buildings) } catch { /* 地图已经换了一张 */ } buildings = null }
  const own = $('bld').value === 'own'
  map.setFeatures(own ? ['bg', 'road'] : ['bg', 'road', 'building'])
  if (!own) return
  try {
    buildings = new AMap.Buildings({ zooms: [14, 20], zIndex: 60, heightFactor: 1.4 })
    buildings.setStyle({ hideWithoutStyle: false, areas: [{ rejectTexture: true, visible: true, color1: t.roof, color2: t.wall,
      path: [[115.9, 39.6], [116.9, 39.6], [116.9, 40.2], [115.9, 40.2]] }] })
    map.add(buildings)
  } catch (e) { fail('换楼的颜色没成功：' + e.message) }
}

// 真实的驾车路线
const road = await new Promise((resolve) => {
  new AMap.Driving({}).search(new AMap.LngLat(...FROM), new AMap.LngLat(...TO), (s, r) => {
    const steps = s === 'complete' ? r.routes?.[0]?.steps ?? [] : []
    const pts = steps.flatMap((x) => x.path.map((p) => [p.lng, p.lat])).filter((p, i, a) => !i || meters(p, a[i - 1]) > 0.5)
    if (pts.length < 2) fail('没查到驾车路线，先画直线：' + (r?.info ?? r ?? s))
    resolve(measure(pts.length > 1 ? pts : [FROM, TO]))
  })
})

let mood = '', said = ''
function say(m, words) {
  if (m !== mood) { mood = m; $('she').innerHTML = FACES[m] }
  if (words !== said) { said = words; $('words').textContent = words }
}

const WAIT = 3500, DRIVE = 32000, STAY = 6000
let t0 = performance.now(), angle = null
function tick(now) {
  requestAnimationFrame(tick)
  let e = now - t0
  if (e > WAIT + DRIVE + STAY) { t0 = now; e = 0; angle = null }
  const f = Math.min(1, Math.max(0, (e - WAIT) / DRIVE))
  const along = road.total * f, p = pointAt(road, along), left = road.total - along
  angle = angle == null ? p.angle : turnTowards(angle, p.angle, 0.12)
  // 36 张图里挑最接近的朝向；地图转了，车也跟着转
  const k = ((Math.round((angle - map.getRotation()) / 10) % 36) + 36) % 36
  carBox.querySelector('i').style.backgroundPosition = `${(k % 6) * 20}% ${Math.floor(k / 6) * 20}%`
  carBox.querySelector('.tag span').textContent = left > 30 ? `离你 ${left < 1000 ? Math.round(left / 10) * 10 + ' 米' : (left / 1000).toFixed(1) + ' 公里'}` : '到了'
  parts.car.setPosition(p.pos)
  const rest = ahead(road, along)
  if (rest.length > 1 && left > 1) parts.lines.forEach((l) => l.setPath(rest))
  if (chase) map.setCenter([p.pos[0], p.pos[1] - 0.0011], true)
  if (e < WAIT) say('look', '我在帮你找车，稍等一下哈。')
  else if (f < 0.16) say('happy', '叫到啦！张师傅来接你，白色大众朗逸，车牌京A12345。')
  else if (left > 500) say('smile', `张师傅还有 ${Math.ceil(left / 1000 / 25 * 60)} 分钟，先别急着下楼，快到了我喊你。`)
  else if (left > 5) say('happy', '还有 1 分钟就到，可以下楼啦。')
  else say('smile', '他到了，就在国贸商城门口。上车前对一下车牌哦。')
}

$('theme').onclick = () => { theme = theme === 'night' ? 'day' : 'night'; build() }
const camText = () => { $('cam').textContent = chase ? '镜头跟着车，切到看全程' : '在看全程，切到跟着车' }
$('cam').onclick = () => {
  chase = !chase; camText()
  if (chase) map.setZoom(Number($('zoom').value)); else map.setFitView([parts.lines.at(-1), parts.pin], false, [120, 300, 160, 120])
}
$('style').onchange = (e) => map.setMapStyle('amap://styles/' + e.target.value)
$('bld').onchange = setBuildings
$('pitch').oninput = (e) => map.setPitch(Number(e.target.value), true)
$('zoom').oninput = (e) => map.setZoom(Number(e.target.value), true)
camText(); build(); requestAnimationFrame(tick)
