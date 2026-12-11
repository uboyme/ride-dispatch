import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 本地开发：npm run dev 打开 http://localhost:5173
// 前端请求 /api/... 时，开发服务器转发给后端 http://localhost:8080，并去掉 /api 前缀。
// 部署时同样的事由 Nginx 做（见 nginx.conf），所以前端代码两种环境一样写。
export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        rewrite: (path) => path.replace(/^\/api/, ''),
      },
    },
  },
})
