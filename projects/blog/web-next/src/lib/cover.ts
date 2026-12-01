/**
 * 无封面时的文字封面：按标题生成一张 SVG 图片（data URL）。
 * 不依赖网络与字体文件，同一标题永远得到同一张图。
 */

const PAPER = ['#f6f4f0', '#fbfaf7', '#efede7'];

function escapeXml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

/** 按字符数折行，最多两行 */
function wrapTitle(title: string, perLine: number): string[] {
  const chars = [...title.trim()];
  if (!chars.length) return ['未命名'];
  const lines = [chars.slice(0, perLine).join('')];
  if (chars.length > perLine) {
    const rest = chars.slice(perLine, perLine * 2);
    lines.push(rest.length === chars.length - perLine ? rest.join('') : `${rest.join('')}…`);
  }
  return lines;
}

export function textCover(title: string, meta = '小站 · 文字封面'): string {
  const safeTitle = (title || '未命名').trim();
  const lines = wrapTitle(safeTitle, 10);
  const initial = [...safeTitle][0] ?? '文';
  const showMeta = meta.trim();
  const titleBlocks = lines
    .map(
      (line, index) =>
        `<text x="96" y="${330 + index * 86}" font-family="'Noto Serif SC','Songti SC',serif" font-size="72" font-weight="600" fill="#161616">${escapeXml(line)}</text>`
    )
    .join('');

  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="1200" height="750" viewBox="0 0 1200 750" role="img">
  <defs>
    <linearGradient id="paper" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="${PAPER[0]}"/>
      <stop offset="0.55" stop-color="${PAPER[1]}"/>
      <stop offset="1" stop-color="${PAPER[2]}"/>
    </linearGradient>
  </defs>
  <rect width="1200" height="750" fill="url(#paper)"/>
  <text x="1010" y="700" text-anchor="middle" font-family="'Noto Serif SC','Songti SC',serif" font-size="590" fill="#111111" opacity="0.06">${escapeXml(initial)}</text>
  <rect x="96" y="122" width="64" height="4" fill="#161616"/>
  <text x="96" y="192" font-family="ui-monospace,Menlo,Consolas,monospace" font-size="18" letter-spacing="6" fill="#9a9a9a">${escapeXml(showMeta.toUpperCase())}</text>
  ${titleBlocks}
  <line x1="96" y1="620" x2="1104" y2="620" stroke="#dcd9d2" stroke-width="1"/>
  <text x="96" y="660" font-family="'Noto Sans SC',sans-serif" font-size="18" letter-spacing="3" fill="#9a9a9a">RECORD · SHARE · LIVE</text>
</svg>`;

  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
}

/** 有封面用原图，没有就生成文字封面 */
export function coverOf(post: { cover?: string | null; title: string }, meta?: string): string {
  return post.cover || textCover(post.title, meta);
}
