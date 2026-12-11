/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** 接口基址，缺省 `/api`（开发时由 Vite 代理到 VITE_PROXY_TARGET） */
  readonly VITE_API_BASE?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}

declare module 'echarts-gl';
