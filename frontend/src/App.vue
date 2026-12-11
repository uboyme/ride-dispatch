<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { Van } from '@element-plus/icons-vue'
import { fetchSnapshot } from './api.js'
import MapView from './components/MapView.vue'
import TrendChart from './components/TrendChart.vue'

const POLL_MS = 2000            // 每 2 秒拉一次快照（后端每秒最多生成一次）
const HISTORY = 60              // 趋势图保留最近 60 个点 = 2 分钟

const snapshot = ref(null)
const error = ref('')
const mode = ref('')
const trend = ref([])
const now = ref(Date.now())
const mapStyle = ref('amap://styles/normal')
const layers = reactive({ available: true, dispatched: true, inService: true, orders: true, lines: true })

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
const pct = (n) => (stats.value?.online ? Math.round((n / stats.value.online) * 100) : 0)
const busyPct = computed(() => (trend.value.length ? trend.value[trend.value.length - 1].v : 0))

const driverRows = computed(() => stats.value ? [
  { key: 'available', label: '空闲', count: stats.value.available, color: 'var(--available)' },
  { key: 'dispatched', label: '已派单', count: stats.value.dispatched, color: 'var(--dispatched)' },
  { key: 'inService', label: '服务中', count: stats.value.inService, color: 'var(--in-service)' },
] : [])

// 连接状态：数据超过 5 秒没更新就算延迟
const status = computed(() => {
  if (error.value) return { type: 'danger', text: '连接失败' }
  if (!snapshot.value) return { type: 'info', text: '连接中' }
  const age = (now.value - snapshot.value.generatedAt) / 1000
  return age > 5 ? { type: 'warning', text: `延迟 ${Math.round(age)} 秒` } : { type: 'success', text: '实时' }
})
const updatedAt = computed(() => snapshot.value
  ? new Date(snapshot.value.generatedAt).toLocaleTimeString('zh-CN', { hour12: false }) : '--:--:--')

const styleOptions = [
  { label: '标准', value: 'amap://styles/normal' },
  { label: '浅色', value: 'amap://styles/whitesmoke' },
  { label: '深色', value: 'amap://styles/darkblue' },
]
</script>

<template>
  <MapView :snapshot="snapshot" :layers="layers" :map-style="mapStyle" @mode="mode = $event" />

  <!-- 顶部标题栏 -->
  <header class="topbar">
    <div class="brand">
      <el-icon :size="22" color="var(--el-color-primary)"><Van /></el-icon>
      <span class="title">网约车派单 · 实时监控</span>
      <span class="sub">Spring Boot · Redis GEO · RabbitMQ · WebSocket</span>
    </div>
    <div class="right">
      <el-segmented v-if="mode === 'amap'" v-model="mapStyle" :options="styleOptions" size="small" />
      <span class="updated">更新于 {{ updatedAt }}</span>
      <el-tag :type="status.type" effect="light" round>{{ status.text }}</el-tag>
    </div>
  </header>

  <el-alert v-if="mode && mode !== 'amap'" class="notice" type="info" show-icon :closable="false"
            :title="mode === 'canvas' ? '未配置高德地图 Key，当前为简易画布' : '高德地图加载失败，当前为简易画布'"
            description="在 .env 中填写 AMAP_KEY 和 AMAP_SECURITY_CODE 后重新构建，即可显示真实地图" />

  <el-alert v-if="error" class="notice" type="error" show-icon :closable="false"
            :title="`获取数据失败：${error}`" description="检查后端是否启动；数据恢复后会自动继续刷新" />

  <!-- 左侧数据卡片 -->
  <aside class="left">
    <el-card class="glass" shadow="never">
      <template #header>司机</template>
      <el-skeleton v-if="!stats" :rows="3" animated />
      <template v-else>
        <el-statistic title="在线司机" :value="stats.online" />
        <div v-for="row in driverRows" :key="row.key" class="row">
          <div class="row-head">
            <i class="dot" :style="{ background: row.color }"></i>
            <span>{{ row.label }}</span>
            <b>{{ row.count }}</b>
            <em>{{ pct(row.count) }}%</em>
          </div>
          <el-progress :percentage="pct(row.count)" :color="row.color" :stroke-width="5" :show-text="false" />
        </div>
      </template>
    </el-card>

    <el-card class="glass" shadow="never">
      <template #header>订单</template>
      <el-row v-if="stats" :gutter="12">
        <el-col :span="12">
          <el-statistic :value="stats.pendingOrders">
            <template #title><span class="stat-title"><i class="dot" style="background: var(--pending)"></i>等待派单</span></template>
          </el-statistic>
        </el-col>
        <el-col :span="12">
          <el-statistic :value="stats.pickupOrders">
            <template #title><span class="stat-title"><i class="ring" style="border-color: var(--pickup)"></i>司机在路上</span></template>
          </el-statistic>
        </el-col>
      </el-row>
      <el-skeleton v-else :rows="1" animated />
    </el-card>

    <el-card class="glass" shadow="never">
      <template #header>
        <div class="card-head">忙碌比例<span>最近 2 分钟</span><b>{{ busyPct }}%</b></div>
      </template>
      <TrendChart :points="trend" />
    </el-card>
  </aside>

  <!-- 右下角：图层开关兼图例 -->
  <el-card class="glass layers" shadow="never">
    <template #header>图层</template>
    <el-checkbox v-model="layers.available"><i class="dot" style="background: var(--available)"></i> 空闲司机</el-checkbox>
    <el-checkbox v-model="layers.dispatched"><i class="dot" style="background: var(--dispatched)"></i> 已派单司机</el-checkbox>
    <el-checkbox v-model="layers.inService"><i class="dot" style="background: var(--in-service)"></i> 服务中司机</el-checkbox>
    <el-checkbox v-model="layers.orders"><i class="dot" style="background: var(--pending)"></i> 乘客上车点</el-checkbox>
    <el-checkbox v-model="layers.lines"><i class="line"></i> 司机 → 乘客</el-checkbox>
    <el-text v-if="mode === 'amap'" size="small" type="info" class="hint">点击地图上的点查看详情</el-text>
  </el-card>
