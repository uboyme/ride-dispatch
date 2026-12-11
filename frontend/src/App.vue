<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { Van, MapLocation, Location, User, Link, Search, Odometer, Timer, Position, Top, Bottom } from '@element-plus/icons-vue'
import { fetchSnapshot, DriverStatus } from './api.js'
import { DRIVER_STATUS_TEXT, ORDER_STATUS_TEXT, driverColor, orderColor, isPending, coord } from './colors.js'
import MapView from './components/MapView.vue'
import TrendChart from './components/TrendChart.vue'
import VirtualList from './components/VirtualList.vue'

const POLL_MS = 2000            // 每 2 秒拉一次快照（后端每秒最多生成一次）
const HISTORY = 60              // 趋势图保留最近 60 个点 = 2 分钟
const ROW_HEIGHT = 72           // 列表每行高度（虚拟列表要求固定行高）

// ---------- 数据：定时拉取快照 ----------
const snapshot = ref(null)
const error = ref('')
const mode = ref('')
const trend = ref([])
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
    const { online, dispatched, inService } = s.stats
    const busy = online ? Math.round(((dispatched + inService) / online) * 100) : 0
    trend.value = [...trend.value, { t: s.generatedAt, v: busy, stats: s.stats }].slice(-HISTORY)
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

// ---------- 顶部指标卡：当前值 + 和 1 分钟前比的变化 ----------
const busyOf = (st) => (st.online ? Math.round(((st.dispatched + st.inService) / st.online) * 100) : 0)
const minuteAgo = computed(() => {
  const h = trend.value
  if (h.length < 2) return null
  const target = h[h.length - 1].t - 60_000
  return (h.find((p) => p.t >= target) ?? h[0]).stats
})
const kpis = computed(() => {
  const st = stats.value
  if (!st) return []
  const old = minuteAgo.value
  const delta = (now, then) => (old ? now - then : null)
  return [
    { label: '在线司机', value: st.online, unit: '人', icon: Van, color: '#2563eb',
      sub: `空闲 ${st.available} · 忙碌 ${st.dispatched + st.inService}`, delta: delta(st.online, old?.online) },
    { label: '忙碌比例', value: busyOf(st), unit: '%', icon: Odometer, color: '#7c3aed',
      sub: '已派单 + 服务中', delta: delta(busyOf(st), old && busyOf(old)), deltaUnit: '%', neutral: true },
    { label: '等待派单', value: st.pendingOrders, unit: '单', icon: Timer, color: '#dc2626',
      sub: '还没找到司机的订单', delta: delta(st.pendingOrders, old?.pendingOrders), lowerIsBetter: true },
    { label: '司机在路上', value: st.pickupOrders, unit: '单', icon: Position, color: '#ea580c',
      sub: '已派单、还没接到乘客', delta: delta(st.pickupOrders, old?.pickupOrders), neutral: true },
  ]
})
const busyPct = computed(() => (trend.value.length ? trend.value[trend.value.length - 1].v : 0))

// 连接状态：数据超过 5 秒没更新就算延迟
const status = computed(() => {
  if (error.value) return { type: 'danger', text: '连接失败' }
  if (!snapshot.value) return { type: 'info', text: '连接中' }
  const age = (now.value - snapshot.value.generatedAt) / 1000
  return age > 5 ? { type: 'warning', text: `延迟 ${Math.round(age)} 秒` } : { type: 'success', text: '实时' }
})
const updatedAt = computed(() => snapshot.value
  ? new Date(snapshot.value.generatedAt).toLocaleTimeString('zh-CN', { hour12: false }) : '--:--:--')

// ---------- 列表：标签页、搜索、筛选、排序 ----------
const tab = ref('drivers')
const keyword = ref('')
const driverFilter = ref(0)          // 0 = 全部，否则是 DriverStatus
const driverSort = ref('status')
const orderFilter = ref('all')
const orderSort = ref('newest')

