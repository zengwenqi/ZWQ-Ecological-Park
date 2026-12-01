/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_SSO_BASE: string
  readonly VITE_BLOG_BASE: string
  readonly VITE_AGENT_BASE: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<{}, {}, any>
  export default component
}
