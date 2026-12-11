<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createAmapRenderer } from '../renderers/amapRenderer.js'
import { createCanvasRenderer } from '../renderers/canvasRenderer.js'

const props = defineProps({ snapshot: Object })
const emit = defineEmits(['mode'])

// 模拟器的司机都在天安门附近（DriverSimulator.CENTER_LNG / CENTER_LAT）
const CENTER = [116.400, 39.910]
const el = ref(null)
let renderer = null

onMounted(async () => {
  const key = import.meta.env.VITE_AMAP_KEY
  const securityCode = import.meta.env.VITE_AMAP_SECURITY_CODE
  if (key) {
    try {
      renderer = await createAmapRenderer(el.value, { key, securityCode, center: CENTER })
      emit('mode', 'amap')
    } catch (e) {
      console.warn('高德地图加载失败，改用 Canvas 显示', e)
      el.value.innerHTML = ''
    }
  }
  if (!renderer) {
    renderer = createCanvasRenderer(el.value, { center: CENTER })
    emit('mode', key ? 'canvas-fallback' : 'canvas')
  }
  if (props.snapshot) renderer.render(props.snapshot)
})

watch(() => props.snapshot, (s) => { if (s && renderer) renderer.render(s) })

onBeforeUnmount(() => renderer?.destroy())
</script>

<template>
  <div ref="el" class="map"></div>
</template>

<style scoped>
.map { position: absolute; inset: 0; }
</style>
