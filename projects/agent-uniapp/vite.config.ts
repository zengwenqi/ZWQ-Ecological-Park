import { defineConfig, loadEnv, type Plugin } from 'vite'
import uni from '@dcloudio/vite-plugin-uni'

/**
 * marked 12 使用 \p{P}\p{S}、\p{L}\p{N} 这类 Unicode 属性转义，
 * 低版本安卓 WebView 不支持该语法，模块加载即抛 SyntaxError 导致 App 白屏。
 * 这里把它们替换成等价的 Unicode 区间，编译期生效，H5 行为不变。
 */
function markedLegacyRegex(): Plugin {
  const punctuationFrom = "'\\\\p{P}\\\\p{S}'"
  const punctuationTo =
    "'" +
    String.raw`\\u0021-\\u002F\\u003A-\\u0040\\u005B-\\u0060\\u007B-\\u007E` +
    String.raw`\\u00A1-\\u00BF\\u2000-\\u206F\\u2E00-\\u2E7F\\u3000-\\u303F` +
    String.raw`\\uFE10-\\uFE19\\uFE30-\\uFE4F\\uFF01-\\uFF0F\\uFF1A-\\uFF20\\uFF3B-\\uFF40\\uFF5B-\\uFF65` +
    "'"
  const alnumFrom = '/[\\p{L}\\p{N}]/u'
  const alnumTo =
    '/[0-9A-Za-z\\u00C0-\\u024F\\u0370-\\u04FF\\u0590-\\u06FF\\u0900-\\u0DFF' +
    '\\u0E00-\\u0E7F\\u3040-\\u30FF\\u3400-\\u4DBF\\u4E00-\\u9FFF' +
    '\\uAC00-\\uD7AF\\uF900-\\uFAFF\\uFF10-\\uFF19\\uFF21-\\uFF3A\\uFF41-\\uFF5A]/u'
  return {
    name: 'marked-legacy-regex',
    enforce: 'pre',
    transform(code) {
      if (!code.includes(punctuationFrom) && !code.includes(alnumFrom)) return null
      return code.split(punctuationFrom).join(punctuationTo).split(alnumFrom).join(alnumTo)
    },
  }
}

function originOf(value: string | undefined, fallback: string) {
  try {
    return new URL(value || fallback).origin
  } catch {
    return fallback
  }
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')

  /**
   * H5 预览时浏览器受同源策略限制，而 sso 后端没有 CORS；
   * 这里用代理把三个后端收敛到同一 origin，App 端仍直连 VITE_*_BASE。
   */
  return {
    plugins: [markedLegacyRegex(), uni()],
    server: {
      host: true,
      port: 5180,
      proxy: {
        '/sso-api': {
          target: originOf(env.VITE_SSO_BASE, 'http://127.0.0.1:8070'),
          // 保持原始 Host（localhost:5180），否则 SSO 同源校验会因 Host 被改成后端地址而拒绝写请求
          changeOrigin: false,
          rewrite: (path) => path.replace(/^\/sso-api/, ''),
        },
        '/blog-api': {
          target: originOf(env.VITE_BLOG_BASE, 'http://127.0.0.1:8090'),
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/blog-api/, ''),
        },
        '/agent-api': {
          target: originOf(env.VITE_AGENT_BASE, 'http://127.0.0.1:8080'),
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/agent-api/, ''),
        },
      },
    },
  }
})
