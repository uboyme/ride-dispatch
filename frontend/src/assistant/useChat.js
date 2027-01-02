import { ref, watch } from 'vue'
import { ApiError, chat } from './api.js'

// 对话记录只给页面显示，不发给模型：模型需要的上下文由后端会话管。
// 存在这个标签页里，刷新还在，关掉就没了

const KEY = 'ride.chat'
const KEEP = 30

export function useChat() {
  const messages = ref(restore())
  const pending = ref(null)      // 正在处理：{ text, steps }
  let id = messages.value.reduce((m, x) => Math.max(m, x.id), 0)

  watch(messages, (list) => {
    try { sessionStorage.setItem(KEY, JSON.stringify(list)) } catch { /* 存不了就算了，只影响刷新后还在不在 */ }
  }, { deep: true })

  const add = (m) => { messages.value = [...messages.value, { id: ++id, at: Date.now(), ...m }].slice(-KEEP) }

  // text：说的话；choiceIndex：点了第几个候选（label 是它的名字，显示成乘客说的）
  async function say({ text, choiceIndex, label }) {
    if (pending.value) return
    add({ who: 'me', text: label ?? text })
    const t0 = performance.now()
    const steps = []
    pending.value = { text: '正在理解你的话……' }      // 后端的第一条进展就是这句，先放上
    try {
      const reply = await chat(choiceIndex != null ? { choiceIndex } : { text }, (stage) => {
        steps.push({ text: stage.replace(/……$/, ''), at: Math.round(performance.now() - t0) })
        pending.value = { text: stage }
      })
      const ms = Math.round(performance.now() - t0)
      add({ who: 'bot', text: reply.text, choices: reply.choices ?? [], card: reply.card, cancel: reply.cancel,
        sources: reply.sources ?? [], steps, ms })
    } catch (e) {
      const known = e instanceof ApiError
      if (!known) console.error(e)
      add({ who: 'bot', error: known ? e.code : 0, text: known ? e.message : '出了点问题，请再说一次' })
    } finally {
      pending.value = null
    }
  }

  return { messages, pending, add, say, reset: () => { messages.value = [] } }
}

function restore() {
  try { return JSON.parse(sessionStorage.getItem(KEY)) ?? [] } catch { return [] }
}
