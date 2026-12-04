/// <reference types="vite/client" />

interface ImportMetaEnv {
  // 环境与配置 [plan.md#3.7]：baseURL 仅指向网关，默认 /api
  readonly VITE_API_BASE_URL: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
