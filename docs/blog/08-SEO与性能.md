# 08 · SEO 与性能

- 状态：已实现基础项（字体子集化待办）
- 日期：2026-11-16

## 已实现的元信息

统一由 `src/lib/site.ts` + `src/layouts/BaseLayout.astro` 生成，页面只需传 `title` / `description` / `image` / `type`。

- `canonical`：`new URL(Astro.url.pathname, SITE_URL)`，全站绝对地址
- Open Graph：`og:site_name` / `og:type` / `og:title` / `og:description` / `og:url` / `og:image` / `og:locale=zh_CN`
- 文章页额外输出 `article:published_time`（`type="article"` 时）
- Twitter：`summary_large_image` + title / description / image
- `theme-color=#f5f5f5`、`<link rel="alternate" type="application/rss+xml">`
- 私密页（`/admin`）通过 `noindex` 输出 `robots: noindex, nofollow`
- JSON-LD：`BaseLayout` 以 `@graph` 统一输出 `WebSite` + `Person`；文章页（`type="article"`）追加 `BlogPosting`（`headline` 用纯文章标题、`datePublished`、`author`、`mainEntityOfPage`），序列化时转义 `<` 防止 `</script>` 闭合

## 站点地址配置

- 环境变量 `PUBLIC_SITE_URL`，默认 `http://localhost:4323`
- 部署时必须显式设置，例如 `PUBLIC_SITE_URL=https://blog.example.com npm run build`
- 该值同时决定 canonical、OG 图、RSS 链接与 sitemap 中的绝对地址，构建期静态写入，不依赖运行时

## 订阅与抓取入口

| 路径 | 生成方式 | 内容 |
| --- | --- | --- |
| `/rss.xml` | `src/pages/rss.xml.ts` | RSS 2.0，已发布文章按日期倒序，含 title / link / guid / description / pubDate / category |
| `/sitemap.xml` | `src/pages/sitemap.xml.ts` | 固定页 + 已发布文章 + 标签页，`lastmod` 取最新文章日期 |
| `/robots.txt` | `src/pages/robots.txt.ts` | `Disallow: /admin`，声明 Sitemap 地址 |

三者均为构建期静态输出（`Content-Type` 分别为 `application/rss+xml`、`application/xml`、`text/plain`），无需后端参与。

## 性能

- 纯静态输出，文章正文在构建期完成渲染，首屏无数据请求
- 交互全部走 Vue 岛：`client:idle`（播放器、动态）、`client:visible`（评论区、点赞、留言墙），不进入首屏关键路径
- 实测产物体积（未压缩）：
  - 共享 Vue runtime `runtime-core` 69KB + `runtime-dom` 14KB
  - `ClientRouter` 16KB
  - 业务岛：`AdminPanel` 13KB、`CommentSection` 9.5KB、`MessageWall` 7.4KB、`MomentFeed` 6.9KB、`MusicPlayer` 3.9KB
- 预算：首屏 JS（gzip）目标 ≤ 60KB；`AdminPanel` 仅在 `/admin` 加载，不计入首页
- 图片预留占位尺寸，CLS 目标 0（模糊渐进 M-06 未拍板，不做）
- 搜索走 Pagefind，索引在构建期生成，运行时不下载全量索引

## 中文字体子集化

已落地：`src/styles/fonts.css` 通过 `@font-face` 自托管两个子集，`html` 的 `--font-body` / `--font-title` 直接命中本地文件，不再依赖访客机器上的字体。

| 文件 | 字体 | 体积 | 用途 |
| --- | --- | --- | --- |
| `/fonts/smiley-sans-subset.woff2` | 得意黑 Smiley Sans Oblique | 494KB | H1–H2、刊头、按钮 |
| `/fonts/lxgw-wenkai-screen-subset.woff2` | 霞鹜文楷 Screen | 1020KB | 正文、卡片描述 |

- 字符集：GB2312 一级汉字（3755）+ 站点已渲染文本用字 + ASCII + 中英文标点与常用符号，共 4129 字
- `font-display: swap`：字体未就绪时先用系统字体，避免阻塞首屏
- 标题字体在 `BaseLayout` 用 `<link rel="preload" as="font" type="font/woff2" crossorigin>` 预加载；正文字体体积大，不预加载，随 CSS 解析自然发现
- 授权：得意黑免费商用（含修改），霞鹜文楷 SIL OFL 1.1

重新生成（新增文章出现子集外汉字时执行）：

```bash
# 1. 准备源字体：smiley-sans-v2.0.1.zip（GitHub atelier-anchor/smiley-sans）
#    与 LXGWWenKaiScreen.ttf（GitHub lxgw/LxgwWenKai-Screen v1.530）
# 2. 先 npm run build 生成 dist，再收集字符：
#    GB2312 一级汉字 + dist/**/*.html 中的非 ASCII 字符 + ASCII 可打印字符 + 标点，写入 charset.txt
# 3. 切分（需要 pip install fonttools brotli）：
pyftsubset SmileySans-Oblique.ttf --text-file=charset.txt --flavor=woff2 \
  --layout-features='*' --no-hinting --desubroutinize \
  --output-file=public/fonts/smiley-sans-subset.woff2
pyftsubset LXGWWenKaiScreen.ttf --text-file=charset.txt --flavor=woff2 \
  --layout-features='*' --no-hinting --desubroutinize \
  --output-file=public/fonts/lxgw-wenkai-screen-subset.woff2
```

## 待办

- 上线前核对 `PUBLIC_SITE_URL` 与 OG 图绝对地址、`robots.txt` 中的 Sitemap 域名（完整清单见 [09-上线检查清单](./09-上线检查清单.md)）
- Lighthouse 实测（LCP / CLS / TBT）后将真实数值回填本节
- 字体子集外的生僻字（如「鹜」）会回退系统字体，属预期行为
