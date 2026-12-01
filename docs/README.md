# 工作区文档索引

本目录按项目组织文档，每个项目一个子目录，目录名与 `projects/`、`contracts/`、`deploy/` 下的项目名保持一致。

## 项目

| 项目 | 说明 | 状态 |
|---|---|---|
| [agent/](./agent/) | Agent 工作台（Java 后端 + Vue 前端 + Python 智能面），已接入统一登录 | 阶段性收尾，持续维护 |
| [blog/](./blog/) | 个人博客（Vue 3 SPA + Spring Boot），文章 / 动态 / 食记 / 音乐 / 打卡 / 管理台 / 天气 / SSO 已上线 | 功能完整，本地运行中 |
| sso/ | 统一身份中心（OIDC Provider，8070），博客与 Agent 均已接入 | v1 已落地 |
| [portal/](./portal/) | 生态门户（项目矩阵 / 项目详情 / 生态关系图 / 动态 / 实验室 / 文章索引 / 关于 / SSO 登录态 / 后台媒体库与叙事编排） | M1–M6 已跑通（8100 / 4334，SSO 8070），含 MinIO 媒体资产、图片变体、使用位置保护与启动脚本 |

本地一键启动与最新构建包见 [`../dev-crafrstart/`](../dev-crafrstart/README.md)。

## 分层规则

- 跨项目规范（设计令牌、身份契约、子域规划、ADR）不在本目录，见 `../ecosystem/docs/`
- 项目文档按段位编号：`0x` 概览 / `1x` 需求 / `2x` 设计 / `3x` 实施 / `4x` 记录 / `9x` 归档
- 接口字段与错误码以 `../contracts/agent/` 为准，文档只写设计意图，不复制全表
- 文档状态三档：draft / active / frozen；归档须标注替代文档

> 完整结构说明见 `../ecosystem/reports/workspace-docs-and-blog-design.html`
