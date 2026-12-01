# 0004 · 前端采用 Astro + Vue 岛

- 状态：已接受
- 日期：2026-11-12

## 背景

`04-技术架构.md` §2 要求前端满足四项硬指标：View Transitions、MDX 或等价内容格式、构建期字体子集化、纯静态产物。2026-11-12 以静态阅读性能为第一权重完成比选，候选为 Astro、Vite + Vue SPA、Nuxt、Next。

## 决策

采用 **Astro（`output: 'static'`，不启用 SSR 适配器）+ Vue 岛**：

- 内容：Content Collections + Zod schema（`title / description / date / status / type / no / tags / cover`），长文用 MDX
- 交互：Vue 组件通过 `@astrojs/vue` 注册为岛，按需激活（`client:visible` / `client:idle` / `client:only`）
- 转场：Astro 内置 `<ClientRouter />` 承载 M-01 共享元素转场
- 部署：构建产物为纯静态文件，Nginx 直接托管，与 `blog-service` 完全解耦

## 理由

1. 文章页默认零框架运行时——只有 ClientRouter（约 16KB 未压缩 / 5KB gzip），Vue 运行时只在交互岛激活时加载
2. 构建期完成 Shiki 高亮与静态搜索索引预留，运行时无高亮库
3. 可直接写 Vue 岛，复用 Agent 项目的 Vue 经验，不引入 React 心智
4. FCP/LCP 由 HTML 直出决定，不受 JS 下载执行影响；TBT 接近 0

## 后果

- 中文字体子集化成为最大 LCP 风险，必须用 unicode-range 切片（如 cn-font-split），只预加载首屏片段；此项列为下一步待办
- 交互密集页（打卡墙、弹幕）仍会加载 Vue 运行时，属预算内可接受成本
- Astro 大版本迭代较快，需锁定版本、升级走独立分支
- 搜索（N-02）采用 Pagefind，待内容量上来后接入

## 已落地骨架

`projects/blog/web/`：Astro 静态站 + Content Collections（posts / moments）+ 两个 Vue 岛（点赞、音乐播放器）+ 设计令牌与基础布局，`npm run build` 通过，产出 4 个页面。
`projects/blog/backend/`：blog-service 骨架，六组接口路由与 `blog` schema 迁移就位，Maven 构建通过。