</template>

<style scoped>
.topbar {
  position: absolute; top: 0; left: 0; right: 0; height: 56px; z-index: 20;
  display: flex; align-items: center; justify-content: space-between; padding: 0 20px;
  background: rgba(255, 255, 255, 0.96);
  border-bottom: 1px solid var(--el-border-color-light);
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.06);
}
.brand { display: flex; align-items: center; gap: 10px; }
.title { font-size: 17px; font-weight: 600; letter-spacing: 1px; }
.sub { font-size: 12px; color: var(--el-text-color-secondary); margin-left: 6px; }
.right { display: flex; align-items: center; gap: 14px; }
.updated { font-size: 12px; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }

.notice { position: absolute; bottom: 24px; left: 50%; transform: translateX(-50%); width: 460px; z-index: 20; }

.left { position: absolute; top: 72px; left: 16px; width: 300px; z-index: 10; display: flex; flex-direction: column; gap: 12px; }
.row { margin-top: 10px; }
.row-head { display: flex; align-items: center; gap: 8px; font-size: 13px; margin-bottom: 4px; }
.row-head b { margin-left: auto; font-variant-numeric: tabular-nums; }
.row-head em { width: 36px; text-align: right; font-style: normal; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }
.stat-title { display: inline-flex; align-items: center; gap: 6px; }
.card-head { display: flex; align-items: baseline; gap: 8px; }
.card-head span { font-weight: 400; font-size: 12px; color: var(--el-text-color-secondary); }
.card-head b { margin-left: auto; font-size: 15px; color: var(--in-service); }

.layers { position: absolute; right: 16px; bottom: 24px; width: 180px; z-index: 10; }
.layers :deep(.el-card__body) { display: flex; flex-direction: column; padding: 6px 16px 10px; }
.layers .el-checkbox { margin-right: 0; height: 28px; }
/* 勾选后文字不变蓝，保持和图例一样的颜色 */
.layers :deep(.el-checkbox__input.is-checked + .el-checkbox__label) { color: var(--el-text-color-primary); }
.hint { margin-top: 4px; }
.line { width: 14px; height: 0; border-top: 2px dashed var(--pickup); display: inline-block; vertical-align: middle; }
</style>
