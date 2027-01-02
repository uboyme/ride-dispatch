<script setup>
import { ref } from 'vue'

// 回答依据的规则原文。话是模型说的，原文是代码按编号取的，乘客可以自己对一遍
defineProps({ sources: Array })
const open = ref(false)
</script>

<template>
  <div class="sources">
    <button type="button" :aria-expanded="open" @click="open = !open">
      {{ open ? '收起原文' : `依据：${sources.map((s) => s.title.replace(/（.*）$/, '')).join('、')}` }}
    </button>
    <!-- 评测里法规题还有说窄、说过头的，所以一直显示，不用点开才看到 -->
    <p v-if="sources.some((s) => s.source !== '平台规则')" class="note">法规部分是小派的概括，以原文为准，不是法律意见。</p>
    <ol v-if="open">
      <li v-for="s in sources" :key="s.title">
        <b>{{ s.title }}</b>
        <p>{{ s.text }}</p>
        <small>{{ s.source }}</small>
      </li>
    </ol>
  </div>
</template>

<style scoped>
button { max-width: 100%; border: 0; background: none; padding: 4px 0; font-size: 14px; color: #1450b8; text-align: left; }
button:hover { text-decoration: underline; }
ol { list-style: none; margin: 4px 0 0; padding: 14px 16px; max-height: min(34dvh, 320px); overflow-y: auto; overscroll-behavior: contain; background: #e8f0fa; border-radius: 14px; display: flex; flex-direction: column; gap: 16px; font-size: 15px; line-height: 1.65; }
b { font-weight: 650; }
p { margin: 2px 0; white-space: pre-line; overflow-wrap: anywhere; }
p.note { font-size: 13px; line-height: 1.5; color: #51618a; }
small { font-size: 13px; color: #51618a; }
</style>
