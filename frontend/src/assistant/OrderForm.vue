<script setup>
import { reactive, ref } from 'vue'

// 不经过对话，直接选起点终点下单。模型不可用（名额用完、故障、被关闭）时也能叫到车
const props = defineProps({ searchPlace: Function, canTalk: Boolean, busy: Boolean })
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
  const mine = ++turn
  if (!q || !props.searchPlace) { tips.value = []; return }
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
    <p v-if="!searchPlace" class="wide">地图没有加载出来，暂时查不了地点，请刷新页面再试。</p>
    <div v-for="f in fields" :key="f.key" class="field">
      <!-- 建议列表往上弹：输入框在屏幕最下面 -->
      <ul v-if="open === f.key && tips.length">
        <li v-for="t in tips" :key="t.name + t.lng"><button type="button" @click="pick(f.key, t)">
          <b>{{ t.name }}</b><span>{{ t.district }}</span></button></li>
      </ul>
      <label :for="`place-${f.key}`">{{ f.label }}</label>
      <input :id="`place-${f.key}`" v-model="words[f.key]" autocomplete="off" :disabled="!searchPlace"
             placeholder="输入地名，选一个" @input="onInput(f.key)" />
    </div>
    <button type="submit" class="go" :disabled="busy || !picked.from || !picked.to">{{ busy ? '正在下单' : '叫车' }}</button>
    <button v-if="canTalk" type="button" class="chip" @click="emit('back')">还是用说的</button>
  </form>
</template>

<style scoped>
.form { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 12px; }
.wide { flex-basis: 100%; margin: 0; color: #b23c17; }
.field { position: relative; flex: 1 1 200px; }
label { display: block; margin: 0 0 5px 4px; font-size: 14px; color: #51618a; }
input { width: 100%; }
ul { position: absolute; z-index: 2; left: 0; right: 0; bottom: 100%; max-height: 260px; overflow-y: auto; list-style: none; margin: 0 0 4px; padding: 6px; background: #fff; border-radius: 16px; box-shadow: 0 10px 34px #1d2b4f3d; }
/* 手机上气泡自己会滚动，往上弹的列表会被切掉，改成直接排在里面 */
@media (max-width: 760px) { ul { position: static; max-height: 210px; margin-bottom: 10px; box-shadow: none; background: #f4f8fd; } }
li button { width: 100%; padding: 9px 12px; border: 0; border-radius: 10px; background: none; color: inherit; text-align: left; display: flex; flex-direction: column; }
li button:hover, li button:focus-visible { background: #e8f0fa; }
li b { font-weight: 600; }
li span { font-size: 13px; color: #51618a; }
</style>
