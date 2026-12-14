import { fileURLToPath, URL } from 'node:url';
import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vite';

// 按依赖拆包：echarts / echarts-gl / echarts-wordcloud / pdfjs-dist / naive-ui / lucide 各自独立，echarts-gl、echarts-wordcloud 与 pdfjs-dist 仅动态导入，不进首屏。
function chunkOf(id: string): string | undefined {
  if (!id.includes('node_modules')) return undefined;
  if (/node_modules\/(echarts-gl|claygl)\//.test(id)) return 'echarts-gl';
  if (/node_modules\/pdfjs-dist\//.test(id)) return 'pdfjs';
  if (/node_modules\/(echarts|zrender|vue-echarts)\//.test(id)) return 'echarts';
  if (/node_modules\/lucide-vue-next\//.test(id)) return 'lucide';
  if (/node_modules\/(naive-ui|vueuc|vooks|vdirs|seemly|css-render|@css-render|treemate|evtd|date-fns|date-fns-tz|async-validator|@juggle|highlight\.js)\//.test(id)) return 'naive-ui';
  if (/node_modules\/(@vue|vue|vue-router|pinia)\//.test(id)) return 'vue';
  return undefined;
}

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    proxy: {
      '/api': {
        target: process.env.VITE_PROXY_TARGET || 'http://127.0.0.1:18080',
        changeOrigin: true,
      },
    },
  },
  preview: {
    proxy: {
      '/api': {
        target: process.env.VITE_PROXY_TARGET || 'http://127.0.0.1:18080',
        changeOrigin: true,
      },
    },
  },
  build: {
    target: 'es2020',
    chunkSizeWarningLimit: 1200,
    rollupOptions: {
      output: { manualChunks: chunkOf },
    },
  },
});
