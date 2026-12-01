import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

// 门户前端：开发态 4334，/portal/v1 代理到后端 8100，保持 Cookie 同源。
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    port: 4334,
    strictPort: true,
    proxy: {
      '/portal/v1': {
        target: 'http://localhost:8100',
        changeOrigin: true
      }
    }
  }
});
