import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

export default defineConfig({
  plugins: [
    vue(),
    // Element Plus 按需引入：模板里用到哪个组件（如 <el-card>），打包时才引入它和它的样式，
    // 不用在 main.js 里整包注册，打出来的 JS 小很多
    AutoImport({ resolvers: [ElementPlusResolver()], dts: false }),
    Components({ resolvers: [ElementPlusResolver()], dts: false }),
  ],
  // 本地开发：npm run dev 打开 http://localhost:5173
  // 前端请求 /api/... 时，开发服务器转发给后端 http://localhost:8080，并去掉 /api 前缀。
  // 部署时同样的事由 Nginx 做（见 nginx.conf），所以前端代码两种环境一样写。
  server: {
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        rewrite: (path) => path.replace(/^\/api/, ''),
      },
    },
  },
})
