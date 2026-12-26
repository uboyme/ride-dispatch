import { ref } from 'vue'

// 白天和夜景：默认看钟点（18 点到早上 6 点是夜景），自己切过就听自己的。
// 存在这个标签页里，所以从大屏点小派进助手，两个页面是同一种
const KEY = 'ride.theme'
const byClock = () => { const h = new Date().getHours(); return h >= 18 || h < 6 ? 'night' : 'day' }
const saved = () => { try { return sessionStorage.getItem(KEY) } catch { return null } }

export function useTheme() {
  const theme = ref(saved() ?? byClock())
  const toggleTheme = () => {
    theme.value = theme.value === 'night' ? 'day' : 'night'
    try { sessionStorage.setItem(KEY, theme.value) } catch { /* 存不了就只在这次有效 */ }
  }
  return { theme, toggleTheme }
}
