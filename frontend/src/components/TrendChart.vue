<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
// ECharts 按需引入：只引入折线图和用到的组件，不整包引入
import * as echarts from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([LineChart, GridComponent, TooltipComponent, CanvasRenderer])

// points：[{ t: 毫秒时间戳, v: 0～100 }]
const props = defineProps({ points: Array })
const el = ref(null)
let chart = null
let observer = null

const fmt = (t) => new Date(t).toLocaleTimeString('zh-CN', { hour12: false })

function update() {
  chart?.setOption({
    xAxis: { data: props.points.map((p) => fmt(p.t)) },
    series: [{ data: props.points.map((p) => p.v) }],
  })
}

onMounted(() => {
  chart = echarts.init(el.value, null, { renderer: 'canvas' })
  chart.setOption({
    animation: false,
    grid: { left: 34, right: 8, top: 10, bottom: 22 },
    tooltip: {
      trigger: 'axis',
      backgroundColor: 'rgba(17, 24, 39, 0.95)',
      borderColor: 'rgba(148, 163, 184, 0.3)',
      textStyle: { color: '#e5e7eb', fontSize: 12 },
      valueFormatter: (v) => `${v}%`,
    },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      axisLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.3)' } },
      axisTick: { show: false },
      axisLabel: { color: '#94a3b8', fontSize: 10, interval: 'auto', hideOverlap: true },
      data: [],
    },
    yAxis: {
      type: 'value',
      min: 0,
      max: 100,
      interval: 50,
      axisLabel: { color: '#94a3b8', fontSize: 10, formatter: '{value}%' },
      splitLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.12)' } },
    },
    series: [{
      name: '忙碌比例',
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { width: 2, color: '#3b82f6' },
      itemStyle: { color: '#3b82f6' },
      areaStyle: { color: 'rgba(59, 130, 246, 0.15)' },
      data: [],
    }],
  })
  update()
  observer = new ResizeObserver(() => chart?.resize())
  observer.observe(el.value)
})

onBeforeUnmount(() => { observer?.disconnect(); chart?.dispose() })

watch(() => props.points, update)
</script>

<template>
  <div ref="el" class="chart"></div>
</template>

<style scoped>
.chart { width: 100%; height: 110px; }
</style>
