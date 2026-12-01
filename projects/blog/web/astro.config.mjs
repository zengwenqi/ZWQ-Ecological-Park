import { defineConfig } from 'astro/config';
import vue from '@astrojs/vue';
import mdx from '@astrojs/mdx';

// 纯静态输出：文章页不发送框架运行时，交互靠 Vue 岛按需加载
export default defineConfig({
  output: 'static',
  integrations: [vue(), mdx()],
  vite: {
    resolve: {
      alias: { '@': '/src' }
    }
  }
});
