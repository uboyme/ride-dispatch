// 看板上的数字怎么说成人话。都是纯计算，有单元测试

// 结局的中文，和后端 TraceOutcome 对应
const OUTCOME = {
  CARD: '给出报价', NEED_CHOICE: '请乘客选地点', ASK_FROM: '追问从哪出发', ASK_TO: '追问要去哪', NOT_FOUND: '没找到地点',
  NOT_SUPPORTED: '聊的不是叫车', DEPART_LATER: '想预约，暂时不支持', REPROMPT: '没听清，请再说一次', ANSWERED: '查到并回答了问题',
  FALLBACK: '用备用答案回答', CANCEL_CARD: '办理取消', NO_ORDER: '没有进行中的订单', ERROR: '出错了',
}
const SHOWN = 6

// 最多的几种单独列，剩下的合成一条，不然全是只有一两次的小条
export function outcomeRows(outcomes) {
  const rows = outcomes.map((o) => ({ label: OUTCOME[o.outcome] ?? o.outcome, turns: o.turns }))
  if (rows.length <= SHOWN + 1) return rows
  const rest = rows.slice(SHOWN)
  return [...rows.slice(0, SHOWN), { label: `其他 ${rest.length} 种`, turns: rest.reduce((n, r) => n + r.turns, 0) }]
}

export const seconds = (ms) => (ms / 1000).toFixed(1)
export const percent = (part, whole) => (whole ? Math.round((part / whole) * 100) : 0)

// 钱很小：不到一毛钱时用"分"，不然全是 0.00
export function money(yuan) {
  if (!yuan) return { value: '0', unit: '元' }
  if (yuan >= 0.1) return { value: yuan.toFixed(2), unit: '元' }
  const fen = yuan * 100
  return { value: fen >= 0.1 ? fen.toFixed(1) : '不到 0.1', unit: '分' }
}

// 小派开场说的一句话
export function headline(stats) {
  const { sessions, ordered } = stats.funnel
  if (!sessions) return { mood: 'look', text: `最近 ${stats.days} 天还没有人找我聊天。你来当第一个？` }
  if (!ordered) return { mood: 'smile', text: `最近 ${stats.days} 天有 ${sessions} 次对话，还没叫成过车。` }
  return { mood: 'happy', text: `最近 ${stats.days} 天，我聊了 ${sessions} 次，叫成 ${ordered} 辆车。` }
}

export const dayLabel = (day) => { const [, m, d] = day.split('-'); return `${Number(m)}/${Number(d)}` }
