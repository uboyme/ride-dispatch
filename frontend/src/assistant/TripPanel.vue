<script setup>
import { computed, ref } from 'vue'

const props = defineProps({ trip: Object, track: Object, stage: String, farthest: Number })
const emit = defineEmits(['cancel', 'again'])

const km = (m) => (m < 1000 ? `${Math.round(m / 10) * 10} 米` : `${(m / 1000).toFixed(1)} 公里`)
const yuan = (v) => String(Number(v))

// 标题、大字、小字
const words = computed(() => {
  const { trip, track, stage } = props
  const where = track?.status === trip.status ? track : null       // 刚换阶段时，手里的位置还是上一段的
  const eta = where?.etaMinutes != null ? `${where.etaMinutes} 分钟` : null
  const far = where?.distanceMeters
  const lost = where && where.lng == null ? '司机的位置暂时没有更新' : ''
  switch (stage) {
    case 'finding': return ['正在找司机', '请稍等', '有司机接单会马上告诉你']
    case 'coming': return ['司机正在赶来', eta ?? '在路上了', lost || (far != null ? `离你约 ${km(far)}` : '')]
    case 'arrived': return ['司机到了', '请上车', `在${trip.startAddress}等你`]
    case 'riding': return [`正在去${trip.endAddress}`, eta ?? '出发了', lost || (far != null ? `还有约 ${km(far)}` : '')]
    default: return ['行程结束', '到了', trip.fee != null ? `${yuan(trip.fee)} 元，祝你一切顺利` : '祝你一切顺利']
  }
})

const progress = computed(() => {
  if (props.stage === 'finding') return 0
  if (props.stage === 'arrived' || props.stage === 'done') return 1
  const left = props.track?.distanceMeters
  return left != null && props.farthest ? Math.max(0, 1 - left / props.farthest) : 0
})
const moving = computed(() => props.stage === 'coming' || props.stage === 'riding')

// 取消：先把现在要不要钱说清楚，再点一次才真的取消
const asking = ref(false)
const busy = ref(false)
const problem = ref('')
const feeText = computed(() => (Number(props.trip.cancelFee) > 0
  ? `现在取消要收 ${yuan(props.trip.cancelFee)} 元，确定取消吗？` : '现在取消不收费，确定取消吗？'))
function ask() {
  problem.value = ''
  asking.value = true
  emit('cancel', { check: true })
}
function doCancel() {
  busy.value = true
  problem.value = ''
  emit('cancel', { fee: props.trip.cancelFee, done: (error) => { busy.value = false; if (error) problem.value = error; else asking.value = false } })
}
</script>

<template>
  <section class="trip">
    <div aria-live="polite">
      <h2>{{ words[0] }}</h2>
      <p class="big">{{ words[1] }}</p>
    </div>
    <p class="small">{{ words[2] }}</p>
    <div class="bar" :class="{ waiting: stage === 'finding' }"><i :style="{ transform: `scaleX(${progress})` }"></i></div>
    <p v-if="moving" class="note">演示里车开得比真实快，几分钟的路几十秒就到</p>

    <div v-if="trip.carPlate || trip.canCancel" class="car">
      <div v-if="trip.carPlate">
        <p class="plate">{{ trip.carPlate }}</p>
        <p class="desc">{{ trip.carDesc ? `${trip.carDesc}，快车` : '快车' }}</p>
      </div>
      <p v-else class="desc">{{ trip.startAddress }}到{{ trip.endAddress }}</p>
      <button v-if="trip.canCancel && !asking" type="button" class="quiet" @click="ask">取消订单</button>
    </div>
    <div v-if="asking && trip.canCancel" class="ask" role="alertdialog" aria-label="取消订单">
      <p>{{ problem || feeText }}</p>
      <div>
        <button type="button" class="danger" :disabled="busy" @click="doCancel">{{ busy ? '正在取消' : '取消订单' }}</button>
        <button type="button" class="quiet" @click="asking = false">先不取消</button>
      </div>
    </div>
    <button v-if="stage === 'done'" type="button" class="main" @click="emit('again')">再叫一辆</button>
  </section>
</template>

<style scoped>
.trip { padding: 2px 24px 18px; border-bottom: 1px solid #e3e7e4; }
h2, p { margin: 0; }
h2 { font-size: 16px; font-weight: 600; color: #1a6b52; }
.big { font-size: 42px; line-height: 1.2; font-weight: 650; font-variant-numeric: tabular-nums; margin-top: 2px; }
.small { margin-top: 2px; color: #5a6661; font-variant-numeric: tabular-nums; min-height: 1.6em; }
.bar { margin-top: 12px; height: 6px; border-radius: 3px; background: #e6eae7; overflow: hidden; }
.bar i { display: block; height: 100%; background: #1d7f60; transform-origin: left; transition: transform 3s linear; }
.bar.waiting i { width: 30%; transform: none !important; border-radius: 3px; animation: seek 1.8s ease-in-out infinite alternate; }
@keyframes seek { to { translate: 233% 0; } }
.note { margin-top: 8px; font-size: 13px; color: #66716c; }
.car { margin-top: 16px; display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.plate { font-size: 22px; line-height: 1.35; font-weight: 650; }
.desc { font-size: 14px; color: #5a6661; }
.ask { margin-top: 14px; padding: 14px 16px; background: #f0f2f0; border-radius: 12px; }
.ask div { display: flex; gap: 10px; margin-top: 12px; }
.main { margin-top: 18px; width: 100%; }
@media (prefers-reduced-motion: reduce) { .bar i { transition: none; } .bar.waiting i { animation: none; } }
@media (max-width: 760px) {
  .trip { padding: 0 18px 14px; }
  .big { font-size: 34px; }
  .car { margin-top: 12px; }
}
</style>
