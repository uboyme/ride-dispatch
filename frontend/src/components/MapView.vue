<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createCanvasRenderer } from '../renderers/canvasRenderer.js'

const props = defineProps({
  snapshot: Object,
  layers: Object,     // 图层开关
  theme: String,      // day / night
})
const emit = defineEmits(['mode'])      // 用的是高德还是备用画布

// 模拟器的司机都在天安门附近（DriverSimulator.CENTER_LNG / CENTER_LAT）
const CENTER = [116.400, 39.910]
const el = ref(null)
let renderer = null, gone = false

const draw = () => { if (renderer && props.snapshot) renderer.render(props.snapshot, props.layers) }

onMounted(async () => {
  const key = import.meta.env.VITE_AMAP_KEY
  let made = null
  if (key) {
    try {
      const { createAmapRenderer } = await import('../renderers/amapRenderer.js')
      made = await createAmapRenderer(el.value, { key, securityCode: import.meta.env.VITE_AMAP_SECURITY_CODE, center: CENTER, theme: props.theme })
      emit('mode', 'amap')
    } catch (e) {
      console.warn('高德地图加载失败，改用简易画布', e)
      el.value?.replaceChildren()
    }
  }
  if (gone) { made?.destroy(); return }
  if (!made) {
    made = createCanvasRenderer(el.value, { center: CENTER, theme: props.theme })
    emit('mode', key ? 'canvas-fallback' : 'canvas')
  }
  renderer = made
  renderer.setTheme(props.theme)      // 加载期间可能切过主题
  draw()
})
onBeforeUnmount(() => { gone = true; renderer?.destroy() })

watch(() => props.snapshot, draw)
watch(() => props.layers, draw, { deep: true })
watch(() => props.theme, (t) => renderer?.setTheme(t))
</script>

<template>
  <div ref="el" class="map"></div>
</template>

<style scoped>
.map { position: absolute; inset: 0; }
</style>
