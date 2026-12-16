# 商家后台镜像：Node 构建静态资源 → Nginx 托管（Nginx 配置见 deploy/nginx/admin.conf，由 compose 挂载）
FROM node:20-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm install --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
