<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { Van, Promotion, Location, Flag, RefreshRight, CircleClose, Aim } from '@element-plus/icons-vue'
import { fetchSnapshot } from './api.js'
import { diffEvents } from './events.js'
import MapView from './components/MapView.vue'
import TrendChart from './components/TrendChart.vue'

const POLL_MS = 2000            // 每 2 秒拉一次快照（后端每秒最多生成一次）
const HISTORY = 60              // 趋势图保留最近 60 个点 = 2 分钟
const MAX_EVENTS = 6            // 实时事件只显示最新的几条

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

const stats = computed(() => snapshot.value?.stats)
const busyPct = computed(() => (trend.value.length ? trend.value[trend.value.length - 1].v : 0))

// 四个指标：都来自快照，不需要额外接口
const tiles = computed(() => {
  const st = stats.value
  if (!st) return []
  return [
    { label: '在线司机', value: st.online.toLocaleString() },
    // 进行中订单 = 等待派单 + 已派单（每个已派单的司机对应一单）+ 服务中（每个服务中的司机对应一单，
    // 包括司机在路上和行程中）。不能再加"司机在路上"的订单数，那些订单的司机已经算在服务中里了
    { label: '进行中订单', value: (st.pendingOrders + st.dispatched + st.inService).toLocaleString() },
    { label: '忙碌比例', value: `${busyPct.value}%` },
    { label: '等待派单', value: st.pendingOrders.toLocaleString() },
  ]
})

// 连接状态：数据超过 5 秒没更新就算延迟
const status = computed(() => {
  if (error.value) return { cls: 'bad', text: '连接失败，正在重试' }
  if (!snapshot.value) return { cls: 'idle', text: '连接中' }
  const age = (now.value - snapshot.value.generatedAt) / 1000
  return age > 5 ? { cls: 'warn', text: `数据延迟 ${Math.round(age)} 秒` } : { cls: 'ok', text: '实时数据 · 每 2 秒刷新' }
})

const EVENT_ICON = { order: Location, dispatch: Promotion, retry: RefreshRight, arrive: Aim, pickup: Flag, cancel: CircleClose }
const time = (t) => new Date(t).toLocaleTimeString('zh-CN', { hour12: false })

const layers = reactive({ available: true, dispatched: true, inService: true, orders: true, lines: true })
const legend = [
  { key: 'available', label: '空闲', color: 'var(--available)' },
  { key: 'dispatched', label: '已派单', color: 'var(--dispatched)' },
  { key: 'inService', label: '服务中', color: 'var(--in-service)' },
  { key: 'orders', label: '乘客', color: 'var(--pending)' },
]
</script>

<template>
  <div class="page">
    <div class="board">
      <!-- 标题栏 -->
      <header class="header">
        <el-icon :size="26" class="brand-icon"><Van /></el-icon>
        <span class="title">网约车派单系统</span>
        <span class="subtitle">实时派单大屏</span>
        <a class="to-assistant" href="/assistant">去叫车</a>
        <span class="status" :class="status.cls"><i></i>{{ status.text }}</span>
      </header>

      <div class="body">
        <!-- 地图 -->
        <section class="map-area">
          <MapView :snapshot="snapshot" :layers="layers" map-style="amap://styles/whitesmoke" @mode="mode = $event" />

          <!-- 图例：点一下可以隐藏 / 显示这一类 -->
          <div class="legend">
            <button v-for="l in legend" :key="l.key" :class="{ off: !layers[l.key] }"
                    @click="layers[l.key] = !layers[l.key]" :title="layers[l.key] ? '点击隐藏' : '点击显示'">
              <i :style="{ background: l.color }"></i>{{ l.label }}
            </button>
          </div>

          <div v-if="mode && mode !== 'amap'" class="map-note">
            {{ mode === 'canvas' ? '未配置高德 Key，当前为简易画布' : '高德地图加载失败，当前为简易画布' }}
          </div>
        </section>

        <!-- 右侧面板 -->
        <aside class="panel">
          <div class="tiles">
            <template v-if="tiles.length">
              <div v-for="t in tiles" :key="t.label" class="tile">
                <div class="tile-label">{{ t.label }}</div>
                <div class="tile-value">{{ t.value }}</div>
              </div>
            </template>
            <template v-else>
              <div v-for="i in 4" :key="i" class="tile"><el-skeleton :rows="1" animated /></div>
            </template>
          </div>

          <div class="section-title">实时事件</div>
          <ul class="events">
            <li v-for="e in events" :key="e.key">
              <el-icon :size="18" class="event-icon" :class="e.type"><component :is="EVENT_ICON[e.type]" /></el-icon>
              <span class="event-text">{{ e.text }}</span>
              <span class="event-time">{{ time(e.t) }}</span>
            </li>
            <li v-if="!events.length" class="events-empty">等待订单变化…</li>
          </ul>

          <div class="card">
            <div class="card-head">
              <span>忙碌比例 · 最近 2 分钟</span>
              <b>{{ busyPct }}%</b>
            </div>
            <TrendChart :points="trend" />
          </div>
        </aside>
      </div>
    </div>
  </div>
</template>

