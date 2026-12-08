// 全局操作反馈（墨刀原型 showToast 的统一实现）：模块级单例状态，由 App.vue 统一呈现。
// 用途：原型中纯演示性操作反馈（非核心业务动作）的落地，保持与原型一致的 2.4s 自动消失。
import { ref } from 'vue';

const message = ref('');
const visible = ref(false);
let hideTimer: ReturnType<typeof setTimeout> | null = null;

export interface ToastApi {
  message: typeof message;
  visible: typeof visible;
  showToast: (text: string) => void;
}

export function useToast(): ToastApi {
  function showToast(text: string): void {
    message.value = text;
    visible.value = true;
    if (hideTimer !== null) clearTimeout(hideTimer);
    hideTimer = setTimeout(() => {
      visible.value = false;
    }, 2400);
  }
  return { message, visible, showToast };
}
