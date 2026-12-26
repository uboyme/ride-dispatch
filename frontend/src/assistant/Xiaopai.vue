<script setup>
import { FACES } from './xiaopai.js'
// 小派本人。mood：smile 平时｜look 在找、在查｜happy 有好消息
defineProps({ mood: { type: String, default: 'smile' } })
</script>

<template>
  <svg class="xiaopai" viewBox="0 0 414 470" role="img" aria-label="叫车助手小派">
    <g v-for="(face, key) in FACES" v-show="key === mood" :key="key" v-html="face"></g>
  </svg>
</template>

<style scoped>
.xiaopai { display: block; transform-origin: 50% 100%; animation: breathe 4.6s ease-in-out infinite; }
@keyframes breathe { 50% { transform: scaleY(1.012); } }
@media (prefers-reduced-motion: reduce) { .xiaopai { animation: none; } }
</style>
