<script setup>
import { computed } from 'vue'

const props = defineProps({ card: Object, active: Boolean, now: Number, busy: Boolean })
const emit = defineEmits(['confirm', 'refresh'])

const fee = computed(() => String(Number(props.card.fee)))
const left = computed(() => new Date(props.card.expiresAt).getTime() - props.now)
const expired = computed(() => left.value <= 0)

const supply = computed(() => {
  const { nearbyCount: n, nearestMeters: m } = props.card
  if (!n) return '附近暂时没有空闲司机'
  const far = m < 1000 ? `${m} 米` : `${(m / 1000).toFixed(1)} 公里`
  return `附近 ${n} 位${n >= 10 ? '以上' : ''}空闲司机，最近约 ${far}`
})
</script>

<template>
  <div class="card" :class="{ old: !active }">
    <div class="row">
      <ul>
        <li class="from">{{ card.from.name }}</li>
        <li class="to">{{ card.to.name }}</li>
      </ul>
      <p class="fee"><b>{{ fee }}</b> 元</p>
    </div>
    <p class="detail">快车，{{ card.km.toFixed(1) }} 公里。{{ supply }}</p>
    <template v-if="active">
      <button v-if="!expired" type="button" class="main" :disabled="busy" @click="emit('confirm')">{{ busy ? '正在下单' : '确认叫车' }}</button>
      <template v-else>
        <p class="detail">报价已经过了 5 分钟，司机数量可能变了。</p>
        <button type="button" class="main" :disabled="busy" @click="emit('refresh')">重新报价</button>
      </template>
    </template>
  </div>
</template>

<style scoped>
.card { display: flex; flex-direction: column; gap: 12px; }
.old { opacity: 0.55; }
p, ul { margin: 0; padding: 0; }
.row { display: flex; align-items: flex-end; justify-content: space-between; gap: 16px; }
ul { list-style: none; display: flex; flex-direction: column; gap: 6px; min-width: 0; font-size: 17px; font-weight: 600; }
li { display: flex; align-items: baseline; gap: 10px; overflow-wrap: anywhere; }
li::before { content: ''; flex: none; width: 12px; height: 12px; border-radius: 50%; background: #d85a30; }
li.from::before { background: none; border: 3.5px solid #1f2a26; }
.fee { white-space: nowrap; font-size: 16px; }
.fee b { font-size: 40px; line-height: 1; font-weight: 650; font-variant-numeric: tabular-nums; }
.detail { font-size: 14px; color: #5a6661; }
.main { width: 100%; }
</style>
