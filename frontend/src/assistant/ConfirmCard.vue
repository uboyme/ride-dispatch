<script setup>
import { computed } from 'vue'

const props = defineProps({ card: Object, active: Boolean, now: Number, busy: Boolean })
const emit = defineEmits(['confirm', 'refresh'])

const fee = computed(() => String(Number(props.card.fee)))
const expired = computed(() => new Date(props.card.expiresAt).getTime() <= props.now)
</script>

<template>
  <div class="card" :class="{ old: !active }">
    <ul>
      <li class="from">{{ card.from.name }}</li>
      <li class="to">{{ card.to.name }}</li>
    </ul>
    <p class="fee"><b>{{ fee }}</b> 元</p>
    <template v-if="active">
      <button v-if="!expired" type="button" class="go" :disabled="busy" @click="emit('confirm')">{{ busy ? '正在下单' : '确认叫车' }}</button>
      <button v-else type="button" class="go" :disabled="busy" @click="emit('refresh')">报价过期了，重新报价</button>
    </template>
  </div>
</template>

<style scoped>
.card { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 26px; padding: 14px 18px; border-radius: 18px; background: #e8f0fa; }
.old { opacity: 0.6; }
p, ul { margin: 0; padding: 0; }
ul { flex: 1 1 200px; min-width: 0; list-style: none; display: flex; flex-direction: column; gap: 2px; font-weight: 600; }
li { display: flex; align-items: center; gap: 10px; overflow-wrap: anywhere; }
li::before { content: ''; flex: none; width: 11px; height: 11px; border-radius: 50%; background: #ff5a36; }
li.from::before { background: #1d2b4f; }
.go { flex: 0 1 auto; }
@media (max-width: 760px) { .go { flex: 1 1 100%; } }
.fee { white-space: nowrap; }
.fee b { font-size: 34px; line-height: 1; font-weight: 700; font-variant-numeric: tabular-nums; }
</style>
