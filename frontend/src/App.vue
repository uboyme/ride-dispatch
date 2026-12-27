<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { fetchSnapshot } from './api.js'
import { diffEvents } from './events.js'
import { useTheme } from './shared/useTheme.js'
import { CAR, framePosition } from './shared/carSprite.js'
import MapView from './components/MapView.vue'
import TrendChart from './components/TrendChart.vue'
import XiaopaiBall from './components/XiaopaiBall.vue'

const POLL_MS = 2000            // 每 2 秒拉一次快照（后端每秒最多生成一次）
const HISTORY = 60              // 趋势图保留最近 60 个点 = 2 分钟
const MAX_EVENTS = 7            // 实时事件只显示最新的几条

document.title = '派单大屏'

const { theme, toggleTheme } = useTheme()
const snapshot = ref(null)
const error = ref('')
const mode = ref('')
const trend = ref([])
const events = ref([])
const now = ref(Date.now())
let timer = null
let ticker = null
let loading = false

async function poll() {
  // 页面在后台时不拉；上一次还没返回时也不拉，避免请求堆积
  if (document.hidden || loading) return
  loading = true
  try {
    const s = await fetchSnapshot()
    // 新事件放最前面；同一批里也是后发生的在前
    events.value = [...diffEvents(snapshot.value, s).reverse(), ...events.value].slice(0, MAX_EVENTS)
    snapshot.value = s
    error.value = ''
    const { online, dispatched, inService } = s.stats
    const busy = online ? Math.round(((dispatched + inService) / online) * 100) : 0
    trend.value = [...trend.value, { t: s.generatedAt, v: busy }].slice(-HISTORY)
  } catch (e) {
    error.value = e.message
  } finally {
    loading = false
  }
}

onMounted(() => {
  poll()
  timer = setInterval(poll, POLL_MS)
  ticker = setInterval(() => (now.value = Date.now()), 1000)
})
onBeforeUnmount(() => { clearInterval(timer); clearInterval(ticker) })

const busyPct = computed(() => trend.value.at(-1)?.v)

// 四个数字：都来自快照，不需要额外接口
const numbers = computed(() => {
  const st = snapshot.value?.stats
  const n = (v) => (st ? v.toLocaleString() : '–')
  const busy = st ? st.dispatched + st.inService : 0      // 每辆忙碌的车对应一单（去接人或者送人）
  return [
    { label: '在线的车', value: n(st?.online) },
    { label: '忙碌的车', value: n(busy) },
    { label: '进行中的订单', value: n(st ? st.pendingOrders + busy : 0) },
    { label: '等着派车', value: n(st?.pendingOrders), hot: st?.pendingOrders > 0 },
  ]
})

// 连接状态：数据超过 5 秒没更新就算延迟
const status = computed(() => {
  if (error.value) return { bad: true, text: '连不上服务器，正在重试' }
  if (!snapshot.value) return { text: '正在连接' }
  const age = (now.value - snapshot.value.generatedAt) / 1000
  return age > 5 ? { bad: true, text: `数据晚了 ${Math.round(age)} 秒` } : { text: '实时数据，每 2 秒更新' }
})

const time = (t) => new Date(t).toLocaleTimeString('zh-CN', { hour12: false })

const layers = reactive({ available: true, busy: true, orders: true })
const icon = { backgroundImage: `url(${CAR.day.url})`, backgroundPosition: framePosition(9) }
const legend = [{ key: 'available', label: '空车' }, { key: 'busy', label: '忙碌中' }, { key: 'orders', label: '等车的人' }]
</script>

