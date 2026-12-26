import { ahead, heading, locate, measure, meters, pointAt, turnTowards } from './path.js'

// 一趟行程在地图上怎么演：哪条线什么颜色、车怎么动、镜头看哪里。
// 不关心底图是高德还是简易图，画的动作交给 renderer（amap.js / plain.js）
//
// stage：idle 还没定行程｜confirm 等确认｜finding 找司机｜coming 来接你｜arrived 到上车点｜riding 去目的地｜done 到了

// route 正在走的路；pale 还没轮到的那段；passed 已经走过的
const COLORS = {
  day: { route: '#ff5a36', pale: '#ffb8a6', passed: '#b4becb' },
  night: { route: '#ffd24a', pale: '#8a7a4d', passed: '#56619a' },
}

// 司机 3 秒报一次位置。用 4.5 秒走完这一段：某一次晚到了，车还在慢慢往前，不会一顿一顿的
const GLIDE_MS = 4500
const FINISH_MS = 900      // 已经收到"到了"：剩下的路快点走完，再进入下一阶段
const OFF_ROAD_M = 80      // 偏离路线超过这么多，就不贴着路走，直接画实际位置

// home：没有行程时看的范围，[西南角, 东北角]
export function createScene(renderer, { padding, home, reducedMotion = false }) {
  let COLOR = COLORS.day
  let stage = 'idle'
  let trip = null          // { from: {name,pos}, to: {name,pos} }
  let tripLine = null      // 上车点 → 目的地
  let pickupLine = null    // 司机 → 上车点
  let car = null           // { pos, angle, along }
  let glide = null         // 正在进行的移动
  let frame = 0
  let following = true     // 乘客自己拖动地图后，不再抢镜头

  renderer.onUserMove(() => { following = false })

  const activeLine = () => (stage === 'coming' ? pickupLine : stage === 'riding' ? tripLine : null)

  function drawLines() {
    const line = activeLine()
    const along = car?.along ?? 0
    if (stage === 'idle' || !trip) {
      renderer.line('base', null)
      renderer.line('ahead', null)
      return
    }
    const base = tripLine
    const baseColor = { coming: COLOR.pale, riding: COLOR.passed, done: COLOR.passed }[stage] ?? COLOR.route
    renderer.line('base', base?.points ?? null, {
      color: baseColor, width: 6, dashed: base && !base.planned, glow: baseColor === COLOR.route,
    })
    renderer.line('ahead', line ? ahead(line, along) : null, {
      color: COLOR.route, width: 7, glow: true, dashed: line && !line.planned,
    })
  }

  function drawCar() {
    renderer.car(car?.pos ?? null, car?.angle ?? 0)
  }

  function step(now) {
    frame = 0
    if (!glide) return
    const t = Math.min(1, (now - glide.t0) / glide.ms)
    if (glide.line) {
      const along = glide.a + (glide.b - glide.a) * t
      const p = pointAt(glide.line, along)
      car = { pos: p.pos, along, angle: turnTowards(car.angle, p.angle, reducedMotion ? 1 : 0.18) }
    } else {
      car = { ...car, pos: [0, 1].map((i) => glide.a[i] + (glide.b[i] - glide.a[i]) * t) }
      car.angle = turnTowards(car.angle, glide.angle, reducedMotion ? 1 : 0.18)
    }
    drawCar()
    drawLines()
    if (t < 1) { frame = requestAnimationFrame(step); return }
    const then = glide.then
    glide = null
    then?.()
  }

  function start(g) {
    glide = { ...g, t0: performance.now(), ms: reducedMotion ? 0 : g.ms }
    if (!frame) frame = requestAnimationFrame(step)
  }

  // 收到一次新位置
  function moveCar(pos) {
    if (glide?.then) return                      // 正在收尾，马上要换阶段了
    if (!pos) return
    const line = activeLine()
    if (!car) {
      const at = line ? locate(line, pos) : null
      const onRoad = at && at.off < OFF_ROAD_M
      car = onRoad ? { ...pointAt(line, at.along), along: at.along } : { pos, angle: 0, along: 0 }
      drawCar(); drawLines(); follow()
      return
    }
    if (line) {
      const at = locate(line, pos, car.along)
      if (at.off < OFF_ROAD_M) {
        // 不在路上（路线刚拿到）就先对到路上，再沿路走
        if (meters(car.pos, pointAt(line, car.along).pos) > OFF_ROAD_M) car.along = locate(line, car.pos).along
        start({ line, a: car.along, b: Math.max(at.along, car.along), ms: GLIDE_MS })
        follow()
        return
      }
    }
    if (meters(car.pos, pos) > 1) start({ a: car.pos, b: pos, angle: heading(car.pos, pos), ms: GLIDE_MS })
    follow()
  }

  // 镜头
  function follow(force = false) {
    if (force) following = true
    if (!following) return
    if (stage === 'idle' || !trip) return renderer.fit(home, padding(), 14)
    if (stage === 'coming' && car) {
      // 按剩下的整条路取景，不只看两头：路可能绕出去一大块
      const rest = pickupLine ? ahead(pickupLine, car.along) : [car.pos]
      return renderer.fit([...rest, trip.from.pos], padding(), 16.5)
    }
    if (stage === 'arrived') return renderer.fit([trip.from.pos], padding(), 16.5)
    if (stage === 'done') return renderer.fit([trip.to.pos], padding(), 15.5)
    if (stage === 'riding' && car && !force) return      // 行程中看全程就够，不用每次都动
    renderer.fit(tripLine?.points ?? [trip.from.pos, trip.to.pos], padding(), 16)
  }

  function enter(next) {
    const changed = next !== stage
    stage = next
    if (!changed) { drawLines(); return }
    if (next === 'riding') car = car && { ...car, along: 0 }
    if (next === 'riding' || next === 'arrived') car = { ...(car ?? { angle: 0 }), pos: trip.from.pos, along: 0 }
    if (next === 'done' && car) car = { ...car, pos: trip.to.pos }
    if (['idle', 'confirm', 'finding'].includes(next)) car = null
    renderer.pulse(next === 'finding' ? trip.from.pos : null)
    drawCar(); drawLines(); follow(true)
  }

  return {
    setTrip(next) {
      const same = next && trip && meters(next.from.pos, trip.from.pos) < 1 && meters(next.to.pos, trip.to.pos) < 1
      trip = next
      if (!same) { tripLine = null; pickupLine = null }
      renderer.pin('from', next?.from.pos ?? null, next?.from.name)
      renderer.pin('to', next?.to.pos ?? null, next?.to.name)
      drawLines()
      if (next && !same) follow(true)
    },
    // leg：PICKUP / TRIP
    setRoute(leg, points, planned = true) {
      const line = points?.length > 1 ? { ...measure(points), planned } : null
      if (leg === 'PICKUP') pickupLine = line
      else tripLine = line
      if (car && line && line === activeLine()) car.along = locate(line, car.pos).along
      drawLines()
      if (stage !== 'riding') follow()
    },
    setStage(next) {
      if (next === (glide?.then ? glide.next : stage)) return
      const line = activeLine()
      const arriving = (stage === 'coming' && next === 'arrived') || (stage === 'riding' && next === 'done')
      if (arriving && car && line && line.total - car.along > 20) {
        start({ line, a: car.along, b: line.total, ms: FINISH_MS, next, then: () => enter(next) })
        return
      }
      glide = null
      enter(next)
    },
    moveCar,
    setDots: (dots) => renderer.dots(dots),
    setTag: (tag) => renderer.tag(tag),
    setTheme(theme) {
      COLOR = COLORS[theme]
      renderer.setTheme(theme)
      drawLines()
      drawCar()
    },
    refit: () => follow(true),
    destroy() { cancelAnimationFrame(frame); glide = null; renderer.destroy() },
  }
}
