/**
 * Markdown 渲染：正文交给 marked，目录锚点在浏览器端遍历生成的 h2/h3 补全。
 * 这样无需依赖 marked 各版本差异较大的 renderer API，也天然支持中文标题。
 */
import { marked } from 'marked';

export interface Heading {
  depth: number;
  slug: string;
  text: string;
}

marked.setOptions({ gfm: true, breaks: false });

/** 把标题文字转成锚点 id：保留中日韩字符与字母数字，其余折叠为连字符 */
function slugify(text: string): string {
  return text
    .trim()
    .toLocaleLowerCase()
    .replace(/[\s]+/g, '-')
    .replace(/[^\p{L}\p{N}-]+/gu, '')
    .replace(/-+/g, '-')
    .replace(/^-|-$/g, '');
}

/**
 * 渲染正文并返回目录。标签权重来自正文内容本身，调用方只需 v-html 结果。
 * 视频语法 @[video](url) 会先展开成内嵌 <video>，再交给 marked（marked 放行内嵌 HTML）。
 */
export function renderMarkdown(contentMd: string): { html: string; headings: Heading[] } {
  const prepared = expandVideoSyntax(contentMd ?? '');
  const html = marked.parse(prepared, { async: false }) as string;
  const host = document.createElement('div');
  host.innerHTML = html;

  // 视频节点不参与文字排版，但补上预载元信息，避免整段视频阻塞首屏
  host.querySelectorAll('video').forEach((el) => {
    if (!el.hasAttribute('preload')) el.setAttribute('preload', 'metadata');
    if (!el.hasAttribute('controls')) el.setAttribute('controls', '');
  });

  // 表格包一层横向滚动容器：窄屏下表格自身横向滚动，不撑破页面
  host.querySelectorAll('table').forEach((el) => {
    const wrap = document.createElement('div');
    wrap.className = 'table-scroll';
    el.parentNode?.insertBefore(wrap, el);
    wrap.appendChild(el);
  });

  const headings: Heading[] = [];
  const used = new Map<string, number>();
  host.querySelectorAll('h2, h3').forEach((el) => {
    const text = el.textContent?.trim() ?? '';
    const base = slugify(text) || 'section';
    const count = used.get(base) ?? 0;
    used.set(base, count + 1);
    const slug = count === 0 ? base : `${base}-${count}`;
    el.id = slug;
    headings.push({ depth: el.tagName === 'H2' ? 2 : 3, slug, text });
  });

  return { html: host.innerHTML, headings };
}

/** 投稿编辑器的视频插入语法：单独一行的 @[video](url) */
const VIDEO_LINE = /^@\[video\]\(([^)\s]+)\)\s*$/gm;

function expandVideoSyntax(content: string): string {
  if (!content.includes('@[video]')) return content;
  return content.replace(VIDEO_LINE, (_all, url: string) =>
    `<video src="${url}" controls preload="metadata" style="max-width:100%;border-radius:8px;display:block;margin:1em auto;"></video>`);
}
