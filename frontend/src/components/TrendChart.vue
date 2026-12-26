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
    grid: { left: 2, right: 34, top: 8, bottom: 6 },
    tooltip: {
      trigger: 'axis',
      backgroundColor: '#fff',
      borderColor: '#d3dfee',
      textStyle: { color: '#1d2b4f', fontSize: 12 },
      valueFormatter: (v) => `${v}%`,
    },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { show: false },          // 标题已经写了"最近 2 分钟"，具体时刻鼠标移上去看
      data: [],
    },
    yAxis: {
      type: 'value',
      position: 'right',
      min: 0,
      max: 100,
      interval: 50,
      axisLabel: { color: '#51618a', fontSize: 12, formatter: '{value}' },
      splitLine: { lineStyle: { color: '#cbd9ea' } },
    },
    series: [{
      name: '忙碌比例',
      type: 'line',
      showSymbol: false,
      smooth: true,
      lineStyle: { width: 2.5, color: '#ff5a36' },
      itemStyle: { color: '#ff5a36' },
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
.chart { width: 100%; height: 92px; }
</style>
