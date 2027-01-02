<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ApiError, assistantStatus, confirmCard, createOrder, nearbyCars } from './api.js'
import { useChat } from './useChat.js'
import { useTrip } from './useTrip.js'
import { useTheme } from '../shared/useTheme.js'
import { announce, askCancel, HELLO, narrate, ONE_AT_A_TIME, resting, spoken, thinking } from './voice.js'
import TripMap from './TripMap.vue'
import Xiaopai from '../shared/Xiaopai.vue'
import ConfirmCard from './ConfirmCard.vue'
import OrderForm from './OrderForm.vue'
import HowItWorked from './HowItWorked.vue'
import RuleSources from './RuleSources.vue'

document.title = '小派叫车'

const ANSWER_MS = 20_000            // 回答完一个问题，停这么久再接着报行程

const { messages, pending, add, say, reset } = useChat()
const { trip, track, route, stage, since, load, cancel, clear } = useTrip({
  say: (status, text) => { const words = announce(status, text); if (words) add({ who: 'trip', text: words }) },
})

const draft = ref('')
const busy = ref(false)
const mode = ref('chat')            // chat：说话叫车；form：直接选地点下单
const reason = ref('')              // 对话为什么不能用（后端给的原因代号），能用时为空
const problem = ref('')             // 刚才那个按钮没成功的原因
const asking = ref(false)           // 正在确认要不要取消
const history = ref(false)
const map = ref(null)               // 地图好了之后：{ real, searchPlace }
const mapRef = ref(null)
const root = ref(null)
const bubble = ref(null)
const log = ref(null)
const now = ref(Date.now())
const dots = ref([])

const { theme, toggleTheme } = useTheme()

// ---------- 小派现在说什么 ----------
const last = computed(() => messages.value.at(-1))
const answer = computed(() => messages.value.findLast((m) => m.who === 'bot'))
// 只有最近一张、还没用过的确认卡能点：换了目的地之后，旧卡后端也不认
const activeCard = computed(() => {
  if (trip.value) return null
  const m = messages.value.findLast((x) => x.card)
  return m && !m.used ? m : null
})
const choices = computed(() => (!trip.value && last.value?.choices?.length && !pending.value ? last.value.choices : null))
// 对话里说了"取消订单"，后端给出的取消报价
const cancelOffer = computed(() => (last.value?.cancel?.allowed && !last.value.used && trip.value?.canCancel ? last.value : null))
const answering = computed(() => last.value?.who === 'bot' && (!trip.value || cancelOffer.value || now.value - last.value.at < ANSWER_MS))

const line = computed(() => {
  if (problem.value) return { mood: 'look', text: problem.value }
  if (asking.value && trip.value) return askCancel(trip.value.cancelFee)
  if (pending.value) return thinking(pending.value.text)
  if (answering.value) return trip.value && (last.value.card || last.value.choices?.length) ? ONE_AT_A_TIME : spoken(last.value)
  if (trip.value && stage.value) return narrate({ stage: stage.value, trip: trip.value, track: track.value, sinceMs: now.value - since.value })
  if (reason.value) return resting(reason.value)
  if (mode.value === 'form') return { mood: 'smile', text: '行，直接选地点也可以。' }
  if (last.value?.who === 'trip') return { mood: 'smile', text: last.value.text }      // 比如"帮你取消了"
  return HELLO
})
// 小派在回答乘客刚才的问题时，把问题也写上
const asked = computed(() => (answering.value && !pending.value && !activeCard.value && !choices.value
  ? messages.value.findLast((m) => m.who === 'me')?.text : ''))
const shownSteps = computed(() => (answering.value && !pending.value && !asking.value && last.value.steps?.length ? last.value : null))

const shownSources = computed(() => (answering.value && !pending.value && !asking.value && !problem.value && last.value.sources?.length ? last.value : null))

