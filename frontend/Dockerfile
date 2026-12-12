# syntax=docker/dockerfile:1
# 前端静态站点多阶段构建（构建上下文 = frontend/ 目录）：
#   builder — Node 安装依赖并产出 dist/
#   runtime — Nginx 静态托管 + SPA 路由回退 + /api 反代（非 root 运行）
# 构建示例：
#   docker build -t frontend:1.0.0 .
# 运行必填环境变量：
#   API_UPSTREAM — 后端网关地址（如 http://gateway:8080），未设置时启动失败（显式失败）

########## builder：依赖安装与静态构建 ##########
FROM node:22-alpine AS builder
# Node 版本依据：package.json 无 engines、无 .nvmrc（依据不足，显式假设）；
# 按构建链 Vite 6 的引擎范围（^18 || ^20 || >=22）选择仍在维护期的 Node 22 LTS
WORKDIR /app

# 1) 先复制依赖描述文件 → 锁文件驱动安装（缓存层只随依赖变化失效）
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm \
    npm ci

# 2) 复制源码与构建配置并构建（vue-tsc 类型检查 + vite build → dist/）
#    .env 为构建时注入的配置输入，随上下文复制（见 .dockerignore 说明）
COPY . .
RUN npm run build

########## runtime：Nginx 静态托管（非 root） ##########
FROM nginx:stable-alpine AS runtime
# 运行模式判定：纯静态 SPA（Vite 构建产物 dist/，非 Nuxt/SSR）→ 静态托管，无需 Node 运行时
# 非 root 运行：监听非特权端口 8080；pid/临时目录移至 /tmp（见 nginx.conf）
COPY nginx.conf /etc/nginx/nginx.conf
COPY default.conf.template /etc/nginx/templates/default.conf.template
RUN rm -f /etc/nginx/conf.d/default.conf && \
    chown -R nginx:nginx /etc/nginx/conf.d
COPY --from=builder --chown=nginx:nginx /app/dist /usr/share/nginx/html

USER nginx
EXPOSE 8080
# 保留官方 entrypoint：启动时以 envsubst 渲染 templates/（注入 API_UPSTREAM），再 exec nginx
ENTRYPOINT ["/docker-entrypoint.sh"]
CMD ["nginx", "-g", "daemon off;"]
