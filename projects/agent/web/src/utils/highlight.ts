/**
 * 共享 highlight.js 实例：Markdown 渲染与文件预览复用同一份按需语言包。
 */
import type { HLJSApi } from 'highlight.js'

const LANGUAGE_NAMES = [
  'java',
  'python',
  'typescript',
  'javascript',
  'sql',
  'bash',
  'json',
  'xml',
  'yaml',
  'css',
  'scss',
  'go',
  'rust',
  'c',
  'cpp',
  'csharp',
  'kotlin',
  'php',
  'ruby',
  'dockerfile',
  'diff',
  'ini',
]

export const LANGUAGE_ALIASES: Record<string, string> = {
  ts: 'typescript',
  tsx: 'typescript',
  js: 'javascript',
  jsx: 'javascript',
  mjs: 'javascript',
  cjs: 'javascript',
  vue: 'xml',
  html: 'xml',
  htm: 'xml',
  svg: 'xml',
  py: 'python',
  sh: 'bash',
  shell: 'bash',
  zsh: 'bash',
  console: 'bash',
  yml: 'yaml',
  kt: 'kotlin',
  cs: 'csharp',
  'c++': 'cpp',
  golang: 'go',
  rs: 'rust',
  rb: 'ruby',
  docker: 'dockerfile',
  properties: 'ini',
  toml: 'ini',
  postgres: 'sql',
  mysql: 'sql',
  plsql: 'sql',
  text: '',
  plaintext: '',
}

/** 已知围栏语言（含别名），按长度降序，便于取最长前缀 */
export const FENCE_LANGUAGE_KEYS = [...LANGUAGE_NAMES, ...Object.keys(LANGUAGE_ALIASES)].sort(
  (left, right) => right.length - left.length,
)

let instancePromise: Promise<HLJSApi> | null = null

async function createHighlighter(): Promise<HLJSApi> {
  const coreModule = await import('highlight.js/lib/core')
  const hljs = coreModule.default
  const languageModules = await Promise.all([
    import('highlight.js/lib/languages/java'),
    import('highlight.js/lib/languages/python'),
    import('highlight.js/lib/languages/typescript'),
    import('highlight.js/lib/languages/javascript'),
    import('highlight.js/lib/languages/sql'),
    import('highlight.js/lib/languages/bash'),
    import('highlight.js/lib/languages/json'),
    import('highlight.js/lib/languages/xml'),
    import('highlight.js/lib/languages/yaml'),
    import('highlight.js/lib/languages/css'),
    import('highlight.js/lib/languages/scss'),
    import('highlight.js/lib/languages/go'),
    import('highlight.js/lib/languages/rust'),
    import('highlight.js/lib/languages/c'),
    import('highlight.js/lib/languages/cpp'),
    import('highlight.js/lib/languages/csharp'),
    import('highlight.js/lib/languages/kotlin'),
    import('highlight.js/lib/languages/php'),
    import('highlight.js/lib/languages/ruby'),
    import('highlight.js/lib/languages/dockerfile'),
    import('highlight.js/lib/languages/diff'),
    import('highlight.js/lib/languages/ini'),
  ])
  languageModules.forEach((module, index) => {
    hljs.registerLanguage(LANGUAGE_NAMES[index], module.default)
  })
  return hljs
}

export function getHighlighter(): Promise<HLJSApi> {
  if (!instancePromise) {
    instancePromise = createHighlighter()
  }
  return instancePromise
}

/** 语言名或别名解析为已注册的语言，未命中返回空串 */
export function resolveLanguage(hljs: HLJSApi, raw: string): string {
  const key = raw.trim().toLowerCase()
  if (key && hljs.getLanguage(key)) {
    return key
  }
  const alias = LANGUAGE_ALIASES[key]
  return alias && hljs.getLanguage(alias) ? alias : ''
}

/** 按扩展名识别语言，无扩展名时再按文件名匹配 */
export function languageFromFileName(fileName: string): string {
  const lower = fileName.toLowerCase()
  if (lower === 'dockerfile' || lower.startsWith('dockerfile.')) {
    return 'dockerfile'
  }
  if (lower.endsWith('.gitignore') || lower === '.env') {
    return 'ini'
  }
  const dot = lower.lastIndexOf('.')
  if (dot < 0) {
    return ''
  }
  const ext = lower.slice(dot + 1)
  if (LANGUAGE_NAMES.includes(ext)) {
    return ext
  }
  return LANGUAGE_ALIASES[ext] ?? ''
}

function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
}

/** 高亮为纯 class 的 HTML；失败时退回转义后的原文 */
export async function highlightToHtml(code: string, language: string): Promise<string> {
  const hljs = await getHighlighter()
  const resolved = resolveLanguage(hljs, language)
  if (!resolved) {
    return escapeHtml(code)
  }
  try {
    return hljs.highlight(code, { language: resolved, ignoreIllegals: true }).value
  } catch {
    return escapeHtml(code)
  }
}
