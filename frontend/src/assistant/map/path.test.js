import assert from 'node:assert/strict'
import { test } from 'node:test'
import { ahead, heading, locate, measure, pointAt, turnTowards } from './path.js'

// 先向北约 1.1 公里，再向东约 1.7 公里
const line = measure([[116.40, 39.90], [116.40, 39.91], [116.42, 39.91]])
const near = (a, b, d = 1e-6) => assert.ok(Math.abs(a - b) < d, `${a} ≈ ${b}`)

test('车在拐角处沿路走，不斜穿', () => {
  const before = pointAt(line, 1000)
  near(before.pos[0], 116.40)
  near(before.angle, 0)
  const after = pointAt(line, 1200)
  near(after.pos[1], 39.91)
  near(after.angle, 90)
})

test('超出两头时停在起点或终点', () => {
  assert.deepEqual(pointAt(line, -5).pos, [116.40, 39.90])
  const end = pointAt(line, 1e9).pos
  near(end[0], 116.42); near(end[1], 39.91)
})

test('上报的位置能对回路上，并知道偏了多远', () => {
  const on = locate(line, [116.41, 39.91])
  near(on.along, 1110 + 0.01 * 0.77 * 111000, 1)
  near(on.off, 0, 0.01)
  assert.ok(locate(line, [116.41, 39.92]).off > 1000)
})

test('路线绕回同一个路口时，不会认成第一次经过', () => {
  const loop = measure([[116.40, 39.90], [116.41, 39.90], [116.41, 39.91], [116.405, 39.91], [116.405, 39.89]])
  const cross = [116.405, 39.90]
  assert.ok(locate(loop, cross).along < 500)
  assert.ok(locate(loop, cross, 1500).along > 2000)
})

test('前面的路从车的位置开始，到终点结束', () => {
  const rest = ahead(line, 555)
  near(rest[0][1], 39.905)
  assert.deepEqual(rest.at(-1), [116.42, 39.91])
  assert.equal(rest.length, 3)
})

test('转弯走近的那边', () => {
  near(turnTowards(350, 10, 1), 370)
  near(turnTowards(10, 350, 1), -10)
  near(heading([116.4, 39.9], [116.4, 39.8]), 180)
})