<template>
  <div class="page" :class="theme">
    <MapView :snapshot="snapshot" :layers="layers" :theme="theme" @mode="mode = $event" />

    <section class="card now">
      <h1>派单大屏</h1>
      <p class="live" :class="{ bad: status.bad }">{{ status.text }}</p>
      <dl>
        <div v-for="n in numbers" :key="n.label" :class="{ hot: n.hot }"><dd>{{ n.value }}</dd><dt>{{ n.label }}</dt></div>
      </dl>
      <div class="trend">
        <p><span>车有多忙，最近 2 分钟</span><b v-if="busyPct != null">{{ busyPct }}%</b></p>
        <TrendChart :points="trend" />
      </div>
    </section>

    <nav>
      <button type="button" @click="toggleTheme">{{ theme === 'night' ? '白天' : '夜景' }}</button>
      <a href="/stats">小派的成绩单</a>
    </nav>

    <section class="card events">
      <h2>刚刚发生</h2>
      <TransitionGroup tag="ul" name="in">
        <li v-for="e in events" :key="e.key" :class="e.type"><i></i><span>{{ e.text }}</span><time>{{ time(e.t) }}</time></li>
      </TransitionGroup>
      <p v-if="!events.length" class="empty">还没有新动静，等下一单。</p>
    </section>

    <div class="card legend">
      <button v-for="l in legend" :key="l.key" type="button" :aria-pressed="layers[l.key]" :title="layers[l.key] ? '点一下隐藏' : '点一下显示'"
              @click="layers[l.key] = !layers[l.key]">
        <i v-if="l.key === 'orders'" class="dot"></i><i v-else class="mini" :class="l.key" :style="icon"></i>{{ l.label }}
      </button>
    </div>
    <p v-if="mode && mode !== 'amap'" class="note">{{ mode === 'canvas' ? '没有配置高德 Key，现在是简易地图' : '高德地图没加载出来，现在是简易地图' }}</p>

    <XiaopaiBall />
  </div>
</template>