const chips = computed(() => {
  if (asking.value || choices.value || cancelOffer.value || pending.value) return []
  switch (stage.value) {
    case 'finding': return ['等不到司机会怎样']
    case 'coming': case 'arrived': return ['取消要钱吗']
    case 'riding': return ['还有多久到']
    case 'done': return []
    default: return activeCard.value ? [] : ['从国贸去望京SOHO', '我在三里屯，去北京站', '取消订单要钱吗']
  }
})
// 展开后，前面聊过的。正在说的那句已经在下面大字显示了，不重复
const earlier = computed(() => {
  const list = messages.value.filter((m, i, all) => i < all.length - 1 || (!answering.value && m.text !== line.value.text))
  return list.map((m, i) => ({ ...m, gap: !i || m.at - list[i - 1].at > 5 * 60_000 }))      // 隔了 5 分钟以上才标时间
})
const clockText = (t) => new Date(t).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
const hint = computed(() => (activeCard.value ? '想换地方，直接说“改成去……”' : '和小派说点什么'))

// ---------- 地图 ----------
const places = computed(() => {
  const t = trip.value
  if (t) {
    return { from: { name: t.startAddress, pos: [Number(t.startLng), Number(t.startLat)] },
      to: { name: t.endAddress, pos: [Number(t.endLng), Number(t.endLat)] } }
  }
  const c = activeCard.value?.card
  return c ? { from: { name: c.from.name, pos: [c.from.lng, c.from.lat] }, to: { name: c.to.name, pos: [c.to.lng, c.to.lat] } } : null
})
const mapStage = computed(() => (trip.value ? stage.value : places.value ? 'confirm' : 'idle'))
const tag = computed(() => {
  const t = trip.value
  if (!t?.carPlate) return null
  const m = track.value?.status === t.status ? track.value?.distanceMeters : null
  const far = m == null ? '' : m < 1000 ? `${Math.round(m / 10) * 10} 米` : `${(m / 1000).toFixed(1)} 公里`
  return { plate: t.carPlate, text: far && (stage.value === 'riding' ? `还有 ${far}` : `离你 ${far}`) }
})

// 气泡挡住的地方不算地图的视野，路线才不会躲到气泡后面
function padding() {
  const r = bubble.value?.getBoundingClientRect()
  const phone = innerWidth <= 760
  const below = r ? innerHeight - r.top + (phone ? 90 : 40) : 60
  // 上面要给行程条和车牌留地方；左右要放得下车牌和地名
  return phone
    ? { top: trip.value ? 210 : 130, right: 96, bottom: Math.min(innerHeight * 0.6, below), left: 116 }
    : { top: 170, right: 130, bottom: Math.min(innerHeight * 0.6, below), left: 110 }
}

// 附近的空闲车：选地点、等接单时看得到，接单后只看自己那辆
const QUIET = ['idle', 'confirm', 'finding']
async function loadDots() {
  if (document.hidden || !QUIET.includes(mapStage.value)) return
  const list = await nearbyCars().catch(() => dots.value)
  if (QUIET.includes(mapStage.value)) dots.value = list
}
watch(mapStage, (s) => { if (QUIET.includes(s)) loadDots(); else dots.value = [] })

// ---------- 动作 ----------
async function send(text = draft.value) {
  text = text.trim()
  if (!text || pending.value) return
  draft.value = ''
  asking.value = false
  problem.value = ''
  // 上一趟已经到了，乘客没点"再叫一辆"就接着说：当作开始新的一趟，不然新的确认卡会被上一单挡住
  if (stage.value === 'done') clear()
  await say({ text })
  // 模型那边出了问题：看看是不是整个用不了了
  if (messages.value.at(-1)?.error >= 50302) checkAssistant()
}
function choose(i, c) {
  problem.value = ''
  say({ choiceIndex: i, label: c.name })
}
const markUsed = (m, used = true) => { messages.value = messages.value.map((x) => (x.id === m.id ? { ...x, used } : x)) }

