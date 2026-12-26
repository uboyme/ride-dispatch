import { createApp } from 'vue'
import './style.css'

// 两个页面：/ 是派单大屏，/assistant 是乘客的叫车助手。只有两个，不值得为它加一个路由库。
// 分开加载：乘客用手机打开助手时，不用下载大屏的图表库
const page = location.pathname.startsWith('/assistant')
  ? import('./assistant/AssistantPage.vue')
  : import('./App.vue')

page.then((m) => createApp(m.default).mount('#app'))
