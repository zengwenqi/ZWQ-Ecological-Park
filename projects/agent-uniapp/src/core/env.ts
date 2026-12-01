/** 运行时配置：三端后端地址与路径前缀，统一在这里读取环境变量。 */

function trimBase(value: string | undefined, fallback: string) {
  const base = (value || fallback).trim()
  return base.replace(/\/+$/, '')
}

/** H5 开发预览走 vite 代理（sso 后端无 CORS），App 端直连环境变量里的地址 */
function useDevProxy() {
  if (!import.meta.env.DEV) return false
  try {
    return uni.getSystemInfoSync().uniPlatform === 'web'
  } catch {
    return false
  }
}

const proxied = useDevProxy()

export const env = proxied
  ? {
      ssoBase: '/sso-api',
      blogBase: '/blog-api',
      agentBase: '/agent-api',
    }
  : {
      ssoBase: trimBase(import.meta.env.VITE_SSO_BASE, 'http://127.0.0.1:8070'),
      blogBase: trimBase(import.meta.env.VITE_BLOG_BASE, 'http://127.0.0.1:8090'),
      agentBase: trimBase(import.meta.env.VITE_AGENT_BASE, 'http://127.0.0.1:8080'),
    }

/** agent 后端的 servlet context-path */
export const AGENT_API_PREFIX = '/api/v1'
