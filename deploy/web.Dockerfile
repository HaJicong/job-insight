# 前端镜像：node 构建静态资源 → nginx 托管并反代 /api（构建上下文为仓库根目录，见 docker-compose.yml）
FROM node:22-alpine AS build
WORKDIR /src
COPY app/frontend/package.json app/frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY app/frontend/ ./
RUN npm run build
RUN find dist/assets -type f \( -name '*.js' -o -name '*.mjs' -o -name '*.css' -o -name '*.svg' \) -size +1024c -exec gzip -k -9 {} +

FROM nginx:1.27-alpine
# 确保 .mjs（如浏览器端 pdf.worker.min-*.mjs）始终按 application/javascript 返回，兼容 nginx 1.27 与 1.30+
RUN (grep -q 'mjs' /etc/nginx/mime.types \
    || sed -i 's/application\/javascript[[:space:]]*js;/application\/javascript                           js mjs;/' /etc/nginx/mime.types) \
    && grep -q 'mjs' /etc/nginx/mime.types
COPY deploy/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
