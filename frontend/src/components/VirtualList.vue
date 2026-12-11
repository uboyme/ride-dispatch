<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

// 虚拟列表：2000 个司机如果全部渲染成 DOM，每 2 秒刷新一次会很卡。
// 只渲染可视区域内的十几行，其余用一个撑高度的空 div 占位，滚动时再换成对应的行。
const props = defineProps({
  items: { type: Array, required: true },
  itemHeight: { type: Number, required: true },
  itemKey: { type: Function, default: (item) => item.id },
})

const box = ref(null)
const scrollTop = ref(0)
const viewHeight = ref(600)
const BUFFER = 4   // 可视区上下多渲染几行，滚动时不露白

const start = computed(() => Math.max(0, Math.floor(scrollTop.value / props.itemHeight) - BUFFER))
const end = computed(() => Math.min(props.items.length, Math.ceil((scrollTop.value + viewHeight.value) / props.itemHeight) + BUFFER))
const visible = computed(() => props.items.slice(start.value, end.value))

let observer = null
onMounted(() => {
  observer = new ResizeObserver(() => (viewHeight.value = box.value.clientHeight))
  observer.observe(box.value)
})
onBeforeUnmount(() => observer?.disconnect())

// 滚动到第 index 行（地图上点了某个司机时，列表跟着定位过去）
function scrollToIndex(index) {
  if (index < 0 || !box.value) return
  const top = index * props.itemHeight
  const bottom = top + props.itemHeight
  if (top < box.value.scrollTop || bottom > box.value.scrollTop + box.value.clientHeight) {
    box.value.scrollTop = Math.max(0, top - box.value.clientHeight / 2 + props.itemHeight / 2)
  }
}
defineExpose({ scrollToIndex })
</script>

<template>
  <div ref="box" class="vl" @scroll="scrollTop = $event.target.scrollTop">
    <div :style="{ height: items.length * itemHeight + 'px', position: 'relative' }">
      <div v-for="(item, i) in visible" :key="itemKey(item)" class="vl-row"
           :style="{ top: (start + i) * itemHeight + 'px', height: itemHeight + 'px' }">
        <slot :item="item" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.vl { height: 100%; overflow-y: auto; }
.vl-row { position: absolute; left: 0; right: 0; }
</style>
