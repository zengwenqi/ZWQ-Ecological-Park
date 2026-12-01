import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

/**
 * 身份中心前端。构建产物直接落进后端的 static 目录，
 * 这样生产只跑一个进程：页面与 /api、/oidc 同源，Cookie 不需要跨域配置。
 * 本地起 dev 时通过代理访问 8070。
 */
export default defineConfig({
  plugins: [vue()],
  base: '/',
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  build: {
    outDir: '../backend/src/main/resources/static',
    emptyOutDir: true,
    chunkSizeWarningLimit: 900
  },
  server: {
    // 手机/局域网设备可访问：监听 0.0.0.0
    host: true,
    port: 8071,
    proxy: {
      '/api': 'http://localhost:8070',
      '/oidc': 'http://localhost:8070',
      '/.well-known': 'http://localhost:8070'
    }
  }
});