const driverFilterOptions = [
  { label: '全部状态', value: 0 },
  { label: '空闲', value: DriverStatus.AVAILABLE },
  { label: '已派单', value: DriverStatus.DISPATCHED },
  { label: '服务中', value: DriverStatus.IN_SERVICE },
]
const driverSortOptions = [
  { label: '按状态', value: 'status' },
  { label: '编号从小到大', value: 'idAsc' },
  { label: '编号从大到小', value: 'idDesc' },
]
const orderFilterOptions = [
  { label: '全部订单', value: 'all' },
  { label: '等待派单', value: 'pending' },
  { label: '司机在路上', value: 'pickup' },
]
const orderSortOptions = [
  { label: '最新的在前', value: 'newest' },
  { label: '最早的在前', value: 'oldest' },
]

// 司机 → 他正在接的订单（快照里只有还没上车的订单）
const orderByDriver = computed(() => {
  const m = new Map()
  for (const o of snapshot.value?.orders ?? []) if (o.driverId != null) m.set(o.driverId, o)
  return m
})

// 按状态排序时：已派单（最需要关注）→ 服务中 → 空闲
const STATUS_RANK = { [DriverStatus.DISPATCHED]: 0, [DriverStatus.IN_SERVICE]: 1, [DriverStatus.AVAILABLE]: 2 }

const driverList = computed(() => {
  let list = snapshot.value?.drivers ?? []
  if (driverFilter.value) list = list.filter((d) => d.status === driverFilter.value)
  const kw = keyword.value.trim()
  if (kw) list = list.filter((d) => String(d.id).includes(kw))
  const sorted = [...list]
  if (driverSort.value === 'idAsc') sorted.sort((a, b) => a.id - b.id)
  else if (driverSort.value === 'idDesc') sorted.sort((a, b) => b.id - a.id)
  else sorted.sort((a, b) => STATUS_RANK[a.status] - STATUS_RANK[b.status] || a.id - b.id)
  return sorted
})

const orderList = computed(() => {
  let list = snapshot.value?.orders ?? []
  if (orderFilter.value === 'pending') list = list.filter(isPending)
  else if (orderFilter.value === 'pickup') list = list.filter((o) => !isPending(o))
  const kw = keyword.value.trim()
  if (kw) list = list.filter((o) => String(o.id).includes(kw) || String(o.driverId ?? '').includes(kw))
  return [...list].sort((a, b) => (orderSort.value === 'newest' ? b.id - a.id : a.id - b.id))
})

// ---------- 选中：列表和地图互相联动 ----------
const mapRef = ref(null)
const driverListRef = ref(null)
const orderListRef = ref(null)
const selected = ref(null)   // { type: 'driver' | 'order', id }

const isSelected = (type, id) => selected.value?.type === type && selected.value?.id === id

// 列表里点一项：地图飞过去
function selectFromList(type, id) {
  selected.value = { type, id }
  mapRef.value?.focus(selected.value)
}

// 地图上点了一个点：切到对应标签页，列表滚动到这一行
async function selectFromMap(sel) {
  selected.value = sel
  if (!sel) return
  tab.value = sel.type === 'driver' ? 'drivers' : 'orders'
  await nextTick()
  if (sel.type === 'driver') driverListRef.value?.scrollToIndex(driverList.value.findIndex((d) => d.id === sel.id))
  else orderListRef.value?.scrollToIndex(orderList.value.findIndex((o) => o.id === sel.id))
}

// ---------- 地图：图层、底图风格 ----------
const layers = reactive({ available: true, dispatched: true, inService: true, orders: true, lines: true })
const mapStyle = ref('amap://styles/normal')
const styleOptions = [
  { label: '标准', value: 'amap://styles/normal' },
  { label: '浅色', value: 'amap://styles/whitesmoke' },
  { label: '深色', value: 'amap://styles/darkblue' },
]

const tint = (color) => color + '1a'   // 颜色加 10% 透明度，做图标的浅色底
</script>

