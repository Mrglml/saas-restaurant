# Build context: frontend/
FROM node:20-alpine AS build
WORKDIR /app
COPY admin/package*.json ./admin/
COPY h5/package*.json ./h5/
RUN npm ci --prefix admin --no-audit --no-fund && npm ci --prefix h5 --no-audit --no-fund
COPY admin/ ./admin/
COPY h5/ ./h5/
COPY shared/ ./shared/
RUN npm --prefix admin run build && npm --prefix h5 run build && test -s admin/dist/h5/index.html

FROM nginx:1.27-alpine
COPY --from=build /app/admin/dist /usr/share/nginx/html
EXPOSE 80
