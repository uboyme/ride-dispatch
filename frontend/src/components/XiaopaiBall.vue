<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import Xiaopai from '../shared/Xiaopai.vue'

// 大屏右下角的小派：点她去叫车。刚打开时打个招呼，几秒后只留头像，鼠标移上去再说
const greeting = ref(false)
let timers = []
onMounted(() => { timers = [setTimeout(() => { greeting.value = true }, 1200), setTimeout(() => { greeting.value = false }, 8000)] })
onBeforeUnmount(() => timers.forEach(clearTimeout))
</script>

<template>
  <a class="ball" :class="{ greeting }" href="/assistant" aria-label="找小派叫车">
    <span class="hey" aria-hidden="true">要叫车吗？点我就行</span>
    <span class="face"><Xiaopai :mood="greeting ? 'happy' : 'smile'" /></span>
  </a>
</template>

<style scoped>
.ball { position: absolute; right: 30px; bottom: 34px; z-index: 4; display: flex; align-items: center; color: #1d2b4f; text-decoration: none; }
.face { width: 108px; height: 108px; border-radius: 50%; border: 5px solid #fff; background: #ffc89a; overflow: hidden; box-shadow: 0 12px 34px #1d2b4f55; transition: transform 0.2s; }
.face :deep(svg) { width: 162px; margin: -14px 0 0 -33px; }
.hey { position: relative; margin-right: 24px; padding: 13px 20px; border-radius: 20px; background: #fff; font-size: 17px; font-weight: 650; white-space: nowrap; box-shadow: 0 12px 34px #1d2b4f3d; opacity: 0; transform: translateX(12px); transition: opacity 0.25s, transform 0.25s; pointer-events: none; }
.hey::after { content: ''; position: absolute; right: -15px; top: 50%; margin-top: -9px; border: 9px solid transparent; border-left: 16px solid #fff; border-right: 0; }
.greeting .hey, .ball:hover .hey, .ball:focus-visible .hey { opacity: 1; transform: none; }
.ball:hover .face { transform: scale(1.05); }
.ball:focus-visible { outline: none; }
.ball:focus-visible .face { outline: 4px solid #1450b8; outline-offset: 2px; }
@media (prefers-reduced-motion: reduce) { .hey, .face { transition: none; } }
@media (max-width: 760px) {
  .ball { right: 14px; bottom: 30px; }
  .face { width: 84px; height: 84px; border-width: 4px; }
  .face :deep(svg) { width: 126px; margin: -11px 0 0 -25px; }
  .hey { margin-right: 18px; padding: 10px 15px; font-size: 15px; }
}
</style>
