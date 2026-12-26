<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ApiError, assistantStatus, confirmCard, createOrder, nearbyCars } from './api.js'
import { useChat } from './useChat.js'
import { useTrip } from './useTrip.js'
import TripMap from './TripMap.vue'
import TripPanel from './TripPanel.vue'
import ConfirmCard from './ConfirmCard.vue'
import OrderForm from './OrderForm.vue'
import HowItWorked from './HowItWorked.vue'

document.title = '叫车助手'

const { messages, pending, add, say, reset } = useChat()
const { trip, track, route, stage, farthest, load, cancel, clear } = useTrip({ say: (text) => add({ who: 'trip', text }) })

const draft = ref('')
const ordering = ref(false)
const mode = ref('chat')            // chat：和助手说；form：直接选地点下单
const reason = ref('')              // 助手为什么不能用
const problem = ref('')             // 直接下单没成功的原因
const map = ref(null)               // 地图好了之后：{ real, searchPlace }
const mapRef = ref(null)
const panel = ref(null)
const list = ref(null)
const now = ref(Date.now())
const dots = ref([])

// 只有最近一张、还没用过的确认卡能点：换了目的地之后，旧卡后端也不认
const activeCard = computed(() => {
  if (trip.value) return null
  const m = messages.value.findLast((x) => x.card)
  return m && !m.used ? m : null
})
// 候选只有最后一条消息里的能点
const lastId = computed(() => messages.value.at(-1)?.id)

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

const hint = computed(() => ({
  coming: '可以问：取消要钱吗', riding: '可以问：还有多久到', finding: '可以问：等不到司机会怎样',
}[stage.value] ?? (activeCard.value ? '想换地方，直接说“改成去……”' : '比如：从国贸去望京SOHO')))

const examples = ['从国贸去望京SOHO', '我在三里屯，去北京站', '取消订单要钱吗']

async function send(text = draft.value) {
  text = text.trim()
  if (!text || pending.value) return
  draft.value = ''
  await say({ text })
  // 模型那边出了问题：看看是不是整个用不了了
  if (messages.value.at(-1)?.error >= 50302) checkAssistant()
}

async function confirm(m) {
  ordering.value = true
  try {
    const o = await confirmCard(m.card.id)
    add({ who: 'trip', text: `${o.startAddress}到${o.endAddress}，${Number(o.estimatedFee)} 元，已下单。` })
    await load()
    markUsed(m)
  } catch (e) {
    add({ who: 'bot', text: e.message, error: e.code ?? 0 })
    if (e.code === 40403) markUsed(m)
  } finally {
    ordering.value = false
  }
}
const markUsed = (m) => { messages.value = messages.value.map((x) => (x.id === m.id ? { ...x, used: true } : x)) }

async function orderDirectly({ from, to }) {
  ordering.value = true
  problem.value = ''
  try {
    await createOrder({ serviceType: 1, startLng: from.lng, startLat: from.lat, startAddress: from.name,
      endLng: to.lng, endLat: to.lat, endAddress: to.name })
    add({ who: 'trip', text: `${from.name}到${to.name}，已下单。` })
    await load()
  } catch (e) {
    problem.value = e.message
    if (e.code === 40905) load().catch(() => {})
  } finally {
    ordering.value = false
  }
}

async function onCancel({ check, fee, done }) {
  if (check) { load().catch(() => {}); return }      // 点开时查一次最新的取消费
  try { await cancel(fee); done() } catch (e) { done(e.message) }
}
// 助手说的取消卡：按钮在对话里
const cancelProblem = ref('')
async function cancelFromChat(m) {
  ordering.value = true
  cancelProblem.value = ''
  try { await cancel(m.cancel.fee); markUsed(m) } catch (e) { cancelProblem.value = e.message } finally { ordering.value = false }
}

function again() { clear(); reset() }

async function checkAssistant() {
  try {
    const s = await assistantStatus()
    reason.value = s.available ? '' : s.message
    if (!s.available) mode.value = 'form'
  } catch (e) { if (e instanceof ApiError) add({ who: 'bot', text: e.message, error: e.code }) }
}

// 面板挡住的地方不算地图的视野，路线才不会躲到面板后面
function padding() {
  const r = panel.value?.getBoundingClientRect()
  if (!r) return { top: 60, right: 60, bottom: 60, left: 60 }
  return innerWidth > 760
    ? { top: 90, right: 90, bottom: 80, left: r.right + 60 }
    : { top: 60, right: 50, bottom: Math.min(innerHeight * 0.7, innerHeight - r.top + 40), left: 50 }
}

// 附近的空闲车：选地点、等接单时看得到，接单后只看自己那辆
async function loadDots() {
  if (document.hidden || !['idle', 'confirm', 'finding'].includes(mapStage.value)) return
  dots.value = await nearbyCars().catch(() => dots.value)
}
watch(mapStage, (s) => { if (['idle', 'confirm', 'finding'].includes(s)) loadDots(); else dots.value = [] })
watch(trip, (t) => { if (t && mode.value === 'form' && !reason.value) mode.value = 'chat' })

