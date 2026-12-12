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
      backgroundColor: '#fff',
      borderColor: '#e4e7ed',
      textStyle: { color: '#303133', fontSize: 12 },
      valueFormatter: (v) => `${v}%`,
    },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      axisLine: { lineStyle: { color: '#dcdfe6' } },
      axisTick: { show: false },
      axisLabel: { color: '#909399', fontSize: 10, interval: 'auto', hideOverlap: true },
      data: [],
    },
    yAxis: {
      type: 'value',
      min: 0,
      max: 100,
      interval: 50,
      axisLabel: { color: '#909399', fontSize: 10, formatter: '{value}%' },
      splitLine: { lineStyle: { color: '#ebeef5' } },
    },
    series: [{
      name: '忙碌比例',
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { width: 2, color: '#2563eb' },
      itemStyle: { color: '#2563eb' },
      areaStyle: { color: 'rgba(37, 99, 235, 0.10)' },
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