<style>
/* 地图上的标记由脚本创建，不属于任何组件，所以写成全局的，用 bd- 开头避免撞名 */
/* 车：0×0 的点，图片围着它摆，位置才对得准。--car 是车的大小，随地图远近变；夜里的图带车灯，要按倍数放大 */
.bd-car { position: relative; width: 0; height: 0; }
.bd-car i { --size: calc(var(--car) * 1.4 * var(--sheet-zoom)); position: absolute; width: var(--size); height: var(--size); transform: translate(-50%, -50%); background: var(--sheet) 0 0 / 600% 600%; }
.bd-car.busy i { opacity: 0.45; }
.bd-wait { position: relative; width: 22px; height: 22px; --wait: #ff5a36; }
[data-theme='night'] .bd-wait { --wait: #ffd24a; }
.bd-wait > * { position: absolute; border-radius: 50%; background: var(--wait); }
.bd-wait i { inset: 1px; border: 3px solid #fff; box-shadow: 0 2px 6px #0004; }
.bd-wait b { inset: 0; opacity: 0.5; animation: bd-wait 2.2s ease-out infinite; }
.bd-wait b + b { animation-delay: 1.1s; }
@keyframes bd-wait { to { transform: scale(3.6); opacity: 0; } }
@media (prefers-reduced-motion: reduce) { .bd-wait b { animation: none; transform: scale(1.8); } .bd-wait b + b { display: none; } }
.bd-tip { padding: 7px 15px; border-radius: 13px; background: #fff; color: #1d2b4f; font: 600 15px/1.5 -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; white-space: nowrap; box-shadow: 0 6px 20px #1d2b4f38; }
/* 点车或订单弹出的小窗 */
.info { display: flex; flex-direction: column; min-width: 150px; padding: 2px 4px; color: #1d2b4f; font-size: 14px; line-height: 1.6; }
.info b { font-size: 16px; }
.info span { color: #51618a; font-variant-numeric: tabular-nums; }
</style>

<style scoped>
.page { position: relative; height: 100dvh; overflow: hidden; background: #dfe6ee; color: #1d2b4f; font-size: 16px; line-height: 1.55; }
.page.night { background: #10183a; }
p, h1, h2, dl, dd, ul { margin: 0; padding: 0; }
button { font-family: inherit; color: inherit; cursor: pointer; }
button:focus-visible { outline: 3px solid #1450b8; outline-offset: 2px; }
.card { position: absolute; z-index: 3; border-radius: 24px; background: #fff; box-shadow: 0 14px 40px #1d2b4f33; }
.night .card { box-shadow: 0 14px 44px #0009; }

.now { left: 24px; top: 24px; width: 344px; padding: 20px 26px 18px; }
h1 { font-size: 21px; font-weight: 700; }
.live { font-size: 14px; color: #51618a; }
.live.bad { color: #b23c17; }
dl { display: grid; grid-template-columns: 1fr 1fr; gap: 12px 10px; margin: 14px 0; }
dl div { display: flex; flex-direction: column; }
dd { font-size: 38px; line-height: 1.15; font-weight: 700; font-variant-numeric: tabular-nums; }
dt { font-size: 14px; color: #51618a; }
.hot dd { color: #d13f1c; }
.trend { margin: 0 -8px; padding: 12px 14px 4px; border-radius: 18px; background: #e8f0fa; }
.trend p { display: flex; justify-content: space-between; font-size: 14px; }

nav { position: absolute; z-index: 3; right: 24px; top: 24px; display: flex; gap: 8px; }
nav :is(button, a) { min-height: 42px; display: flex; align-items: center; padding: 0 17px; border: 0; border-radius: 21px; background: #fff; color: inherit; font-size: 15px; text-decoration: none; box-shadow: 0 6px 24px #1d2b4f24; }
nav a:focus-visible { outline: 3px solid #1450b8; outline-offset: 2px; }

.events { right: 24px; top: 80px; width: 330px; padding: 15px 22px 12px; }
h2 { margin-bottom: 4px; font-size: 16px; font-weight: 650; }
ul { position: relative; list-style: none; }
li { display: flex; align-items: center; gap: 11px; height: 36px; font-size: 15px; }
li span { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
li i { flex: none; width: 9px; height: 9px; border-radius: 50%; background: #b4becb; }
li.order i, li.retry i { background: #ff5a36; }
li.dispatch i { background: #ff7a2f; box-shadow: 0 0 0 4px #ff7a2f33; }
time { font-size: 13px; color: #51618a; font-variant-numeric: tabular-nums; }
.empty { padding: 6px 0 10px; font-size: 14px; color: #51618a; }
.in-enter-active, .in-move { transition: transform 0.35s, opacity 0.35s; }
.in-enter-from { opacity: 0; transform: translateY(-10px); }
.in-leave-active { display: none; }

.legend { left: 24px; bottom: 28px; display: flex; gap: 2px; padding: 6px; border-radius: 23px; }
.legend button { display: flex; align-items: center; gap: 8px; min-height: 34px; padding: 0 13px; border: 0; border-radius: 17px; background: none; font-size: 14px; }
.legend button:hover { background: #e8f0fa; }
.legend button[aria-pressed='false'] { color: #7c89a8; text-decoration: line-through; }
.legend button[aria-pressed='false'] i { opacity: 0.25; }
.mini { width: 32px; height: 32px; margin: -5px -3px; background-size: 600% 600%; }
.mini.busy { opacity: 0.45; }
.dot { width: 13px; height: 13px; border-radius: 50%; background: #ff5a36; box-shadow: 0 0 0 4px #ff5a3633; }
.night .dot { background: #f0b400; box-shadow: 0 0 0 4px #ffd24a66; }
.note { position: absolute; z-index: 3; left: 24px; bottom: 82px; padding: 4px 13px; border-radius: 12px; background: #fff; font-size: 13px; color: #51618a; }

@media (prefers-reduced-motion: reduce) { .in-enter-active, .in-move { transition: none; } }

/* 屏幕不够高：先收起曲线，保住数字 */
@media (max-height: 620px) { .trend { display: none; } }

/* 手机：地图还是铺满，上面留四个数字和最新两条动静 */
@media (max-width: 760px) {
  .now { left: 12px; right: 12px; top: 12px; width: auto; padding: 12px 16px; border-radius: 20px; }
  h1 { font-size: 17px; }
  .live { font-size: 13px; }
  dl { grid-template-columns: repeat(4, auto); justify-content: space-between; margin: 8px 0 0; gap: 8px; }
  dd { font-size: 24px; }
  dt { font-size: 12px; }
  .trend, h2 { display: none; }
  nav { right: 20px; top: 19px; z-index: 4; gap: 6px; }
  nav :is(button, a) { min-height: 38px; padding: 0 13px; font-size: 14px; background: #e8f0fa; box-shadow: none; }
  .events { left: 12px; right: 12px; top: 140px; width: auto; padding: 5px 16px; border-radius: 18px; }
  li { height: 32px; font-size: 14px; }
  li:nth-child(n + 3) { display: none; }
  .empty { padding: 4px 0; }
  .legend { left: 12px; bottom: 30px; flex-direction: column; border-radius: 20px; }
  .note { left: 12px; bottom: 164px; }
}
</style>
