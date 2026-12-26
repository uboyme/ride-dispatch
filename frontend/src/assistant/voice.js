// 小派说什么、什么表情。都是纯计算：给定现在的情况，返回 { mood, text }
//
// 两种话：
//   行程里主动说的（叫到了、还有几分钟、可以下楼了）：按车的实际位置在这里拼，不调模型，不会说错
//   回答乘客的：后端给什么就说什么，只把"确认一下行程"这种系统口吻换成人话

const yuan = (v) => String(Number(v))
const LATE_MS = 20_000        // 找车超过这么久，要解释一下，不能一直"稍等"
const GREET_MS = 5000         // "叫到啦"说完这么久，再开始报还有几分钟

// 行程进行到哪，主动说什么。sinceMs：进入这个阶段多久了
export function narrate({ stage, trip, track, sinceMs }) {
  const who = trip.driverName || '师傅'
  const fresh = track?.status === trip.status ? track : null       // 刚换阶段时，手里的位置还是上一段的
  const eta = fresh?.etaMinutes
  const lost = fresh && fresh.lng == null
  switch (stage) {
    case 'finding':
      return sinceMs < LATE_MS
        ? { mood: 'look', text: '我在帮你找车，稍等一下哈。' }
        : { mood: 'look', text: '附近的师傅都在忙，我接着帮你找。等的时候想取消，不收钱。' }
    case 'coming':
      if (sinceMs < GREET_MS || (eta == null && !lost)) {
        return { mood: 'happy', text: `叫到啦！${who}来接你，${trip.carDesc || '车'}，车牌${trip.carPlate}。` }
      }
      if (lost) return { mood: 'look', text: `${who}的位置暂时没更新，我接着帮你盯。` }
      return eta <= 1
        ? { mood: 'happy', text: `${who}还有 1 分钟就到，可以下楼啦。` }
        : { mood: 'smile', text: `${who}还有 ${eta} 分钟，先别急着下楼，快到了我喊你。` }
    case 'arrived':
      return { mood: 'happy', text: `${who}到了，就在${trip.startAddress}等你。上车前对一下车牌${trip.carPlate}。` }
    case 'riding':
      if (lost) return { mood: 'smile', text: `正在去${trip.endAddress}，位置暂时没更新，不影响行程。` }
      if (eta == null || sinceMs < GREET_MS) return { mood: 'happy', text: `坐好啦，出发去${trip.endAddress}。` }
      return eta <= 2
        ? { mood: 'happy', text: `快到${trip.endAddress}了，记得带好随身物品。` }
        : { mood: 'smile', text: `在去${trip.endAddress}的路上，还有 ${eta} 分钟。` }
    default:
      return { mood: 'happy', text: `到${trip.endAddress}啦！${trip.fee != null ? `这趟 ${yuan(trip.fee)} 块。` : ''}下次还找我哈。` }
  }
}

export const HELLO = { mood: 'smile', text: '嗨，我是小派。要去哪儿？说一声，我帮你叫车。' }

// 行程中又说要去别的地方：同一时间只能有一单，不能给一张点不了的卡
export const ONE_AT_A_TIME = { mood: 'look', text: '你这趟还没结束呢。等到了，或者先取消这单，我再帮你叫下一辆。' }

// 行程推送换成小派的话，写进对话里。返回 null 表示不用说：接单和出发几乎同时到，说一次就够
export function announce(status, text) {
  switch (status) {
    case 30: {
      const [, who, car, plate] = text.match(/^司机已接单：(.+?)，(.*)，车牌 (.+)。$/) ?? []
      return plate ? `叫到啦！${who}来接你，${car || '车'}，车牌${plate}。` : '叫到啦！司机这就来接你。'
    }
    case 40: return null
    case 50: return '师傅到上车点了，快下楼吧。上车前对一下车牌。'
    case 60: return '坐好啦，出发！'
    case 70: return '到啦！下次还找我哈。'
    case 80: {
      const fee = text.match(/^订单已取消，收取取消费 (.+) 元。$/)?.[1]
      if (fee) return `好，帮你取消了，收了 ${fee} 块取消费。`
      return text === '订单已取消，没有收取任何费用。' ? '好，帮你取消了，没有收钱。' : text      // 没人接单、司机失联：后端说明了原因，原样说
    }
    default: return text
  }
}

// 取消前先把钱说清楚
export function askCancel(fee) {
  return Number(fee) > 0
    ? { mood: 'look', text: `现在取消要付 ${yuan(fee)} 块，真的要取消吗？` }
    : { mood: 'look', text: '现在取消不要钱，真的要取消吗？' }
}

// 正在处理时后端推来的进展
export function thinking(stage) {
  const place = stage.match(/正在查找“(.+)”/)?.[1]
  if (place) return { mood: 'look', text: `我查查“${place}”在哪……` }
  if (stage.includes('查')) return { mood: 'look', text: '我帮你查一下……' }
  return { mood: 'look', text: '嗯，我想想……' }
}

// 出了问题也用自己的话说，并给出下一步。没列在这里的错误码，直接用后端的说明
const SLOW = '我这会儿有点没反应过来。稍等再说一次，或者直接选地点下单也行。'
const TROUBLE = {
  42201: '这句我没听懂，换个说法试试？',
  42900: '说得有点快，我缓几秒，等下再说哈。',
  50302: '找我的人有点多，稍等一下再说一次哈。',
  50303: SLOW,
  50306: SLOW,
}

// 对话整个用不了的时候：说明原因，车照样能叫。reason 是 /assistant/status 给的代号
const WHY = { DISABLED: '我今天先休息啦。', QUOTA_EXHAUSTED: '今天找我聊天的人太多，名额用完啦。', MODEL_UNAVAILABLE: '我这会儿有点没反应过来。' }
export function resting(reason) {
  return { mood: 'look', text: `${WHY[reason] ?? '我暂时不能聊天。'}直接选地点，我照样帮你叫车。` }
}

const CONFIRM = /\n?确认一下行程：$/

// 把一条回复变成小派说的话
export function spoken(m) {
  if (m.error != null) return { mood: 'look', text: TROUBLE[m.error] ?? m.text }
  let text = m.text
  if (m.card && CONFIRM.test(text)) {
    const { km, nearbyCount: n } = m.card
    const cars = n > 0 ? `${km.toFixed(1)} 公里，附近有 ${n} 辆${n >= 10 ? '以上' : ''}空车。` : ''
    // 前面可能还有别的话：回答了别的问题，或者说明附近没有车，都要留着
    text = [text.replace(CONFIRM, ''), `${cars}核对一下，要叫吗？`].filter(Boolean).join('\n')
  }
  return { mood: m.choices?.length || m.cancel ? 'look' : 'smile', text }
}