watch([() => messages.value.length, pending], async () => {
  await nextTick()
  list.value?.scrollTo({ top: list.value.scrollHeight, behavior: 'smooth' })
})

let clock = null, carTimer = null, sizer = null, sizeTimer = null
onMounted(() => {
  load().catch(() => {}).finally(checkAssistant)
  nextTick(() => list.value?.scrollTo({ top: list.value.scrollHeight }))     // 刷新后接着看最新的
  loadDots()
  clock = setInterval(() => { now.value = Date.now() }, 1000)
  carTimer = setInterval(loadDots, 5000)
  // 手机上面板会随内容变高，挡住的地图多了，镜头要跟着让
  sizer = new ResizeObserver(() => { clearTimeout(sizeTimer); sizeTimer = setTimeout(() => innerWidth <= 760 && mapRef.value?.refit(), 200) })
  sizer.observe(panel.value)
})
onBeforeUnmount(() => { clearInterval(clock); clearInterval(carTimer); clearTimeout(sizeTimer); sizer?.disconnect() })
</script>

<template>
  <div class="assistant">
    <TripMap ref="mapRef" :stage="mapStage" :places="places" :route="route" :track="track" :dots="dots" :padding="padding" @ready="map = $event" />

    <main ref="panel" class="panel" :class="{ empty: !messages.length && !trip && mode === 'chat' }">
      <header>
        <h1>叫车助手</h1>
        <a href="/">派单大屏</a>
      </header>

      <TripPanel v-if="trip && stage" :key="trip.orderId" :trip="trip" :track="track" :stage="stage" :farthest="farthest" @cancel="onCancel" @again="again" />

      <OrderForm v-if="mode === 'form' && !trip" :search-place="map?.searchPlace" :reason="reason" :busy="ordering" :problem="problem"
                 @order="orderDirectly" @back="mode = 'chat'" />

      <template v-else>
        <div ref="list" class="list" role="log" aria-label="对话">
          <div v-if="!messages.length && !trip" class="hello">
            <h2>要去哪儿？</h2>
            <p>说一句话就能叫车，也可以问我取消费、预约这些规则。</p>
            <button v-for="e in examples" :key="e" type="button" class="quiet" @click="send(e)">{{ e }}</button>
          </div>

          <div v-for="m in messages" :key="m.id" class="msg" :class="m.who">
            <p>{{ m.text }}</p>
            <ConfirmCard v-if="m.card" :card="m.card" :active="m.id === activeCard?.id" :now="now" :busy="ordering || !!pending"
                         @confirm="confirm(m)" @refresh="send('确认，就这趟')" />
            <div v-if="m.choices?.length" class="choices">
              <button v-for="(c, i) in m.choices" :key="i" type="button" :disabled="m.id !== lastId || !!pending"
                      @click="say({ choiceIndex: i, label: c.name })"><b>{{ c.name }}</b><span>{{ c.district }}</span></button>
            </div>
            <div v-if="m.cancel?.allowed && !m.used && m.id === lastId && trip?.canCancel" class="actions">
              <button type="button" class="danger" :disabled="ordering" @click="cancelFromChat(m)">取消订单</button>
              <button type="button" class="quiet" @click="markUsed(m)">先不取消</button>
              <p v-if="cancelProblem" class="problem" role="alert">{{ cancelProblem }}</p>
            </div>
            <button v-if="m.error >= 50302 && !trip" type="button" class="quiet" @click="mode = 'form'">直接下单</button>
            <HowItWorked v-if="m.steps?.length" :steps="m.steps" :ms="m.ms" />
          </div>
          <p v-if="pending" class="pending" role="status">{{ pending.text }}</p>
        </div>

        <form v-if="!reason" class="say" @submit.prevent="send()">
          <label for="say-text" class="sr">说一句话</label>
          <input id="say-text" v-model="draft" type="text" maxlength="200" autocomplete="off" enterkeyhint="send" :placeholder="hint" />
          <button type="submit" class="send" :disabled="!draft.trim() || !!pending">发送</button>
        </form>
      </template>
    </main>
  </div>
</template>