// 几个按钮共用：忙的时候不能再点，出错了让小派说出来
async function run(action) {
  busy.value = true
  problem.value = ''
  try { await action() } catch (e) { problem.value = e.message } finally { busy.value = false }
}
const confirm = (m) => run(async () => {
  try {
    const o = await confirmCard(m.card.id)
    add({ who: 'me', text: '确认叫车' })
    add({ who: 'trip', text: `好嘞，${o.startAddress}到${o.endAddress}，${Number(o.estimatedFee)} 块，我去找车。` })
    await load()
    markUsed(m, 'ordered')
  } catch (e) {
    if (e.code === 40403) markUsed(m)
    throw e
  }
})
const orderDirectly = ({ from, to }) => run(async () => {
  try {
    await createOrder({ serviceType: 1, startLng: from.lng, startLat: from.lat, startAddress: from.name,
      endLng: to.lng, endLat: to.lat, endAddress: to.name })
    add({ who: 'me', text: `从${from.name}去${to.name}` })
    add({ who: 'trip', text: '好嘞，我去找车。' })
    await load()
  } catch (e) {
    if (e.code === 40905) load().catch(() => {})
    throw e
  }
})
function askToCancel() {
  problem.value = ''
  asking.value = true
  load().catch(() => {})           // 查一次最新的取消费
}
const doCancel = (fee) => run(async () => {
  if (cancelOffer.value) markUsed(cancelOffer.value)
  else add({ who: 'me', text: '帮我取消' })
  await cancel(fee)
  asking.value = false
})
function keepOrder() {
  if (cancelOffer.value) markUsed(cancelOffer.value)
  asking.value = false
  problem.value = ''
}
function again() { clear(); reset(); problem.value = '' }

async function checkAssistant() {
  try {
    const s = await assistantStatus()
    reason.value = s.available ? '' : s.reason
    if (!s.available) mode.value = 'form'
  } catch (e) { if (e instanceof ApiError) problem.value = e.message }
}

watch(trip, (t) => {
  if (!t || !t.canCancel) asking.value = false
  if (t && !reason.value) mode.value = 'chat'
})
watch(stage, () => { problem.value = '' })
// 打开时、来了新话时，滚到最近的一句
watch([history, () => earlier.value.length], async () => {
  await nextTick()
  log.value?.scrollTo({ top: log.value.scrollHeight })
})

let clock = null, carTimer = null, sizer = null, sizeTimer = null
onMounted(() => {
  load().catch(() => {}).finally(checkAssistant)
  loadDots()
  clock = setInterval(() => { now.value = Date.now() }, 1000)
  carTimer = setInterval(loadDots, 5000)
  // 气泡随内容变高变矮，挡住的地图不一样，镜头要跟着让
  sizer = new ResizeObserver(() => {
    root.value.style.setProperty('--bubble', `${bubble.value.offsetHeight}px`)      // 手机上小派站在气泡上沿
    clearTimeout(sizeTimer)
    sizeTimer = setTimeout(() => mapRef.value?.refit(), 250)
  })
  sizer.observe(bubble.value)
})
onBeforeUnmount(() => { clearInterval(clock); clearInterval(carTimer); clearTimeout(sizeTimer); sizer?.disconnect() })
</script>

