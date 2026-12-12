// Implements: [ARCH-ADR-02] 前端工程骨架（tasks.md T201）
import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import router from './router';

createApp(App).use(createPinia()).use(router).mount('#app');