<style>
/* 地图上的标记由脚本创建，不属于任何组件，所以样式写成全局的，用 tm- 开头避免撞名 */
.tm-plain { position: absolute; inset: 0; overflow: hidden; }
.tm-plain svg { width: 100%; height: 100%; display: block; }
.tm-plain > div { position: absolute; left: 0; top: 0; }
.tm-pin { position: relative; width: 22px; height: 22px; }
.tm-pin i { position: absolute; inset: 0; border-radius: 50%; background: #fff; border: 5px solid #1f2a26; box-shadow: 0 0 0 2px #fff; }
.tm-pin-to i { background: #d85a30; border: 4px solid #fff; box-shadow: 0 1px 6px rgba(31, 42, 38, 0.35); }
.tm-pin span { position: absolute; bottom: 30px; left: 50%; transform: translateX(-50%); max-width: 12em; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; padding: 5px 11px; border-radius: 6px; background: #1f2a26; color: #fff; font: 600 14px/1.5 -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; }
.tm-pin-to span { background: #c94a22; }
.tm-car { width: 52px; height: 52px; filter: drop-shadow(0 3px 8px rgba(31, 42, 38, 0.28)); }
.tm-car svg { display: block; }
.tm-pulse { width: 26px; height: 26px; }
.tm-pulse b { position: absolute; inset: 0; border-radius: 50%; background: #1d7f60; opacity: 0.4; animation: tm-pulse 2.2s ease-out infinite; }
.tm-pulse b + b { animation-delay: 1.1s; }
@keyframes tm-pulse { to { transform: scale(4.6); opacity: 0; } }
@media (prefers-reduced-motion: reduce) { .tm-pulse b { animation: none; transform: scale(2); } .tm-pulse b + b { display: none; } }

/* 几个组件共用的按钮和输入框 */
.assistant button { font-family: inherit; cursor: pointer; }
.assistant button:disabled { cursor: default; opacity: 0.55; }
.assistant input { min-height: 46px; padding: 0 14px; border: 1.5px solid transparent; border-radius: 10px; background: #f0f2f0; color: #1f2a26; font: inherit; font-size: 16px; }
.assistant input::placeholder { color: #66716c; }
.assistant :is(button, input, a):focus-visible { outline: 2.5px solid #1d7f60; outline-offset: 2px; }
.assistant .main { min-height: 52px; border: 0; border-radius: 12px; background: #1f2a26; color: #fff; font-size: 17px; font-weight: 600; }
.assistant .quiet { min-height: 44px; padding: 0 16px; border: 1.5px solid #d3d9d5; border-radius: 10px; background: #fff; color: #3f4a45; font-size: 14px; white-space: nowrap; }
.assistant .quiet:hover { border-color: #9aa49f; }
.assistant .danger { min-height: 44px; padding: 0 16px; border: 0; border-radius: 10px; background: #b23c17; color: #fff; font-size: 14px; font-weight: 600; }
</style>

<style scoped>
.assistant { position: relative; height: 100dvh; overflow: hidden; color: #1f2a26; font-size: 15px; line-height: 1.6; }
.panel { position: absolute; top: 24px; left: 24px; bottom: 24px; width: 428px; display: flex; flex-direction: column; background: #fff; border-radius: 18px; box-shadow: 0 18px 50px rgba(31, 42, 38, 0.14); overflow: hidden; }
header { display: flex; align-items: center; justify-content: space-between; padding: 16px 24px 10px; flex: none; }
h1 { margin: 0; font-size: 20px; font-weight: 650; }
header a { padding: 10px 0; font-size: 14px; color: #1a6b52; text-decoration: none; }
header a:hover { text-decoration: underline; }

.list { flex: 1; min-height: 0; overflow-y: auto; padding: 14px 24px 18px; display: flex; flex-direction: column; gap: 16px; overscroll-behavior: contain; }
.hello { display: flex; flex-direction: column; align-items: flex-start; gap: 10px; }
.hello h2 { margin: 0; font-size: 32px; line-height: 1.3; font-weight: 650; }
.hello p { margin: 0 0 8px; color: #5a6661; }
.msg { display: flex; flex-direction: column; align-items: stretch; gap: 10px; }
.msg > p { margin: 0; white-space: pre-line; overflow-wrap: anywhere; }
.msg > .quiet { align-self: flex-start; }
.msg.me > p { align-self: flex-end; max-width: 84%; padding: 9px 15px; background: #e2efe9; border-radius: 16px 16px 4px 16px; }
.msg.trip > p { padding-left: 14px; border-left: 3px solid #1d7f60; }
.choices { display: flex; flex-direction: column; gap: 8px; }
.choices button { display: flex; align-items: baseline; justify-content: space-between; gap: 12px; min-height: 46px; padding: 9px 14px; border: 1.5px solid #d3d9d5; border-radius: 10px; background: #fff; color: #1f2a26; font-size: 15px; text-align: left; }
.choices button:not(:disabled):hover { border-color: #1d7f60; }
.choices b { font-weight: 600; }
.choices span { flex: none; font-size: 13px; color: #5a6661; }
.actions { display: flex; flex-wrap: wrap; gap: 10px; }
.problem { flex-basis: 100%; margin: 0; color: #b23c17; }
.pending { margin: 0; color: #5a6661; }

.say { flex: none; display: flex; gap: 10px; padding: 12px 16px 16px; border-top: 1px solid #e3e7e4; }
.say input { flex: 1; min-width: 0; }
.send { min-width: 64px; border: 0; border-radius: 10px; background: #1d7f60; color: #fff; font-size: 15px; font-weight: 600; }
.sr { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }

/* 手机：地图在上，面板从下面托起来，内容多了就在面板里滚 */
@media (max-width: 760px) {
  .panel { top: auto; left: 0; right: 0; bottom: 0; width: auto; max-height: 62dvh; border-radius: 18px 18px 0 0; box-shadow: 0 -10px 36px rgba(31, 42, 38, 0.16); }
  header { padding: 8px 18px 4px; }
  h1 { font-size: 17px; }
  .list { padding: 10px 18px 14px; gap: 14px; }
  .hello h2 { font-size: 26px; }
  .say { padding: 10px 12px calc(12px + env(safe-area-inset-bottom)); }
}
</style>
