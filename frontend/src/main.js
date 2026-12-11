import { createApp } from 'vue'
import App from './App.vue'
// Element Plus 的暗色主题：给 <html> 加上 class="dark" 后生效（见 index.html）
import 'element-plus/theme-chalk/dark/css-vars.css'
import './style.css'

createApp(App).mount('#app')
