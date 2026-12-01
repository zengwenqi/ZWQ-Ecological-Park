import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

// Vite + Vue3 SPA：@ 别名与 Astro 版一致；API 走同源代理避免跨域
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    // 手机/局域网设备可访问：监听 0.0.0.0
    host: true,
    port: 4324,
    strictPort: true,
    proxy: {
      '/blog/v1': {
        target: 'http://localhost:8090',
        changeOrigin: true,
        // 留言墙弹幕走 WebSocket 升级，需要一并代理
        ws: true
      }
    }
  }
});
