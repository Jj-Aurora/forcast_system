/// <reference types="vitest/config" />
// Implements: [ARCH-ADR-02] 前端工程骨架（tasks.md T201）
// 环境与配置 [plan.md#3.7]：前端只访问网关；dev 代理指向网关 http://127.0.0.1:8080（plan.md#1.1）
import { defineConfig } from 'vitest/config';
import vue from '@vitejs/plugin-vue';

export default defineConfig({
  // iconify-icon 为原生自定义元素（墨刀原型同款图标组件），不按 Vue 组件解析
  plugins: [vue({ template: { compilerOptions: { isCustomElement: (tag) => tag === 'iconify-icon' } } })],
  server: {
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
    },
  },
  test: {
    environment: 'jsdom',
  },
});