<template>
  <div class="shell">
    <!-- ========== 左侧导航 ========== -->
    <aside class="sidebar">
      <div class="brand">
        <div class="logo"><el-icon :size="18"><Van /></el-icon></div>
        <div>
          <div class="brand-name">派单监控</div>
          <div class="brand-sub">ride-dispatch</div>
        </div>
      </div>

      <nav class="nav">
        <a class="nav-item active"><el-icon><MapLocation /></el-icon>实时地图</a>
        <div class="nav-section">项目</div>
        <a class="nav-item" href="https://github.com/uboyme/ride-dispatch" target="_blank" rel="noopener">
          <el-icon><Link /></el-icon>GitHub 仓库
        </a>
      </nav>

      <div class="side-card">
        <div class="side-card-head">
          <span><el-icon><Odometer /></el-icon>忙碌比例</span>
          <b>{{ busyPct }}%</b>
        </div>
        <div class="side-card-sub">最近 2 分钟，忙碌 = 已派单 + 服务中</div>
        <TrendChart :points="trend" />
      </div>

      <div class="system">
        <span class="pulse" :class="status.type"></span>
        <div>
          <div class="system-title">{{ status.text }}</div>
          <div class="system-sub">更新于 {{ updatedAt }} · 每 2 秒刷新</div>
        </div>
      </div>
    </aside>

    <!-- ========== 主区域 ========== -->
    <main class="main">
      <header class="header">
        <div class="title">
          <div class="title-icon"><el-icon :size="20"><MapLocation /></el-icon></div>
          <div>
            <h1>实时地图</h1>
            <p>模拟器驱动 · 每 2 秒刷新 · 点击列表或地图查看详情</p>
          </div>
        </div>
        <div class="header-right">
          <el-tag :type="status.type" effect="light" round size="large">
            <span class="live-dot" :class="status.type"></span>{{ status.text }}
          </el-tag>
          <el-segmented v-if="mode === 'amap'" v-model="mapStyle" :options="styleOptions" />
        </div>
      </header>

      <!-- 指标卡 -->
      <div class="kpis">
        <template v-if="kpis.length">
          <div v-for="k in kpis" :key="k.label" class="kpi">
            <div class="kpi-icon" :style="{ background: k.color + '14', color: k.color }"><el-icon :size="20"><component :is="k.icon" /></el-icon></div>
            <div class="kpi-body">
              <div class="kpi-label">{{ k.label }}</div>
              <div class="kpi-value">{{ k.value.toLocaleString() }}<small>{{ k.unit }}</small></div>
              <div class="kpi-sub">{{ k.sub }}</div>
            </div>
            <div v-if="k.delta" class="kpi-delta"
                 :class="k.neutral ? 'neutral' : (k.delta > 0) !== !!k.lowerIsBetter ? 'up' : 'down'">
              <el-icon><Top v-if="k.delta > 0" /><Bottom v-else /></el-icon>{{ Math.abs(k.delta) }}{{ k.deltaUnit ?? '' }}
              <span>较 1 分钟前</span>
            </div>
          </div>
        </template>
        <el-skeleton v-else :rows="1" animated />
      </div>

      <div class="toolbar">
        <div class="tabs">
          <button :class="{ on: tab === 'drivers' }" @click="tab = 'drivers'">
            司机 <span class="count">{{ snapshot?.drivers.length ?? 0 }}</span>
          </button>
          <button :class="{ on: tab === 'orders' }" @click="tab = 'orders'">
            订单 <span class="count">{{ snapshot?.orders.length ?? 0 }}</span>
          </button>
        </div>
        <div class="filters">
          <el-input v-model="keyword" :prefix-icon="Search" clearable style="width: 200px"
                    :placeholder="tab === 'drivers' ? '搜索司机编号' : '搜索订单或司机编号'" />
          <template v-if="tab === 'drivers'">
            <el-select v-model="driverFilter" :options="driverFilterOptions" style="width: 120px" />
            <el-select v-model="driverSort" :options="driverSortOptions" style="width: 140px" />
          </template>
          <template v-else>
            <el-select v-model="orderFilter" :options="orderFilterOptions" style="width: 120px" />
            <el-select v-model="orderSort" :options="orderSortOptions" style="width: 140px" />
          </template>
        </div>
      </div>

      <div class="content">
        <!-- 列表 -->
        <section class="list">
          <div class="list-title">
            {{ tab === 'drivers' ? '全部司机' : '还没上车的订单' }}
            <span>{{ tab === 'drivers' ? driverList.length : orderList.length }}</span>
          </div>

          <el-skeleton v-if="!snapshot" :rows="6" animated style="padding: 0 4px" />

          <VirtualList v-else-if="tab === 'drivers'" ref="driverListRef" :items="driverList" :item-height="ROW_HEIGHT" class="rows">
            <template #default="{ item: d }">
              <div class="row" :class="{ active: isSelected('driver', d.id) }" @click="selectFromList('driver', d.id)">
                <div class="avatar" :style="{ background: tint(driverColor(d.status)), color: driverColor(d.status) }">
                  <el-icon :size="18"><Van /></el-icon>
                </div>
                <div class="row-body">
                  <div class="row-line1">
                    <b>司机 #{{ d.id }}</b>
                    <span class="status" :style="{ color: driverColor(d.status) }">
                      <i class="dot" :style="{ background: driverColor(d.status) }"></i>{{ DRIVER_STATUS_TEXT[d.status] }}
                    </span>
                  </div>
                  <div class="row-line2"><el-icon><Location /></el-icon>{{ coord(d.lng, d.lat) }}</div>
                </div>
                <div class="row-meta" v-if="orderByDriver.get(d.id)">订单 #{{ orderByDriver.get(d.id).id }}</div>
              </div>
            </template>
          </VirtualList>

          <VirtualList v-else ref="orderListRef" :items="orderList" :item-height="ROW_HEIGHT" class="rows">
            <template #default="{ item: o }">
              <div class="row" :class="{ active: isSelected('order', o.id) }" @click="selectFromList('order', o.id)">
                <div class="avatar" :style="{ background: tint(orderColor(o)), color: orderColor(o) }">
                  <el-icon :size="18"><User /></el-icon>
                </div>
                <div class="row-body">
                  <div class="row-line1">
                    <b>订单 #{{ o.id }}</b>
                    <span class="status" :style="{ color: orderColor(o) }">
                      <i class="dot" :style="{ background: orderColor(o) }"></i>{{ ORDER_STATUS_TEXT[o.status] }}
                    </span>
                  </div>
                  <div class="row-line2"><el-icon><Location /></el-icon>{{ coord(o.lng, o.lat) }}</div>
                </div>
                <div class="row-meta">{{ o.driverId != null ? `司机 #${o.driverId}` : '找司机中' }}</div>
              </div>
            </template>
          </VirtualList>

          <el-empty v-if="snapshot && (tab === 'drivers' ? driverList : orderList).length === 0"
                    :image-size="80" description="没有符合条件的结果" class="empty" />
        </section>

        <!-- 地图 -->
        <section class="map-card">
          <MapView ref="mapRef" :snapshot="snapshot" :layers="layers" :map-style="mapStyle"
                   @mode="mode = $event" @select="selectFromMap" />

          <el-alert v-if="mode && mode !== 'amap'" class="notice" type="info" :closable="false" show-icon
                    :title="mode === 'canvas' ? '未配置高德 Key：当前为简易画布，填写 .env 中的 AMAP_KEY 后显示真实地图' : '高德地图加载失败，当前为简易画布'" />
          <el-alert v-if="error" class="notice" type="error" :closable="false" show-icon
                    :title="`获取数据失败：${error}（恢复后会自动继续刷新）`" />

          <!-- 图例兼图层开关 -->
          <div class="legend" v-if="stats">
            <el-checkbox v-model="layers.available">
              <i class="dot" style="background: var(--available)"></i><span class="lg-label">空闲</span><b>{{ stats.available }}</b>
            </el-checkbox>
            <el-checkbox v-model="layers.dispatched">
              <i class="dot" style="background: var(--dispatched)"></i><span class="lg-label">已派单</span><b>{{ stats.dispatched }}</b>
            </el-checkbox>
            <el-checkbox v-model="layers.inService">
              <i class="dot" style="background: var(--in-service)"></i><span class="lg-label">服务中</span><b>{{ stats.inService }}</b>
            </el-checkbox>
            <el-checkbox v-model="layers.orders">
              <i class="dot" style="background: var(--pending)"></i><span class="lg-label">乘客</span><b>{{ snapshot.orders.length }}</b>
            </el-checkbox>
            <el-checkbox v-model="layers.lines">
              <i class="line"></i><span class="lg-label">司机 → 乘客</span>
            </el-checkbox>
          </div>
        </section>
      </div>
    </main>
  </div>