<style scoped>
.page { height: 100vh; padding: 16px; background: #f7f7f5; }
.board { height: 100%; display: flex; flex-direction: column; background: #fff; border: 1px solid #e8e8e4; border-radius: 16px; overflow: hidden; }

/* 标题栏 */
.header { display: flex; align-items: center; gap: 12px; height: 64px; padding: 0 28px; border-bottom: 1px solid #ededea; flex: none; }
.brand-icon { color: #1f5fbf; }
.title { font-size: 20px; font-weight: 500; color: #222; }
.subtitle { font-size: 15px; color: #8a8a85; }
.to-assistant { margin-left: auto; padding: 10px 4px; font-size: 15px; color: #1a6b52; text-decoration: none; }
.to-assistant:hover { text-decoration: underline; }
.status { margin-left: 16px; display: inline-flex; align-items: center; gap: 8px; font-size: 15px; }
.status i { width: 9px; height: 9px; border-radius: 50%; background: currentColor; }
.status.ok { color: #1f8a4c; }
.status.ok i { animation: blink 2s ease-in-out infinite; }
.status.warn { color: #b7791f; }
.status.bad { color: #c2410c; }
.status.idle { color: #8a8a85; }
@keyframes blink { 50% { opacity: 0.35; } }

.body { flex: 1; min-height: 0; display: flex; }

/* 地图 */
.map-area { flex: 1; min-width: 0; position: relative; border-right: 1px solid #ededea; }
.legend { position: absolute; left: 20px; bottom: 20px; z-index: 5; display: flex; gap: 4px; padding: 6px 8px; background: #fff; border: 1px solid #e6e6e2; border-radius: 12px; }
.legend button { display: inline-flex; align-items: center; gap: 6px; border: 0; background: none; padding: 4px 8px; border-radius: 8px; font-size: 14px; color: #444; cursor: pointer; }
.legend button:hover { background: #f4f4f1; }
.legend button.off { color: #b5b5b0; }
.legend button.off i { opacity: 0.3; }
.legend i { width: 10px; height: 10px; border-radius: 50%; }
.map-note { position: absolute; top: 16px; left: 20px; z-index: 5; font-size: 13px; color: #8a8a85; background: rgba(255, 255, 255, 0.9); border-radius: 8px; padding: 4px 10px; }

/* 右侧面板 */
.panel { width: 520px; flex: none; padding: 24px 24px 20px; display: flex; flex-direction: column; overflow-y: auto; }
.tiles { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }
.tile { background: #f3f3f1; border-radius: 14px; padding: 16px 20px; min-height: 96px; }
.tile-label { font-size: 15px; color: #6b6b66; }
.tile-value { font-size: 32px; font-weight: 500; color: #1d1d1b; margin-top: 4px; font-variant-numeric: tabular-nums; letter-spacing: -0.5px; }

.section-title { font-size: 16px; color: #6b6b66; margin: 26px 0 8px; }
.events { list-style: none; margin: 0; padding: 0; min-height: 228px; }
.events li { display: flex; align-items: center; gap: 12px; height: 38px; font-size: 15px; color: #2b2b28; animation: slide-in 0.35s ease-out; }
.event-icon { color: #55554f; flex: none; }
.event-icon.dispatch { color: var(--dispatched); }
.event-icon.order { color: var(--pending); }
.event-icon.retry { color: #b7791f; }
.event-icon.pickup, .event-icon.arrive { color: var(--available); }
.event-text { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.event-time { color: #8a8a85; font-size: 14px; font-variant-numeric: tabular-nums; }
.events-empty { color: #a3a39b !important; }
@keyframes slide-in { from { opacity: 0; transform: translateY(-6px); } }

.card { margin-top: auto; border: 1px solid #e6e6e2; border-radius: 14px; padding: 14px 16px 6px; }
.card-head { display: flex; justify-content: space-between; align-items: baseline; font-size: 15px; color: #6b6b66; }
.card-head b { font-size: 18px; font-weight: 500; color: #1d1d1b; }

/* 手机等窄屏：右侧面板固定 520px 宽，屏幕不够时地图会被挤成 0 宽，所以改成上下排列：地图在上、面板在下，整页可以滚动 */
@media (max-width: 900px) {
  .page { height: auto; min-height: 100vh; padding: 0; }
  .board { border-radius: 0; border: 0; }
  .header { height: 52px; padding: 0 14px; gap: 8px; }
  .title { font-size: 16px; }
  .subtitle { display: none; }
  .to-assistant { font-size: 13px; }
  .status { margin-left: 0; font-size: 12px; }
  .body { flex-direction: column; }
  .map-area { flex: none; height: 62vh; border-right: 0; border-bottom: 1px solid #ededea; }
  .legend { left: 10px; bottom: 10px; padding: 4px; }
  .legend button { font-size: 12px; padding: 3px 6px; }
  .panel { width: auto; padding: 16px 14px; overflow: visible; }
  .tiles { gap: 10px; }
  .tile { min-height: 0; padding: 12px 14px; }
  .tile-value { font-size: 24px; }
  .events { min-height: 0; }
  .events li { font-size: 13px; }
  .card { margin-top: 16px; }
}
</style>
