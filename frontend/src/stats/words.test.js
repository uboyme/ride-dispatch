import assert from 'node:assert/strict'
import { test } from 'node:test'
import { headline, money, outcomeRows, percent } from './words.js'

test('钱很小的时候用分，不显示成 0.00 元', () => {
  assert.deepEqual(money(1.234), { value: '1.23', unit: '元' })
  assert.deepEqual(money(0.0123), { value: '1.2', unit: '分' })
  assert.deepEqual(money(0.0004), { value: '不到 0.1', unit: '分' })
  assert.deepEqual(money(0), { value: '0', unit: '元' })
})

test('结局太多时合并，总数不变', () => {
  const many = 'CARD NEED_CHOICE ANSWERED FALLBACK ASK_TO CANCEL_CARD ERROR NO_ORDER'.split(' ').map((outcome, i) => ({ outcome, turns: 10 - i }))
  const rows = outcomeRows(many)
  assert.equal(rows.length, 7)
  assert.equal(rows.at(-1).label, '其他 2 种')
  assert.equal(rows.reduce((n, r) => n + r.turns, 0), many.reduce((n, r) => n + r.turns, 0))
  assert.equal(outcomeRows([{ outcome: '以后新加的', turns: 1 }])[0].label, '以后新加的')
})

test('一次对话都没有时不会除以 0，也不说"叫成 0 辆"', () => {
  assert.equal(percent(0, 0), 0)
  assert.match(headline({ days: 7, funnel: { sessions: 0, ordered: 0 } }).text, /还没有人/)
  assert.match(headline({ days: 7, funnel: { sessions: 3, ordered: 0 } }).text, /还没叫成/)
})