<template>
  <div ref="root" class="assistant" :class="theme">
    <TripMap ref="mapRef" :stage="mapStage" :places="places" :route="route" :track="track" :dots="dots" :tag="tag"
             :theme="theme" :padding="padding" @ready="map = $event" />

    <header v-if="trip" class="where">
      <p><b>{{ trip.startAddress }}</b>到<b>{{ trip.endAddress }}</b><template v-if="trip.fee != null">，{{ Number(trip.fee) }} 元</template></p>
      <p v-if="stage === 'coming' || stage === 'riding'" class="note">演示里车开得比真实快，几分钟的路几十秒就到</p>
    </header>
    <nav>
      <button type="button" @click="toggleTheme">{{ theme === 'night' ? '白天' : '夜景' }}</button>
      <a href="/">派单大屏</a>
    </nav>

    <Xiaopai class="she" :mood="line.mood" />

    <main ref="bubble" class="bubble" :class="{ open: history && earlier.length }">
      <div v-if="history && earlier.length" ref="log" class="talk" role="log" aria-label="前面聊的" tabindex="0">
        <template v-for="m in earlier" :key="m.id">
          <time v-if="m.gap">{{ clockText(m.at) }}</time>
          <div class="msg" :class="{ me: m.who === 'me' }">
            <span v-if="m.who !== 'me'" class="face" aria-hidden="true"><Xiaopai mood="smile" /></span>
            <div class="said">
              <p>{{ m.who === 'bot' ? spoken(m).text : m.text }}</p>
              <p v-if="m.card" class="quote"><b>{{ m.card.from.name }}</b> 到 <b>{{ m.card.to.name }}</b>，{{ Number(m.card.fee) }} 元</p>
              <RuleSources v-if="m.sources?.length" :sources="m.sources" />
              <HowItWorked v-if="m.steps?.length" :steps="m.steps" :ms="m.ms" />
            </div>
          </div>
        </template>
      </div>
      <button v-if="earlier.length" type="button" class="fold" :aria-expanded="history" @click="history = !history">{{ history ? '收起前面聊的' : '看前面聊的' }}</button>
      <p v-if="asked && !history" class="asked">你刚才说：{{ asked }}</p>
      <p class="words" :class="{ long: line.text.length > 58 }" aria-live="polite">{{ line.text }}</p>

      <RuleSources v-if="shownSources" :key="shownSources.id" :sources="shownSources.sources" />
      <ConfirmCard v-if="activeCard && !pending" :card="activeCard.card" active :now="now" :busy="busy"
                   @confirm="confirm(activeCard)" @refresh="send('确认，就这趟')" />
      <div v-if="choices" class="choices">
        <button v-for="(c, i) in choices" :key="i" type="button" @click="choose(i, c)"><b>{{ c.name }}</b><span>{{ c.district }}</span></button>
      </div>
      <div v-if="trip?.canCancel && (asking || cancelOffer)" class="row">
        <button type="button" class="stop" :disabled="busy" @click="doCancel(asking ? trip.cancelFee : cancelOffer.cancel.fee)">{{ busy ? '正在取消' : '取消订单' }}</button>
        <button type="button" class="chip" @click="keepOrder">先不取消</button>
      </div>
      <HowItWorked v-if="shownSteps" :key="shownSteps.id" :steps="shownSteps.steps" :ms="shownSteps.ms" />

      <OrderForm v-if="mode === 'form' && !trip" :search-place="map?.searchPlace" :can-talk="!reason" :busy="busy"
                 @order="orderDirectly" @back="mode = 'chat'" />
      <div v-else class="row say">
        <button v-if="stage === 'done'" type="button" class="go" @click="again">再叫一辆</button>
        <button v-for="c in chips" :key="c" type="button" class="chip" @click="send(c)">{{ c }}</button>
        <button v-if="trip?.canCancel && !asking && !cancelOffer" type="button" class="chip" @click="askToCancel">帮我取消</button>
        <button v-if="answering && last.error >= 50302 && !trip" type="button" class="chip" @click="mode = 'form'">直接选地点下单</button>
        <form v-if="!reason" @submit.prevent="send()">
          <label for="say-text" class="sr">和小派说</label>
          <input id="say-text" v-model="draft" type="text" maxlength="200" autocomplete="off" enterkeyhint="send" :placeholder="hint" />
          <button type="submit" class="go" :disabled="!draft.trim() || !!pending">发送</button>
        </form>
      </div>
    </main>

  </div>
</template>

