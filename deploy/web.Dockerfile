# 前端镜像：node 构建静态资源 → nginx 托管并反代 /api（构建上下文为仓库根目录，见 docker-compose.yml）
FROM node:22-alpine AS build
WORKDIR /src
COPY app/frontend/package.json app/frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY app/frontend/ ./
RUN npm run build

FROM nginx:1.27-alpine
COPY deploy/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
