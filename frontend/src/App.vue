<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { fetchSnapshot } from './api.js'
import MapView from './components/MapView.vue'
import Sparkline from './components/Sparkline.vue'

const POLL_MS = 2000            // 每 2 秒拉一次快照（后端每秒最多生成一次）
const HISTORY = 60              // 忙碌比例保留最近 60 个点 = 2 分钟

const snapshot = ref(null)
const error = ref('')
const mode = ref('')
const busyHistory = ref([])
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
    snapshot.value = s
    error.value = ''
    const online = s.stats.online
    const busy = online ? (s.stats.dispatched + s.stats.inService) / online : 0
    busyHistory.value = [...busyHistory.value, busy].slice(-HISTORY)
  } catch (e) {
    error.value = `获取数据失败：${e.message}`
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
const pct = (n) => (stats.value?.online ? Math.round((n / stats.value.online) * 100) : 0)
const busyPct = computed(() => (stats.value ? pct(stats.value.dispatched + stats.value.inService) : 0))
const ageSec = computed(() => (snapshot.value ? Math.max(0, Math.round((now.value - snapshot.value.generatedAt) / 1000)) : null))
const modeText = computed(() => ({
  amap: '',
  canvas: '未配置高德 Key，使用简易画布显示',
  'canvas-fallback': '高德地图加载失败，使用简易画布显示',
}[mode.value] || ''))
</script>

<template>
  <MapView :snapshot="snapshot" @mode="mode = $event" />

  <aside class="panel">
    <h1>网约车派单 · 实时地图</h1>

    <template v-if="stats">
      <div class="big">
        <span class="num">{{ stats.online }}</span>
        <span class="label">在线司机</span>
      </div>

      <ul class="rows">
        <li><i class="dot" style="background: var(--available)"></i>空闲<b>{{ stats.available }}</b><em>{{ pct(stats.available) }}%</em></li>
        <li><i class="dot" style="background: var(--dispatched)"></i>已派单<b>{{ stats.dispatched }}</b><em>{{ pct(stats.dispatched) }}%</em></li>
        <li><i class="dot" style="background: var(--in-service)"></i>服务中<b>{{ stats.inService }}</b><em>{{ pct(stats.inService) }}%</em></li>
      </ul>

      <ul class="rows">
        <li><i class="dot" style="background: var(--pending)"></i>等待派单<b>{{ stats.pendingOrders }}</b><em>单</em></li>
        <li><i class="ring" style="border-color: var(--pickup)"></i>司机在路上<b>{{ stats.pickupOrders }}</b><em>单</em></li>
      </ul>

      <div class="spark-box">
        <div class="spark-title">忙碌比例 <b>{{ busyPct }}%</b><span>最近 2 分钟</span></div>
        <Sparkline :values="busyHistory" />
      </div>
    </template>
    <p v-else-if="!error" class="muted">加载中…</p>

    <p v-if="error" class="error">{{ error }}</p>
    <p v-else-if="ageSec !== null" class="muted">{{ ageSec <= 2 ? '实时' : `${ageSec} 秒前` }}更新 · 每 2 秒刷新</p>
    <p v-if="modeText" class="muted">{{ modeText }}</p>
  </aside>
</template>

<style scoped>
.panel {
  position: absolute; top: 16px; left: 16px; width: 252px;
  padding: 16px; border-radius: 12px;
  background: rgba(15, 23, 42, 0.88); border: 1px solid rgba(148, 163, 184, 0.2);
  backdrop-filter: blur(6px);
  font-size: 13px; z-index: 10;
}
h1 { font-size: 15px; font-weight: 600; margin: 0 0 12px; }
.big { display: flex; align-items: baseline; gap: 8px; margin-bottom: 8px; }
.big .num { font-size: 30px; font-weight: 600; font-variant-numeric: tabular-nums; }
.big .label { color: #94a3b8; }
.rows { list-style: none; margin: 0 0 10px; padding: 8px 0 0; border-top: 1px solid rgba(148, 163, 184, 0.15); }
.rows li { display: flex; align-items: center; gap: 8px; padding: 3px 0; }
.rows b { margin-left: auto; font-variant-numeric: tabular-nums; font-weight: 600; }
.rows em { width: 34px; text-align: right; color: #94a3b8; font-style: normal; font-variant-numeric: tabular-nums; }
.dot { width: 9px; height: 9px; border-radius: 50%; display: inline-block; }
.ring { width: 9px; height: 9px; border-radius: 50%; border: 2px solid; display: inline-block; }
.spark-box { border-top: 1px solid rgba(148, 163, 184, 0.15); padding-top: 8px; }
.spark-title { display: flex; align-items: baseline; gap: 6px; margin-bottom: 6px; }
.spark-title span { margin-left: auto; color: #94a3b8; font-size: 12px; }
.muted { color: #94a3b8; font-size: 12px; margin: 8px 0 0; }
.error { color: #fca5a5; font-size: 12px; margin: 8px 0 0; }
</style>
