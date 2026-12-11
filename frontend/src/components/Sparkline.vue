<script setup>
import { computed } from 'vue'

// 小折线图：最近一段时间的忙碌比例（0～1）
const props = defineProps({ values: Array, width: { type: Number, default: 220 }, height: { type: Number, default: 44 } })

const points = computed(() => {
  const v = props.values
  if (v.length < 2) return ''
  const step = props.width / (v.length - 1)
  return v.map((y, i) => `${(i * step).toFixed(1)},${(props.height - y * props.height).toFixed(1)}`).join(' ')
})
</script>

<template>
  <svg :width="width" :height="height" :viewBox="`0 0 ${width} ${height}`" class="spark">
    <line x1="0" :y1="height / 2" :x2="width" :y2="height / 2" class="mid" />
    <polyline :points="points" fill="none" stroke="var(--in-service)" stroke-width="2" stroke-linejoin="round" />
  </svg>
</template>

<style scoped>
.spark { display: block; }
.mid { stroke: rgba(148, 163, 184, 0.25); stroke-dasharray: 3 3; }
</style>
