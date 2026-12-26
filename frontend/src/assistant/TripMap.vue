<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createPlainMap } from './map/plain.js'
import { createScene } from './map/scene.js'

const props = defineProps({
  stage: String,      // 见 scene.js
  places: Object,     // { from: {name, pos}, to: {name, pos} }，还没定行程时为空
  route: Object,      // 后端给的路线
  track: Object,      // 车的最近位置
  dots: Array,        // 附近的空闲车
  tag: Object,        // 车上方的牌子：{ plate, text }
  theme: String,      // day / night
  padding: Function,  // 气泡挡住了哪些地方
})
const emit = defineEmits(['ready'])
const CENTER = [116.435, 39.915]
const HOME = [[116.395, 39.885], [116.475, 39.945]]
const el = ref(null)
let scene = null, renderer = null, gone = false

onMounted(async () => {
  const key = import.meta.env.VITE_AMAP_KEY
  if (key) {
    try {
      const { createAmap } = await import('./map/amap.js')
      renderer = await createAmap(el.value, { key, securityCode: import.meta.env.VITE_AMAP_SECURITY_CODE, center: CENTER, theme: props.theme })
    } catch (e) {
      console.warn('高德地图加载失败，改用简易地图', e)
      el.value.replaceChildren()
    }
  }
  if (gone) { renderer?.destroy(); return }
  const real = !!renderer
  renderer ??= createPlainMap(el.value, { center: CENTER, theme: props.theme })
  scene = createScene(renderer, {
    padding: props.padding,
    home: HOME,
    reducedMotion: matchMedia('(prefers-reduced-motion: reduce)').matches,
  })
  window.addEventListener('resize', refit)
  sync()
  scene.refit()
  emit('ready', { real, searchPlace: renderer.searchPlace })
})
onBeforeUnmount(() => { gone = true; window.removeEventListener('resize', refit); scene?.destroy() })

function refit() { scene?.refit() }

function sync() {
  scene.setTheme(props.theme)
  scene.setTag(props.tag)
  setPlaces(); setRoute(); scene.setStage(props.stage); setCar(); scene.setDots(props.dots ?? [])
}
function setPlaces() {
  scene.setTrip(props.places)
  if (props.places && props.stage === 'confirm') preview(props.places)
}
function setRoute() {
  if (props.route) scene.setRoute(props.route.leg, props.route.points, props.route.planned)
}
function setCar() {
  if (props.track?.lng != null) scene.moveCar([props.track.lng, props.track.lat])
}
// 还没下单，后端没有这一单的路线，先让高德在浏览器里算一条看看
async function preview(places) {
  scene.setRoute('TRIP', [places.from.pos, places.to.pos], false)
  const path = await renderer.planRoute(places.from.pos, places.to.pos).catch(() => null)
  if (path && !gone && props.places === places && props.stage === 'confirm') scene.setRoute('TRIP', path, true)
}

// 几样东西常常同时变（比如下单成功）。必须先有行程、再进入新阶段，所以放在一起按顺序处理，不能各管各的
watch(() => [props.places, props.route, props.stage, props.track], ([places, route, stage, track], old) => {
  if (!scene) return
  if (places !== old[0]) setPlaces()
  if (route !== old[1]) setRoute()
  if (stage !== old[2]) scene.setStage(stage)
  if (track !== old[3]) setCar()
})
watch(() => props.tag, (t) => scene?.setTag(t))
watch(() => props.theme, (t) => scene?.setTheme(t))
watch(() => props.dots, (d) => scene?.setDots(d ?? []))
defineExpose({ refit })
</script>

<template>
  <div ref="el" class="trip-map"></div>
</template>

<style scoped>
.trip-map { position: absolute; inset: 0; background: #dfe6ee; }
.trip-map[data-theme='night'] { background: #10183a; }
</style>
