<script setup>
import { reactive, ref } from 'vue'

// 不经过助手，直接选起点终点下单。助手不可用（名额用完、模型故障、被关闭）时也能叫到车
const props = defineProps({ searchPlace: Function, reason: String, busy: Boolean, problem: String })
const emit = defineEmits(['order', 'back'])

const fields = [{ key: 'from', label: '从哪里出发' }, { key: 'to', label: '要去哪里' }]
const words = reactive({ from: '', to: '' })
const picked = reactive({ from: null, to: null })
const tips = ref([])
const open = ref('')
let timer = null, turn = 0

function onInput(key) {
  picked[key] = null           // 改了字，之前选的就不算了
  open.value = key
  clearTimeout(timer)
  const q = words[key].trim()
  if (!q || !props.searchPlace) { tips.value = []; return }
  const mine = ++turn
  timer = setTimeout(async () => {        // 停下来 0.3 秒再查，不是每个字都查一次
    const list = await props.searchPlace(q).catch(() => [])
    if (mine === turn) tips.value = list
  }, 300)
}
function pick(key, place) {
  picked[key] = place
  words[key] = place.name
  tips.value = []
  open.value = ''
}
</script>

<template>
  <form class="form" @submit.prevent="emit('order', { ...picked })">
    <p v-if="reason" class="reason">{{ reason }}</p>
    <p v-if="!searchPlace" class="reason">地图没有加载出来，暂时查不了地点，请刷新页面再试。</p>
    <div v-for="f in fields" :key="f.key" class="field">
      <label :for="`place-${f.key}`">{{ f.label }}</label>
      <input :id="`place-${f.key}`" v-model="words[f.key]" autocomplete="off" :disabled="!searchPlace"
             placeholder="输入地名，从下面选一个" @input="onInput(f.key)" />
      <ul v-if="open === f.key && tips.length">
        <li v-for="t in tips" :key="t.name + t.lng"><button type="button" @click="pick(f.key, t)">
          <b>{{ t.name }}</b><span>{{ t.district }}</span></button></li>
      </ul>
    </div>
    <p v-if="problem" class="problem" role="alert">{{ problem }}</p>
    <button type="submit" class="main" :disabled="busy || !picked.from || !picked.to">{{ busy ? '正在下单' : '叫车' }}</button>
    <button v-if="!reason" type="button" class="quiet" @click="emit('back')">和助手说</button>
  </form>
</template>

<style scoped>
.form { flex: 1; min-height: 0; overflow-y: auto; padding: 6px 24px 24px; display: flex; flex-direction: column; gap: 16px; }
.reason { margin: 0; padding: 12px 14px; background: #f0f2f0; border-radius: 12px; }
.field label { display: block; margin-bottom: 6px; font-weight: 600; }
.field input { width: 100%; }
ul { list-style: none; margin: 6px 0 0; padding: 0; border: 1px solid #e3e7e4; border-radius: 10px; overflow: hidden; }
li + li { border-top: 1px solid #eef0ee; }
li button { width: 100%; padding: 10px 14px; border: 0; background: #fff; text-align: left; display: flex; flex-direction: column; }
li button:hover, li button:focus-visible { background: #f0f2f0; }
li b { font-weight: 600; }
li span { font-size: 13px; color: #66716c; }
.problem { margin: 0; color: #b23c17; }
</style>
