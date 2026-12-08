// Implements: [ARCH-ADR-02] 前端工程骨架（tasks.md T201）
import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import router from './router';
import { enablePrototypeMock } from './mocks';

// 原型演示模式（PD-05/PD-06）：启用 Mock 数据层，全部数据为演示模拟，不发真实请求；刷新即重置
enablePrototypeMock();

createApp(App).use(createPinia()).use(router).mount('#app');
