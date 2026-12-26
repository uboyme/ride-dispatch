<script setup>
import { computed, ref } from 'vue'

// 看它怎么办的：这一轮分几步、每步用了多久。时间是在浏览器里量的，包含网络
const props = defineProps({ steps: Array, ms: Number })
const open = ref(false)
const sec = (ms) => `${(ms / 1000).toFixed(1)} 秒`
const rows = computed(() => props.steps.map((s, i) => {
  const end = props.steps[i + 1]?.at ?? props.ms
  return { text: s.text.replace(/^正在/, ''), ms: Math.max(0, end - s.at), left: s.at / props.ms, width: (end - s.at) / props.ms }
}))
</script>

<template>
  <div class="how">
    <button type="button" :aria-expanded="open" @click="open = !open">{{ open ? '收起' : `看它怎么办的，用了 ${sec(ms)}` }}</button>
    <ol v-if="open">
      <li v-for="(r, i) in rows" :key="i">
        <span>{{ r.text }}</span><span class="t">{{ sec(r.ms) }}</span>
        <i><b :style="{ left: `${r.left * 100}%`, width: `${Math.max(r.width * 100, 1.5)}%` }"></b></i>
      </li>
    </ol>
  </div>
</template>

<style scoped>
button { border: 0; background: none; padding: 6px 0; font-size: 13px; color: #1a6b52; }
button:hover { text-decoration: underline; }
ol { list-style: none; margin: 4px 0 0; padding: 12px 14px; background: #f0f2f0; border-radius: 12px; display: flex; flex-direction: column; gap: 10px; font-size: 14px; }
li { display: grid; grid-template-columns: 1fr auto; gap: 4px 12px; }
.t { color: #5a6661; font-variant-numeric: tabular-nums; }
i { grid-column: 1 / -1; position: relative; height: 4px; border-radius: 2px; background: #dfe4e0; }
b { position: absolute; inset-block: 0; border-radius: 2px; background: #1d7f60; }
</style>
