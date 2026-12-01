---
title: 用 Astro 搭一个会呼吸的小站
description: 静态阅读优先，交互靠岛按需加载——这套骨架是怎么定下来的。
date: 2026-11-10
status: published
type: article
no: 2
tags: [前端, Astro]
cover: /images/cover-room.jpg
---

## 为什么不是纯 SPA

文章页最重要的是「打开就能读」，不是「等 JS 下载完再显示」。Astro 默认在构建期把页面渲染成 HTML，文章页不含框架运行时。

## 交互怎么办

需要交互的地方（点赞、音乐、弹幕）写成 Vue 岛，滚到可视区才加载。这样首屏只有页面本身。

## 代价

- 中文字体要做子集化，否则体积会失控
- 交互密集的页面仍然会加载 Vue 运行时，需要接受这个成本
