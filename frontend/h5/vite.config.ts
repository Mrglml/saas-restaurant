import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const target = env.VITE_API_PROXY_TARGET || 'http://localhost:8100'
  return {
    // 部署在商家后台站点下的 /h5/，与后台共用 nginx 静态目录（构建产物输出到 admin/dist/h5）
    base: '/h5/',
    plugins: [vue()],
    server: {
      port: 5174,
      host: '127.0.0.1',
      proxy: {
        '/api': { target, changeOrigin: true }
      }
    },
    build: {
      outDir: '../admin/dist/h5',
      emptyOutDir: false,
      chunkSizeWarningLimit: 800
    }
  }
})
