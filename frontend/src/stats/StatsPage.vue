<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { fetchAssistantStats } from '../api.js'
import { useTheme } from '../shared/useTheme.js'
import Xiaopai from '../shared/Xiaopai.vue'
import { dayLabel, headline, money, outcomeRows, percent, seconds } from './words.js'

document.title = '小派的成绩单'

const { theme, toggleTheme } = useTheme()
const stats = ref(null)
const error = ref('')
let timer = null

async function load() {
  if (document.hidden) return
  try { stats.value = await fetchAssistantStats(); error.value = '' } catch (e) { error.value = e.message }
}
onMounted(() => { load(); timer = setInterval(load, 60_000) })      // 后端也是每分钟才算一次
onBeforeUnmount(() => clearInterval(timer))

const line = computed(() => {
  if (stats.value) return headline(stats.value)
  return error.value ? { mood: 'look', text: '数字暂时没拿到，我过一分钟再试。' } : { mood: 'look', text: '我数一数……' }
})

const funnel = computed(() => {
  const { sessions, carded, ordered } = stats.value.funnel
  return [
    { label: '找我说过话', n: sessions, pct: sessions ? 100 : 0 },
    { label: '拿到报价', n: carded, pct: percent(carded, sessions) },
    { label: '叫成了车', n: ordered, pct: percent(ordered, sessions) },
  ]
})
const days = computed(() => {
  const most = Math.max(1, ...stats.value.daily.map((d) => d.sessions))
  return stats.value.daily.map((d) => ({ label: dayLabel(d.day), n: d.sessions, h: (d.sessions / most) * 100 }))
})
const outcomes = computed(() => {
  const rows = outcomeRows(stats.value.outcomes)
  const most = Math.max(1, ...rows.map((r) => r.turns))
  return rows.map((r) => ({ ...r, w: (r.turns / most) * 100 }))
})
const total = computed(() => money(stats.value.costYuan))
const each = computed(() => money(stats.value.funnel.sessions ? stats.value.costYuan / stats.value.funnel.sessions : 0))
const updated = computed(() => new Date(stats.value.generatedAt).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' }))

// 离线评测的结果，写死在页面上：评测是上线前在本地跑的，线上数据库里没有这些记录。
// 数字来自 docs/BENCHMARK.md 第十三、十五节，重新评测后要一起改
const EXAM = {
  date: '2026 年 12 月 25、26 日',
  before: { label: '只走固定流程', score: 73, p50: '1.4 秒' },
  after: { label: '现在：提问时自己去查', score: 85, p50: '3.4 秒' },
}
</script>

<template>
  <div class="page" :class="theme">
    <nav>
      <button type="button" @click="toggleTheme">{{ theme === 'night' ? '白天' : '夜景' }}</button>
      <a href="/assistant">去叫车</a>
      <a href="/">派单大屏</a>
    </nav>

    <main>
      <header>
        <Xiaopai class="she" :mood="line.mood" />
        <h1 class="bubble" aria-live="polite">{{ line.text }}</h1>
      </header>

      <div class="sheet">
        <template v-if="stats">
          <section class="wide">
            <h2>来找我的，有多少叫成了车</h2>
            <ol class="funnel">
              <li v-for="f in funnel" :key="f.label" :title="`${f.label}：${f.n} 次，占 ${f.pct}%`">
                <span class="name">{{ f.label }}</span>
                <span class="track"><i :style="{ width: `${f.pct}%` }"></i></span>
                <span class="n"><b>{{ f.n }}</b> 次</span><span class="pct">{{ f.pct }}%</span>
              </li>
            </ol>
            <p class="note">从第一句到下单或放弃，算一次。只来问问题、没打算叫车的也算在里面。</p>
          </section>

          <section>
            <h2>每天多少次</h2>
            <ul class="days">
              <li v-for="d in days" :key="d.label" :title="`${d.label}：${d.n} 次`">
                <span class="v">{{ d.n }}</span><i :style="{ height: `${d.h}%` }"></i><span class="day">{{ d.label }}</span>
              </li>
            </ul>
          </section>

          <section>
            <h2>多久回话</h2>
            <p v-if="!stats.avgMs">还没有数据。</p>
            <template v-else><p class="big"><b>{{ seconds(stats.avgMs) }}</b> 秒</p>
            <p>平均每句。100 次里有 95 次在 {{ seconds(stats.p95Ms) }} 秒以内。点按钮的不算，那种不用动脑子。</p></template>
          </section>

          <section>
            <h2>花了多少钱</h2>
            <p class="big"><b>{{ total.value }}</b> {{ total.unit }}</p>
            <p v-if="stats.costYuan">这是 {{ stats.days }} 天一共付给大模型的钱，平均每次对话 {{ each.value }} {{ each.unit }}。</p>
          </section>

          <section class="wide">
            <h2>每句话最后怎么样了</h2>
            <ul v-if="outcomes.length" class="outcomes">
              <li v-for="o in outcomes" :key="o.label" :title="`${o.label}：${o.turns} 句`">
                <span class="name">{{ o.label }}</span><span class="track"><i :style="{ width: `${o.w}%` }"></i></span><span class="n">{{ o.turns }}</span>
              </li>
            </ul>
            <p v-else class="note">还没有数据。</p>
          </section>
        </template>

        <section class="wide exam">
          <h2>上线前的考试</h2>
          <p>20 道它没见过的问题，每道问 3 遍，要答全才算对。先定好高出 10 分才换，再开考。</p>
          <ul>
            <li v-for="(e, k) in { before: EXAM.before, after: EXAM.after }" :key="k" :class="k">
              <span class="name">{{ e.label }}</span>
              <span class="track"><i :style="{ width: `${e.score}%` }"></i></span>
              <span class="n"><b>{{ e.score }}</b>%</span><span class="pct">一半在 {{ e.p50 }}内回话</span>
            </li>
          </ul>
          <p class="note">答得更全，代价是慢了 2 秒。另外准备了 96 种说法，每种说 3 遍，听懂的比例是 94.8%。题目是我们自己出的，{{ EXAM.date }}在本地测，不是线上数据。</p>
        </section>
      </div>
      <p v-if="stats" class="foot">{{ updated }} 更新，每分钟一次<template v-if="error">。刚才那次没更新成功，这是上一次的数字</template></p>
    </main>
  </div>
</template>

<style scoped>
.page { height: 100dvh; overflow-y: auto; background: #dfe6ee; color: #1d2b4f; font-size: 16px; line-height: 1.6; }
.page.night { background: #10183a; }
p, h1, h2, ul, ol { margin: 0; padding: 0; }
ul, ol { list-style: none; }
nav { position: absolute; right: 24px; top: 20px; z-index: 3; display: flex; gap: 8px; }
nav :is(button, a) { min-height: 42px; display: flex; align-items: center; padding: 0 17px; border: 0; border-radius: 21px; background: #fff; color: #1d2b4f; font: inherit; font-size: 15px; text-decoration: none; cursor: pointer; box-shadow: 0 6px 24px #1d2b4f24; }
nav :is(button, a):focus-visible { outline: 3px solid #1450b8; outline-offset: 2px; }

main { max-width: 1080px; margin: 0 auto; padding: 56px 24px 40px; }
/* 小派从成绩单后面探出来，说第一句话 */
header { display: flex; align-items: flex-end; gap: 38px; padding-left: 34px; }
.she { flex: none; width: 216px; margin-bottom: -46px; }
.bubble { position: relative; margin-bottom: 44px; padding: 20px 28px; border-radius: 26px; background: #fff; font-size: clamp(22px, 2.5vw, 32px); line-height: 1.4; font-weight: 700; font-variant-numeric: tabular-nums; }
.bubble::before { content: ''; position: absolute; left: -25px; bottom: 26px; border: 14px solid transparent; border-right: 26px solid #fff; border-left: 0; }
.sheet { position: relative; display: grid; grid-template-columns: repeat(3, 1fr); gap: 44px 48px; padding: 38px 44px 42px; border-radius: 28px; background: #fff; box-shadow: 0 18px 50px #1d2b4f29; }
.night .sheet { box-shadow: 0 18px 50px #0008; }
.wide { grid-column: 1 / -1; }
h2 { margin-bottom: 14px; font-size: 18px; font-weight: 700; }
section > p { color: #51618a; font-size: 15px; }
.note { margin-top: 12px; font-size: 14px; }
.big { margin-bottom: 6px; color: #1d2b4f; font-size: 18px; }
.big b { font-size: 52px; line-height: 1.1; font-weight: 700; font-variant-numeric: tabular-nums; }

.track { height: 22px; }
.track i { display: block; height: 100%; border-radius: 0 6px 6px 0; background: #ff7a2f; transition: width 0.6s; }
.name { font-size: 15px; }
.n { font-variant-numeric: tabular-nums; white-space: nowrap; }
.pct { font-size: 15px; color: #51618a; font-variant-numeric: tabular-nums; }
.funnel { display: flex; flex-direction: column; gap: 10px; }
.funnel li { display: grid; grid-template-columns: 6em 1fr 5em 3.2em; align-items: center; gap: 14px; }
.funnel .track { height: 40px; }
.funnel .n b { font-size: 26px; font-weight: 700; }
.outcomes { display: grid; grid-template-columns: 1fr 1fr; gap: 8px 48px; }
.outcomes li { display: grid; grid-template-columns: 9.5em 1fr 3em; align-items: center; gap: 12px; }
.outcomes .track { height: 16px; }

.days { display: flex; align-items: flex-end; gap: 8px; height: 170px; }
.days li { flex: 1; height: 100%; display: flex; flex-direction: column; justify-content: flex-end; align-items: center; min-width: 0; }
.days i { width: 100%; max-width: 30px; min-height: 2px; flex-shrink: 1; border-radius: 6px 6px 0 0; background: #ff7a2f; transition: height 0.6s; }
.days .v { font-size: 14px; font-variant-numeric: tabular-nums; }
.days .day { flex: none; margin-top: 6px; font-size: 13px; color: #51618a; font-variant-numeric: tabular-nums; }

.exam { padding: 26px 30px 24px; margin: 0 -14px -14px; border-radius: 22px; background: #e8f0fa; }
.exam ul { display: flex; flex-direction: column; gap: 8px; margin-top: 16px; }
.exam li { display: grid; grid-template-columns: 11em 1fr 4em 12em; align-items: center; gap: 14px; }
.exam .track { height: 30px; }
.exam .before i { background: #9aa9c2; }
.exam .n b { font-size: 24px; font-weight: 700; }
.foot { margin-top: 16px; text-align: center; font-size: 14px; color: #51618a; }
.night .foot { color: #b9c5e8; }
@media (prefers-reduced-motion: reduce) { .track i, .days i { transition: none; } }

@media (max-width: 760px) {
  nav { left: 12px; right: 12px; top: 12px; }
  nav a:last-child { margin-left: auto; }
  main { padding: 72px 12px 28px; }
  header { padding-left: 6px; gap: 22px; }
  .she { width: 112px; margin-bottom: -24px; }
  .bubble { margin-bottom: 26px; padding: 13px 18px; border-radius: 20px; font-size: 19px; }
  .bubble::before { left: -19px; bottom: 18px; border-width: 11px; border-right-width: 20px; }
  .sheet { grid-template-columns: minmax(0, 1fr); gap: 34px; padding: 26px 20px; border-radius: 24px; }
  .funnel li { grid-template-columns: 1fr auto 3.2em; gap: 2px 12px; }
  .funnel .track { grid-column: 1 / -1; grid-row: 2; height: 26px; }
  .outcomes { grid-template-columns: minmax(0, 1fr); }
  .outcomes li { grid-template-columns: 9em 1fr 2.4em; }
  .exam { margin: 0 -10px -14px; padding: 20px 18px; }
  .exam li { grid-template-columns: 1fr auto; gap: 2px 12px; }
  .exam .track { grid-column: 1 / -1; grid-row: 2; }
  .exam .pct { grid-column: 1 / -1; }
}
</style>
