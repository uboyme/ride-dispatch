import assert from 'node:assert/strict'
import { test } from 'node:test'
import { announce, askCancel, narrate, resting, spoken, thinking } from './voice.js'

const trip = { status: 40, startAddress: '国贸商城', endAddress: '望京SOHO', fee: 38, driverName: '张师傅', carPlate: '京A12345', carDesc: '白色大众朗逸' }
const say = (stage, track, sinceMs = 60_000, t = trip) => narrate({ stage, trip: t, track, sinceMs }).text
const at = (etaMinutes, status = 40) => ({ status, etaMinutes, lng: 116.4, lat: 39.9 })

test('刚接单先报车牌，之后报时间，快到了喊下楼', () => {
  assert.match(say('coming', at(5), 1000), /叫到啦！张师傅.*京A12345/)
  assert.match(say('coming', at(5)), /还有 5 分钟，先别急着下楼/)
  assert.match(say('coming', at(1)), /可以下楼啦/)
})

test('位置断了就直说，不编时间', () => {
  const text = say('coming', { status: 40, lng: null, etaMinutes: null })
  assert.match(text, /位置暂时没更新/)
  assert.doesNotMatch(text, /分钟/)
})

test('刚换阶段时不用上一段的时间', () => {
  // 状态已经是行程中，手里的位置还是接驾时的
  assert.match(say('riding', at(1, 40), 60_000, { ...trip, status: 60 }), /出发去望京SOHO/)
})

test('找车太久要解释，并说清楚取消不收钱', () => {
  assert.match(say('finding', null, 1000), /稍等/)
  assert.match(say('finding', null, 30_000), /取消，不收钱/)
})

test('没有价格的订单不说"这趟 0 块"', () => {
  assert.doesNotMatch(say('done', null, 0, { ...trip, fee: null }), /块/)
})

test('确认卡：附近有车时说几辆，没有车时保留后端的说明', () => {
  const card = { km: 13.8, nearbyCount: 4 }
  assert.equal(spoken({ text: '确认一下行程：', card }).text, '13.8 公里，附近有 4 辆空车。核对一下，要叫吗？')
  const none = spoken({ text: '可以下单，我会接着帮你找车。确认一下行程：', card: { ...card, nearbyCount: 0 } }).text
  assert.match(none, /^可以下单，我会接着帮你找车。\n核对一下/)
})

test('又问又办：前面的回答不能丢', () => {
  assert.match(spoken({ text: '起步价 13 元。\n确认一下行程：', card: { km: 5, nearbyCount: 2 } }).text, /^起步价 13 元。\n5\.0 公里/)
})

test('取消前说清楚要不要钱', () => {
  assert.match(askCancel(5).text, /要付 5 块/)
  assert.match(askCancel('0.00').text, /不要钱/)
  assert.match(thinking('正在查找“国贸”……').text, /国贸/)
})

test('出错时说人话，不认识的错误用后端的说明', () => {
  assert.match(spoken({ error: 50303, text: '助手暂时没法理解你的话' }).text, /直接选地点下单/)
  assert.equal(spoken({ error: 40905, text: '你还有进行中的订单' }).text, '你还有进行中的订单')
  assert.match(resting('QUOTA_EXHAUSTED').text, /名额用完啦。直接选地点/)
  assert.match(resting('以后新加的原因').text, /照样帮你叫车/)
})

test('行程推送换成小派的话，钱和车牌不能丢', () => {
  assert.equal(announce(30, '司机已接单：张师傅，白色大众朗逸，车牌 京A12345。'), '叫到啦！张师傅来接你，白色大众朗逸，车牌京A12345。')
  assert.match(announce(30, '司机已接单：车辆信息可以在订单里查看。'), /^叫到啦/)
  assert.equal(announce(40, '司机正在赶来接你，车牌 京A12345。'), null)
  assert.match(announce(80, '订单已取消，收取取消费 5 元。'), /收了 5 块/)
  assert.match(announce(80, '订单已取消，没有收取任何费用。'), /没有收钱/)
  // 不是乘客自己取消的，要保留原因
  assert.match(announce(80, '长时间没有司机接单，订单已自动取消，没有收取任何费用。'), /长时间没有司机接单/)
})
