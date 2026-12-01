/**
 * Markdown 渲染：markdown-it 解析 + highlight.js 高亮 + DOMPurify 过滤。
 *
 * <p>三个依赖均按需动态加载并单独分包，避免进入首屏 chunk；
 * 渲染器只创建一次，后续调用复用。</p>
 */
import { FENCE_LANGUAGE_KEYS, getHighlighter, resolveLanguage } from '@/utils/highlight'

type Renderer = (source: string) => string

let rendererPromise: Promise<Renderer> | null = null

async function createRenderer(): Promise<Renderer> {
  const [markdownItModule, purifyModule, hljs] = await Promise.all([
    import('markdown-it'),
    import('dompurify'),
    getHighlighter(),
  ])

  const MarkdownItCtor = markdownItModule.default
  const purify = purifyModule.default

  /** 已知围栏语言（含别名），按长度降序，便于取最长前缀 */
  const fenceLanguageKeys = FENCE_LANGUAGE_KEYS

  function matchLanguagePrefix(info: string): string {
    const lower = info.toLowerCase()
    for (const key of fenceLanguageKeys) {
      if (lower.startsWith(key)) {
        return info.slice(0, key.length)
      }
    }
    return ''
  }

  /**
   * 修复上游把围栏语言与首行内容压平造成的破损 Markdown：
   * ```xml<dependency>            → ```xml\n<dependency>
   * automatic-reconnect: true```  → automatic-reconnect: true\n```
   *
   * <p>只处理「语言名后面紧跟非空白字符」的情况，
   * 因此 ```js title="app.js" 这类合法的 info 属性串不会被误拆。</p>
   */
  function normalizeFences(source: string): string {
    if (!source.includes('```') && !source.includes('~~~')) {
      return source
    }
    const lines = source.split(/\r?\n/)
    const output: string[] = []
    let fence: { char: string; size: number } | null = null
    const openPattern = /^([ \t]{0,3})(`{3,}|~{3,})(.*)$/
    const closePattern = /^(.*\S)[ \t]*(`{3,}|~{3,})[ \t]*$/

    for (const line of lines) {
      if (!fence) {
        const open = openPattern.exec(line)
        if (open) {
          const [, indent, marker, tail] = open
          const info = tail.trim()
          const prefix = info ? matchLanguagePrefix(info) : ''
          const next = prefix ? info.charAt(prefix.length) : ''
          if (prefix && next && !/\s/.test(next)) {
            output.push(`${indent}${marker}${prefix}`, info.slice(prefix.length))
          } else {
            output.push(line)
          }
          fence = { char: marker.charAt(0), size: marker.length }
          continue
        }
        output.push(line)
        continue
      }

      const trimmed = line.trim()
      if (trimmed && /^(`{3,}|~{3,})$/.test(trimmed) && trimmed.charAt(0) === fence.char) {
        output.push(line)
        fence = null
        continue
      }
      const close = closePattern.exec(line)
      if (close) {
        const [, content, marker] = close
        if (marker.charAt(0) === fence.char && marker.length >= fence.size) {
          output.push(content, marker)
          fence = null
          continue
        }
      }
      output.push(line)
    }
    return output.join('\n')
  }

  const md = new MarkdownItCtor({
    html: false,
    linkify: true,
    breaks: true,
  })

  const escapeHtml = md.utils.escapeHtml

  // 代码块：语言标签 + 复制按钮，高亮结果为纯 class，交由 DOMPurify 过滤
  md.renderer.rules.fence = (tokens, idx) => {
    const token = tokens[idx]
    const info = token.info ? md.utils.unescapeAll(token.info).trim() : ''
    const rawLang = info.split(/\s+/)[0] ?? ''
    const lang = resolveLanguage(hljs, rawLang)
    const label = escapeHtml(rawLang || 'text')
    let body: string
    if (lang) {
      try {
        body = hljs.highlight(token.content, { language: lang, ignoreIllegals: true }).value
      } catch {
        body = escapeHtml(token.content)
      }
    } else {
      body = escapeHtml(token.content)
    }
    return `<div class="md-code"><div class="md-code__head"><span class="md-code__lang">${label}</span>`
      + `<button type="button" class="md-code__copy" data-copy-code>复制</button></div>`
      + `<pre class="md-code__pre"><code class="hljs">${body}</code></pre></div>\n`
  }

  // 图片：懒加载 + 统一 class，点击放大由 MarkdownRenderer 事件委托处理
  md.renderer.rules.image = (tokens, idx, options, _env, self) => {
    const token = tokens[idx]
    token.attrSet('loading', 'lazy')
    token.attrSet('decoding', 'async')
    token.attrJoin('class', 'md-image')
    return self.renderToken(tokens, idx, options)
  }

  // 链接仅放行 http/https/mailto 与站内相对路径，统一新窗口打开
  const defaultLinkOpen = md.renderer.rules.link_open
  md.renderer.rules.link_open = (tokens, idx, options, env, self) => {
    const href = String(tokens[idx].attrGet('href') ?? '')
    if (!/^(https?:\/\/|mailto:|\/)/i.test(href)) {
      tokens[idx].attrSet('href', '#')
    }
    tokens[idx].attrSet('target', '_blank')
    tokens[idx].attrSet('rel', 'noopener noreferrer')
    return defaultLinkOpen
      ? defaultLinkOpen(tokens, idx, options, env, self)
      : self.renderToken(tokens, idx, options)
  }

  return (source: string) =>
    purify.sanitize(md.render(normalizeBlockSyntax(normalizeFences(source))), {
      FORBID_TAGS: ['style', 'iframe', 'form', 'input'],
      ADD_ATTR: ['target', 'rel', 'loading', 'decoding'],
    })
}

/**
 * 容错修正模型常见的粗糙 Markdown，否则会整段挤成一行：
 * - 井号后缺空格导致标题不渲染（##标题 -> ## 标题）
 * - 标题行尾粘连列表（## 标题- xx -> 换行）
 * - 句号后粘连的列表项（。- **xx** -> 换行成列表）
 */
function normalizeBlockSyntax(source: string): string {
  return source
    .replace(/^(#{1,6})([^#\s])/gm, '$1 $2')
    .replace(/^(#{1,6} [^\n]*?)\s*(- )/gm, '$1\n$2')
    .replace(/([。；;])\s*(?=- \*\*)/g, '$1\n')
}

export function renderMarkdown(source: string): Promise<string> {
  if (!rendererPromise) {
    rendererPromise = createRenderer()
  }
  return rendererPromise.then((render) => render(source))
}
