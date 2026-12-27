import { createApp } from 'vue'
import './style.css'

// 三个页面：/ 派单大屏，/assistant 乘客的叫车助手，/stats 助手的成绩单。各自独立，不值得为它们加一个路由库。
// 分开加载：乘客用手机打开助手时，不用下载大屏的图表库
const path = location.pathname
const page = path.startsWith('/assistant') ? import('./assistant/AssistantPage.vue')
  : path.startsWith('/stats') ? import('./stats/StatsPage.vue')
    : import('./App.vue')

page.then((m) => createApp(m.default).mount('#app'))
