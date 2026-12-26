import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createFleet, GLIDE_MS } from './fleet.js'

const car = (lng, lat, status = 1) => [{ id: 7, lng, lat, status }]
const near = (a, b, d = 1e-6) => assert.ok(Math.abs(a - b) < d, `${a} ≈ ${b}`)

test('两次快照之间匀速开过去，不瞬移', () => {
  const f = createFleet()
  f.update(car(116.40, 39.90), 0)
  f.update(car(116.41, 39.90), 2000)
  near(f.at(2000)[0].pos[0], 116.40)
  near(f.at(2000 + GLIDE_MS / 2)[0].pos[0], 116.405)
  near(f.at(2000 + GLIDE_MS)[0].pos[0], 116.41)
  near(f.at(2000)[0].angle, 90)
})

test('原地晃几十米不算开动，位置和车头都不变', () => {
  const f = createFleet()
  f.update(car(116.40, 39.90), 0)
  const before = f.at(0)[0]
  f.update(car(116.4004, 39.9003), 2000)      // 约 48 米
  assert.deepEqual(f.at(5000)[0], before)
  assert.equal(f.moving(2100), false)
})

test('上一段还没走完就来了新位置，从当前位置接着走，不跳回去', () => {
  const f = createFleet()
  f.update(car(116.40, 39.90), 0)
  f.update(car(116.41, 39.90), 2000)
  const mid = 2000 + GLIDE_MS / 2
  f.update(car(116.42, 39.90), mid)
  near(f.at(mid)[0].pos[0], 116.405)
})

test('突然出现在很远的地方，直接放过去', () => {
  const f = createFleet()
  f.update(car(116.40, 39.90), 0)
  f.update(car(116.50, 39.95), 2000)
  near(f.at(2000)[0].pos[0], 116.50)
})

test('下线的车去掉，状态变化马上生效', () => {
  const f = createFleet()
  f.update([...car(116.40, 39.90), { id: 8, lng: 116.4, lat: 39.9, status: 1 }], 0)
  f.update(car(116.40, 39.90, 3), 2000)
  assert.deepEqual(f.at(2000).map((c) => [c.id, c.status]), [[7, 3]])
})