</template>

<style scoped>
.shell { display: flex; height: 100vh; background: #f4f4f2; }

/* ---------- 左侧导航 ---------- */
.sidebar { width: 248px; flex: none; display: flex; flex-direction: column; padding: 20px 14px 16px; }
.brand { display: flex; align-items: center; gap: 10px; padding: 0 8px 20px; }
.logo { width: 34px; height: 34px; border-radius: 10px; display: grid; place-items: center; color: #fff; background: var(--el-color-primary); }
.brand-name { font-size: 16px; font-weight: 600; }
.brand-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.nav { display: flex; flex-direction: column; gap: 2px; }
.nav-item { display: flex; align-items: center; gap: 10px; padding: 9px 12px; border-radius: 8px; font-size: 14px; color: var(--el-text-color-regular); text-decoration: none; cursor: pointer; }
.nav-item:hover { background: rgba(0, 0, 0, 0.04); }
.nav-item.active { background: #fff; color: var(--el-text-color-primary); font-weight: 500; box-shadow: 0 1px 2px rgba(15, 23, 42, 0.06); }
.nav-section { font-size: 12px; color: var(--el-text-color-secondary); padding: 18px 12px 6px; }
.side-card { margin-top: auto; background: #fff; border-radius: 12px; padding: 12px 12px 4px; box-shadow: 0 1px 2px rgba(15, 23, 42, 0.06); }
.side-card-head { display: flex; align-items: center; justify-content: space-between; font-size: 13px; font-weight: 500; }
.side-card-head span { display: inline-flex; align-items: center; gap: 6px; }
.side-card-head b { font-size: 16px; color: var(--in-service); }
.side-card-sub { font-size: 11px; color: var(--el-text-color-secondary); margin: 2px 0; }
.system { display: flex; align-items: center; gap: 10px; padding: 14px 8px 0; margin-top: 12px; border-top: 1px solid var(--el-border-color-lighter); }
.system-title { font-size: 13px; font-weight: 500; }
.system-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.pulse { width: 10px; height: 10px; border-radius: 50%; flex: none; background: var(--el-color-info); }
.pulse.success { background: var(--el-color-success); box-shadow: 0 0 0 4px var(--el-color-success-light-8); }
.pulse.warning { background: var(--el-color-warning); }
.pulse.danger { background: var(--el-color-danger); }

/* ---------- 主区域 ---------- */
.main { flex: 1; min-width: 0; margin: 12px 12px 12px 0; background: #fff; border-radius: 16px; border: 1px solid #ebebe8; display: flex; flex-direction: column; padding: 18px 24px 20px; }
.header { display: flex; align-items: center; justify-content: space-between; }
.title { display: flex; align-items: center; gap: 12px; }
.title-icon { width: 42px; height: 42px; border-radius: 10px; border: 1px solid var(--el-border-color-light); display: grid; place-items: center; color: var(--el-text-color-primary); }
.title h1 { margin: 0; font-size: 20px; font-weight: 600; }
.title p { margin: 2px 0 0; font-size: 13px; color: var(--el-text-color-secondary); }
.header-right { display: flex; align-items: center; gap: 12px; }
.live-dot { width: 7px; height: 7px; border-radius: 50%; display: inline-block; margin-right: 6px; background: currentColor; vertical-align: middle; }
.live-dot.success { animation: blink 1.6s ease-in-out infinite; }
@keyframes blink { 50% { opacity: 0.3; } }

.kpis { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; margin-top: 18px; }
.kpi { position: relative; display: flex; align-items: center; gap: 14px; padding: 14px 16px; border: 1px solid var(--el-border-color-lighter); border-radius: 12px; background: #fff; }
.kpi-icon { width: 44px; height: 44px; border-radius: 12px; display: grid; place-items: center; flex: none; }
.kpi-label { font-size: 13px; color: var(--el-text-color-secondary); }
.kpi-value { font-size: 24px; font-weight: 600; line-height: 1.3; font-variant-numeric: tabular-nums; }
.kpi-value small { font-size: 13px; font-weight: 400; color: var(--el-text-color-secondary); margin-left: 3px; }
.kpi-sub { font-size: 12px; color: var(--el-text-color-placeholder); }
.kpi-delta { position: absolute; top: 14px; right: 14px; display: flex; align-items: center; gap: 2px; font-size: 12px; font-weight: 500; font-variant-numeric: tabular-nums; }
.kpi-delta span { color: var(--el-text-color-placeholder); font-weight: 400; margin-left: 4px; }
.kpi-delta.up { color: var(--el-color-success); }
.kpi-delta.down { color: var(--el-color-danger); }
.kpi-delta.neutral { color: var(--el-text-color-regular); }
.toolbar { display: flex; align-items: flex-end; justify-content: space-between; margin-top: 16px; border-bottom: 1px solid var(--el-border-color-lighter); }
.tabs { display: flex; gap: 24px; }
.tabs button { border: 0; background: none; padding: 8px 2px 12px; font-size: 15px; color: var(--el-text-color-secondary); cursor: pointer; border-bottom: 2px solid transparent; margin-bottom: -1px; }
.tabs button.on { color: var(--el-text-color-primary); font-weight: 500; border-bottom-color: var(--el-color-primary); }
.count { font-size: 12px; background: var(--el-fill-color); border-radius: 10px; padding: 1px 7px; margin-left: 4px; color: var(--el-text-color-secondary); }
.filters { display: flex; gap: 10px; padding-bottom: 10px; }

.content { flex: 1; min-height: 0; display: flex; gap: 20px; margin-top: 16px; }

/* ---------- 列表 ---------- */
.list { width: 400px; flex: none; display: flex; flex-direction: column; min-height: 0; position: relative; }
.list-title { font-size: 16px; font-weight: 500; padding: 0 4px 8px; }
.list-title span { font-size: 13px; color: var(--el-text-color-secondary); font-weight: 400; margin-left: 6px; }
.rows { flex: 1; min-height: 0; }
.row { height: 100%; display: flex; align-items: center; gap: 12px; padding: 0 10px; border-bottom: 1px solid var(--el-border-color-extra-light); cursor: pointer; border-radius: 8px; }
.row:hover { background: var(--el-fill-color-light); }
.row.active { background: var(--el-color-primary-light-9); }
.avatar { width: 38px; height: 38px; border-radius: 50%; display: grid; place-items: center; flex: none; }
.row-body { flex: 1; min-width: 0; }
.row-line1 { display: flex; align-items: center; gap: 10px; font-size: 14px; }
.status { display: inline-flex; align-items: center; gap: 5px; font-size: 12px; font-weight: 500; }
.status .dot { width: 7px; height: 7px; }
.row-line2 { display: flex; align-items: center; gap: 4px; margin-top: 4px; font-size: 12px; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }
.row-meta { font-size: 12px; color: var(--el-text-color-regular); white-space: nowrap; }
.empty { position: absolute; inset: 40px 0 auto; }

/* ---------- 地图 ---------- */
.map-card { flex: 1; min-width: 0; position: relative; border-radius: 14px; overflow: hidden; border: 1px solid var(--el-border-color-lighter); background: #f1f5f9; }
.notice { position: absolute; bottom: 12px; left: 12px; width: auto; max-width: 70%; z-index: 5; }
.legend { position: absolute; right: 12px; bottom: 12px; z-index: 5; background: rgba(255, 255, 255, 0.96); border-radius: 10px; padding: 6px 12px; box-shadow: 0 2px 10px rgba(15, 23, 42, 0.12); display: flex; flex-direction: column; min-width: 168px; }
.legend .el-checkbox { margin-right: 0; height: 26px; }
.legend :deep(.el-checkbox__label) { display: flex; align-items: center; gap: 6px; width: 130px; color: var(--el-text-color-primary); }
.legend b { margin-left: auto; font-weight: 500; font-variant-numeric: tabular-nums; }
.lg-label { font-size: 13px; }
.line { width: 14px; height: 0; border-top: 2px dashed var(--pickup); display: inline-block; }
</style>
