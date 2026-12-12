# 多阶段构建：第一阶段用 Node 打包前端，第二阶段只把打包结果放进 Nginx。
# 最终镜像里没有 Node 和 node_modules，只有几十 KB 的静态文件 + Nginx（约 50 MB）

# ---------- 第一阶段：打包 ----------
FROM node:22-alpine AS build
WORKDIR /app

# 国内拉 npm 包慢，默认用镜像源；有代理的话可以 --build-arg NPM_REGISTRY=https://registry.npmjs.org
ARG NPM_REGISTRY=https://registry.npmmirror.com

# 先只复制依赖清单再安装：代码改了但依赖没变时，这一层直接用缓存，不用重新下载
COPY package.json package-lock.json ./
RUN npm ci --registry=$NPM_REGISTRY

COPY . .
# 高德 Key 在打包时写进 JS（Vite 只读取 VITE_ 开头的环境变量）
ARG VITE_AMAP_KEY=
ARG VITE_AMAP_SECURITY_CODE=
RUN npm run build

# ---------- 第二阶段：运行 ----------
FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