<style>
/* 地图上的标记由脚本创建，不属于任何组件，所以样式写成全局的，用 tm- 开头避免撞名 */
.tm-plain { position: absolute; inset: 0; overflow: hidden; }
.tm-plain svg { display: block; }
.tm-plain > svg { width: 100%; height: 100%; }
.tm-plain > div { position: absolute; left: 0; top: 0; }
.tm-plain > .tm-pin { margin: -51px 0 0 -20px; }
.tm-plain > .tm-pulse { margin: -13px 0 0 -13px; }
.tm-pin { position: relative; width: 40px; height: 52px; }
.tm-pin path { fill: #1d2b4f; }
.tm-pin circle { fill: #fff; }
.tm-pin-to path { fill: #ff5a36; }
.tm-pin span { position: absolute; left: 42px; top: 3px; max-width: 12em; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; padding: 4px 12px; border-radius: 11px; background: #fff; color: #1d2b4f; font-weight: 600; font-size: 15px; line-height: 1.6; box-shadow: 0 4px 14px #1d2b4f26; }
[data-theme='night'] .tm-pin path { fill: #fff; }
[data-theme='night'] .tm-pin circle { fill: #1d2b4f; }
[data-theme='night'] .tm-pin-to path { fill: #ffd24a; }
/* 车：0×0 的点，图片和牌子围着它摆，位置才对得准 */
.tm-car { position: relative; width: 0; height: 0; }
.tm-car i { position: absolute; transform: translate(-50%, -50%); background-size: 600% 600%; }
.tm-tag { position: absolute; left: 0; bottom: 42px; transform: translateX(-50%); display: flex; align-items: center; gap: 10px; padding: 7px 8px; border-radius: 13px; background: #fff; color: #1d2b4f; font-weight: 600; font-size: 15px; line-height: 1.5; white-space: nowrap; box-shadow: 0 6px 20px #1d2b4f38; }
.tm-tag[hidden] { display: none; }
.tm-tag::after { content: ''; position: absolute; left: 50%; bottom: -8px; margin-left: -9px; border: 9px solid transparent; border-top-color: #fff; border-bottom: 0; }
.tm-tag em { padding: 2px 9px; border-radius: 5px; background: #1450b8; color: #fff; font-style: normal; letter-spacing: 0.5px; box-shadow: inset 0 0 0 2px #1450b8, inset 0 0 0 3px #fff; }
.tm-tag span { padding-right: 7px; font-variant-numeric: tabular-nums; }
.tm-tag span[hidden] { display: none; }
.tm-pulse { width: 26px; height: 26px; }
.tm-pulse b { position: absolute; inset: 0; border-radius: 50%; background: #ff7a2f; opacity: 0.45; animation: tm-pulse 2.2s ease-out infinite; }
.tm-pulse b + b { animation-delay: 1.1s; }
[data-theme='night'] .tm-pulse b { background: #ffd24a; }
@keyframes tm-pulse { to { transform: scale(4.6); opacity: 0; } }
@media (prefers-reduced-motion: reduce) { .tm-pulse b { animation: none; transform: scale(2); } .tm-pulse b + b { display: none; } }

/* 几个组件共用的按钮和输入框 */
.assistant button { font-family: inherit; font-size: 15px; cursor: pointer; }
.assistant button:disabled { cursor: default; opacity: 0.55; }
.assistant input { height: 46px; padding: 0 20px; border: 0; border-radius: 23px; background: #e8f0fa; color: #1d2b4f; font: inherit; font-size: 16px; }
.assistant input::placeholder { color: #5a698f; }
.assistant :is(button, input, a):focus-visible { outline: 3px solid #1450b8; outline-offset: 2px; }
.assistant .chip { min-height: 46px; padding: 0 18px; border: 0; border-radius: 23px; background: #e8f0fa; color: #1d2b4f; white-space: nowrap; }
.assistant .chip:hover { background: #d9e6f6; }
.assistant .go { min-height: 46px; padding: 0 24px; border: 0; border-radius: 23px; background: #ff7a2f; color: #1d1230; font-size: 16px; font-weight: 700; white-space: nowrap; }
.assistant .go:not(:disabled):hover { background: #ff8d4b; }
.assistant .stop { min-height: 46px; padding: 0 22px; border: 0; border-radius: 23px; background: #1d2b4f; color: #fff; font-weight: 600; }
</style>

<style scoped>
.assistant { position: relative; height: 100dvh; overflow: hidden; color: #1d2b4f; font-size: 16px; line-height: 1.55; --her: min(300px, 25vw, 40dvh); }
p { margin: 0; }
.where { position: absolute; left: 24px; top: 20px; z-index: 3; max-width: calc(100vw - 420px); padding: 11px 20px; border-radius: 18px; background: #fff; box-shadow: 0 6px 24px #1d2b4f24; }
.where b { font-weight: 650; margin-right: 0.25em; }
.where b:last-of-type { margin: 0 0 0 0.25em; }
.where .note { font-size: 13px; color: #51618a; }
nav { position: absolute; right: 24px; top: 20px; z-index: 3; display: flex; gap: 8px; }
nav :is(button, a) { min-height: 42px; display: flex; align-items: center; padding: 0 17px; border: 0; border-radius: 21px; background: #fff; color: #1d2b4f; font-size: 15px; text-decoration: none; box-shadow: 0 6px 24px #1d2b4f24; }

.she { position: absolute; left: 10px; bottom: 0; width: var(--her); z-index: 4; pointer-events: none; }
.bubble { position: absolute; z-index: 4; left: calc(var(--her) + 40px); right: 32px; bottom: 34px; max-width: 980px; max-height: calc(100dvh - 130px); padding: 20px 26px 22px; border-radius: 26px; background: #fff; box-shadow: 0 16px 48px #1d2b4f3d; display: flex; flex-direction: column; gap: 14px; }
.bubble::before { content: ''; position: absolute; left: -25px; bottom: 62px; border: 15px solid transparent; border-right: 26px solid #fff; border-left: 0; }
.asked { margin-bottom: -10px; font-size: 14px; color: #51618a; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.words { font-size: clamp(20px, 1.75vw, 27px); line-height: 1.42; font-weight: 650; white-space: pre-line; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.words.long { font-size: 18px; font-weight: 600; line-height: 1.6; }
.row { display: flex; flex-wrap: wrap; gap: 10px; }
.say form { flex: 1 1 300px; min-width: 0; display: flex; gap: 10px; }
.say input { flex: 1; min-width: 0; }
.choices { display: flex; flex-wrap: wrap; gap: 10px; }
.choices button { flex: 1 1 210px; padding: 10px 18px; border: 0; border-radius: 18px; background: #e8f0fa; color: #1d2b4f; text-align: left; display: flex; flex-direction: column; }
.choices button:hover { background: #d9e6f6; }
.choices b { font-weight: 650; font-size: 16px; }
.choices span { font-size: 13px; color: #51618a; }
.sr { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }

.fold { align-self: flex-start; margin: -6px 0 -8px; padding: 4px 0; border: 0; background: none; font-size: 14px; color: #51618a; }
.fold:hover { text-decoration: underline; }
/* 前面聊的：和现在这句连成一段对话，在同一个框里往上展开 */
.talk { flex: 0 1 min(33dvh, 380px); min-height: 90px; overflow-y: auto; overscroll-behavior: contain; margin: -4px -10px 0; padding: 4px 10px 10px; display: flex; flex-direction: column; gap: 12px; font-size: 15px; scrollbar-width: thin; scrollbar-color: #c3d2e6 transparent; }
.talk > :first-child { margin-top: auto; }
.talk time { align-self: center; font-size: 13px; color: #51618a; }
.msg { display: flex; align-items: flex-start; gap: 10px; max-width: min(82%, 640px); }
.msg.me { align-self: flex-end; }
.face { flex: none; width: 38px; height: 38px; border-radius: 50%; overflow: hidden; background: #ffc89a; }
.face :deep(svg) { width: 57px; margin: -5px 0 0 -12px; animation: none; }
.said { min-width: 0; padding: 9px 15px; border-radius: 5px 18px 18px 18px; background: #e8f0fa; white-space: pre-line; overflow-wrap: anywhere; }
.me .said { border-radius: 18px 5px 18px 18px; background: #ff7a2f; color: #1d1230; font-weight: 500; }
.quote { margin-top: 6px; padding: 5px 0 5px 11px; border-left: 3px solid #ff7a2f; }

.night .bubble { box-shadow: 0 16px 50px #0009; }

/* 手机：小派变小，站在气泡左上角；气泡贴着底边 */
@media (max-width: 760px) {
  .assistant { --her: 104px; --logo-bottom: calc(var(--bubble, 0px) + 6px); }
  .she { left: 14px; bottom: calc(var(--bubble, 0px) - 6px); }
  .bubble { left: 0; right: 0; bottom: 0; max-width: none; max-height: 66dvh; overflow-y: auto; padding: 16px 16px calc(14px + env(safe-area-inset-bottom)); border-radius: 24px 24px 0 0; gap: 12px; }
  .bubble::before { display: none; }
  .words { font-size: 19px; }
  .words.long { font-size: 16px; }
  .where { left: 12px; right: 12px; top: 62px; max-width: none; padding: 9px 15px; font-size: 15px; }
  nav { left: 12px; right: 12px; top: 12px; }
  nav :is(button, a) { min-height: 40px; padding: 0 14px; font-size: 14px; }
  nav a { margin-left: auto; }
  .say { flex-wrap: wrap; }
  .say form { flex-basis: 100%; }
  .bubble.open { max-height: 82dvh; }
  .talk { flex-basis: 30dvh; }
  .msg { max-width: 92%; }
}
</style>
