# AgentHub 工作区：技术总览与文档索引

本工作区是一套**自持式个人技术生态**：一个统一身份中心（SSO）签发会话，三个业务系统（Agent 工作台、博客、生态门户）作为 OIDC 依赖方接入，另有一个 uni-app 移动端复用博客与 Agent 的接口。各系统独立部署、独立数据库/桶，通过 OIDC 与 Redis Pub/Sub 串联，共享 MySQL、Redis、MinIO 三套基础设施。

本文按「系统 → 技术点 → 功能实现 → 文档入口」组织；接口字段与错误码的权威定义在 `../contracts/`，跨项目规范在 `../ecosystem/docs/`。

---

## 一、系统全景

```
                       ┌──────────────────────────┐
                       │  SSO 身份中心 :8070       │
                       │  OIDC Provider / 用户 /   │
                       │  会话 / 授权审批 / 头像    │
                       └────────────┬─────────────┘
                     RS256 id_token │ /oidc/jwks  · 资料变更广播
        ┌────────────────────────────┼────────────────────────────┐
        │                            │                            │
┌───────▼────────┐          ┌────────▼────────┐          ┌────────▼────────┐
│ Agent 工作台   │          │ 个人博客         │          │ 生态门户         │
│ Web :5173      │          │ Web :4324       │          │ Web :4334       │
│ 控制面 :8080   │◄────────►│ 后端 :8090      │◄────────►│ 后端 :8100      │
│ 智能面 :8000   │  人群/   │ WS 弹幕 / 文章  │  文章索引 │ 叙事 / 项目矩阵 │
└───────┬────────┘  媒体   └────────┬────────┘  聚合    └─────────────────┘
        │                           │
        └─────────── uni-app 移动端 ┘（H5 / Android APK）
                          │
        ┌─────────────────┼──────────────────┐
        ▼                 ▼                  ▼
   MySQL :13306      Redis :6379        MinIO :9005
   （四库隔离）       （键空间隔离）      （四桶隔离）
   agenthub/blog/    agenthub:*/blog:*/  agenthub/blog-media/
   agenthub_sso      agenthub:sso:*/     sso-media/portal-media
                     portal:*
```

**统一入口链路**：浏览器 → 业务系统 `/auth/oidc/login` → SSO 授权页（授权码 + PKCE S256）→ 回调换 token → 一次性 Redis ticket → 前端用 ticket 换本地 JWT。token 不出现在 URL 与日志中。

**资料同步链路**：SSO 改昵称/头像 → 发布 Redis 频道 `agenthub:sso:profile:changed` → 三个业务系统订阅并按 `sub` 刷新本地用户镜像/会话快照，消息丢失由下次 OIDC 登录兜底。**各业务系统禁止本地改资料/密码，统一在身份中心维护。**

---

## 二、各系统技术点与功能实现

### 2.1 Agent 工作台 `projects/agent/`

三端协作的 Agent 平台：**Vue 3 Web → Spring Boot 控制面 → Python FastAPI 智能面**。

| 层 | 技术栈 | 职责 |
|---|---|---|
| 控制面 | Spring Boot 3.5.4 / Java 21 / MyBatis-Plus / Flyway / JJWT / MinIO / ip2region / PDFBox | 认证鉴权、业务编排、数据落库、SSE 转发 |
| 智能面 | Python ≥3.11 / FastAPI / langgraph / httpx / bm25s + jieba / pymupdf / RapidOCR / MCP SDK | 模型路由、多智能体编排、RAG 召回、MCP 调用 |
| Web | Vue 3.5 + TS 5.7 + Vite 6.3 + Pinia + Element Plus + ECharts + markdown-it | 会话、知识库、工作流、工具、看板等界面 |

**核心功能实现**
- **认证**：无状态 Spring Security + `JwtAuthFilter`，同时支持 JWT 与 `agt_pat_` 个人访问令牌；access 15m / refresh 7d，黑名单与单会话互踢存 Redis；登录失败 5 次锁 15 分钟；密码走 `AH1.` RSA 加密传输；新设备邮件验证码挑战。
- **OIDC RP**：`/auth/oidc/login` 跳身份中心，回调换码后生成一次性 Redis ticket，前端凭 ticket 换令牌。
- **SSE 对话流**：`POST /api/v1/conversations/{id}/messages/stream` 返回 `SseEmitter`，事件含 `start / route / memory / token / citation / tool_call / tool_result / workspace_change / usage / error / done`；帧 id 单调递增支持幂等重放，`ping` 注释心跳。
- **RAG**：Java 管理知识库/文档/切片/入库任务状态（pending→parsing→chunking→embedding→indexing→ready），PDF 文本层用 PDFBox，扫描件交给 Python RapidOCR；智能面用 Qdrant 稠密检索（BGE-M3）+ bm25s 稀疏检索 + RRF 融合 + BGE Reranker 重排，含查询改写与实体图谱。
- **工作流与工具**：DAG 校验、版本发布、运行/重跑，Python 侧执行并写运行记录；工具中心含权限申请/审批、调用审计、MCP Server 与市场。
- **稳定性**：分级限流（auth/read/write/chat/upload/debug/eval/admin）、`X-Request-Id` 幂等、TraceId、智能面 30s 健康探测与熔断（连续 3 次 down 打开 30s）。

文档：[`./agent/`](./agent/)（需求 / PRD / 架构 / RAG 详设 / 接口契约 / 前端设计 / 部署）

---

### 2.2 个人博客 `projects/blog/`

Spring Boot 3.5.4 + Java 21 + MyBatis-Plus + Flyway（V1–V15）+ MySQL `blog` + Redis + MinIO `blog-media`。前端主开发为 `web-next/`，旧的 `web/` 是保留的 Astro 静态站。

**核心功能实现**
- **OIDC 登录**：发现文档 → 授权码 + PKCE S256 → JWKS RSA 验 `id_token`（校验 iss/aud/exp/nonce，JWKS 缓存 10 分钟）；`silent=1` 走 `prompt=none` 静默探测；state/verifier/nonce 存 Redis；回调同步用户镜像并签发博客自有 JWT（access 30m / refresh 7d），票据一次性换令牌。App 端另有 `/api/auth/session`。
- **内容模块**：文章与投稿（草稿/发布/审核/构建期快照）、动态（评论/点赞/关注，支持 `X-Visitor-Id` 匿名访客）、食记（地点/打卡/想去/相册）、音乐与歌单（上传审核、播放打点）、每日打卡、壁纸与可编辑站点页。
- **留言墙/弹幕**：发送走 REST（复用限流与敏感词过滤、落库），`WS /blog/v1/barrage/ws` 只读推送——连上先发最近 50 条快照，新消息广播，25s 心跳；前端指数退避重连 + watchdog，WS 断开回退 REST。
- **天气**：`/blog/v1/weather` 代理 `wttr.in`（免 key），内置 50+ 中国城市坐标表，按坐标缓存 10 分钟，外站抖动返回旧缓存。
- **媒体库**：独立桶 `blog-media`，私有读、统一经 `/blog/v1/media/**` 代理输出；key 为 `<前缀>/yyyy/MM/<UUID><ext>`，前缀按 moments/music/covers/wallpapers/food/articles 分类；类型与大小白名单，支持 HTTP Range 流式播放，长缓存 + `nosniff`。
- **前端**：`web-next` 为 Vue 3.5 + Vite 6.3 + TS 5.8 + Element Plus + ECharts + marked；沿用 `components/islands/` 目录命名但已是纯 SPA（播放器/主题/令牌用 composable 单例，全局音频实例保证跨路由连续播放）；文章用 `import.meta.glob` 构建期内联种子，运行时 5s 超时回退并后台静默刷新。

文档：[`./blog/`](./blog/)（总览 / 目标 / 内容模型 / 信息架构 / 技术架构 / 视觉 / 阅读体验 / 动效 / SEO / 上线清单 / 写作流程）

---

### 2.3 统一身份中心 `projects/sso/`

OIDC Provider，端口 8070。Spring Boot 3.5.4 + Java 21 + MyBatis-Plus + JJWT + MinIO，独立库 `agenthub_sso`、独立 Redis 键空间 `agenthub:sso:*`，Flyway V1–V5。**刻意只引入 `spring-security-crypto`（取 BCrypt），不引入完整 Spring Security，避免默认表单登录干扰 OIDC 端点。**

**核心功能实现**
- **OIDC Provider**：`/.well-known/openid-configuration` + `/oidc/jwks`；授权码 + PKCE（仅 S256），授权码 60s 一次性且 Redis `getAndDelete` 原子消费；`prompt=none/login` 控制静默与强制登录；access/id/refresh 全 RS256，`id_token` 携带 `auth_time/azp/sid/nonce/name/picture/role/updated_at`。签名密钥支持外部 PKCS#8 注入，否则启动生成 RSA-2048 写 Redis 复用，`kid` 取公钥 DER 的 SHA-256 前 8 字节。
- **客户端治理**：配置为唯一事实来源，启动时幂等同步；新站点默认 `pending` 待审批；`require_grant` 切换管理员授权制 / 用户自助确认；`redirect_uri` 白名单校验。
- **账号体系**：注册/登录/找回密码、邮件验证码（Redis 10 分钟、60s 冷却、错 5 次作废，注册与重置命名空间隔离）；密码 8–64 位字母+数字，前端 RSA 分段加密；找回密码对不存在的邮箱也返回 ok，防账号枚举；改密踢其他设备、重置密码全部下线。
- **头像**：MinIO 私有桶 `sso-media`，键 `avatars/{userId}/{uuid}.{ext}`；对外经 `/files/avatars/**` 公开读取供各站渲染 `picture`，路径段正则校验防穿越，换头像删旧对象。
- **会话与同步**：Cookie `ah_sso` 只放随机 sid（HttpOnly + SameSite=Lax + 条件 Secure），Redis 滑动续期 8h；账号中心展示 `sha256(sid)` 前缀支持按设备下线；`/api/**` 写请求做同源校验；资料变更通过 Redis Pub/Sub 广播给各业务系统。
- **前端**：Vue 3.5 + Vite 5.4 + TS，`npm run build` 产物写入 `backend/src/main/resources/static`，生产单进程同源；dev 8071 代理到 8070。

文档：`projects/sso/README.md`；跨站身份约定见 [`../ecosystem/docs/身份契约.md`](../ecosystem/docs/身份契约.md)

---

### 2.4 生态门户 `projects/portal/`

Spring Boot 3.5.4 + Java 21，端口 8100。**无 MySQL 数据源**——内容权威源是 MinIO + 本地文件镜像，Redis 只做会话与 OIDC 状态。前端 Vue 3.5 + Vite 6.3 + TS + `motion-v` + `lenis`。

**核心功能实现**
- **站点叙事**：`meta/site.yml` 存 MinIO，解析为 `SiteContent`（site / hero / now / stack / timeline / contact / about / story），媒体字段统一 `MediaRef`；保存后 volatile 缓存立即热生效；本地 `data/portal/site.yml` 只作迁移源与灾备镜像，MinIO 故障时回退只读。
- **项目矩阵**：MinIO `meta/projects/*.json` 为事实来源，首次启动从本地或 classpath 种子灌入并写初始化标记；每 60s 检查重载；排序 featured → order → year，公开接口过滤 hidden 与 infra 类。
- **文章聚合**：`BlogFeedClient` 只读调博客公开索引（connect 2s / read 3s）；5 分钟缓存 + 单飞，失败 24h 内用 stale，再失败回退打包快照；返回 `source=live/cache/stale/snapshot` 供观测。
- **媒体库**：分片上传（5MB/片，最多 2000 片）、Thumbnailator 生成 `thumb/sm/md` 变体与 `srcset`、主色提取；sidecar 元数据存 `meta/media/*.json`；删除时扫描站点与项目引用，被引用返回 `409 MEDIA_IN_USE`，回收站 24h 定时清理。
- **OIDC RP**：标准授权码 + PKCE S256 + 手写 `SHA256withRSA` 验签（JWKS 按 kid 缓存 10 分钟）；门户无本地用户表，会话存 `portal:sid:*`；`ProfileSyncService` 订阅资料变更广播刷新会话快照。
- **外链运行时配置**：`GET /portal/v1/links` 下发 `{agentUrl, blogUrl, ssoUrl}`，由 `PORTAL_AGENT_URL` / `PORTAL_BLOG_URL` / `PORTAL_SSO_URL` 控制；manifest 中的 localhost 种子 URL 也按项目 id 覆盖。未配置则隐藏入口，避免线上跳到访客本机 localhost。

文档：[`./portal/`](./portal/)（总览 / 需求 / 信息架构 / 视觉 / 技术架构 / 接口契约 / 统一身份接入 / 实施验收）

---

### 2.5 移动端 `projects/agent-uniapp/`

uni-app（Vue 3.4）+ jsencrypt + marked + vue-i18n，一套代码构建 H5 与 Android APK（HBuilderX 云打包）。复用博客的社交/食记/音乐接口与 Agent 的对话能力，生产地址通过 `.env.production` 的 `VITE_*` 注入。详见 [`./mobile/`](./mobile/)（移动端适配规范 / uni-app 客户端与 APK 打包 / 客户端选型对比）。

---

## 三、跨系统机制速查

| 机制 | 实现 | 关键点 |
|---|---|---|
| 单点登录 | SSO OIDC Provider，三业务系统均为 RP | 授权码 + PKCE S256 + RS256 JWKS；一次性 ticket 换本地令牌 |
| 资料同步 | Redis 频道 `agenthub:sso:profile:changed` | 昵称/头像显式覆盖（含清空）；各业务系统禁止本地改资料与密码 |
| 存储隔离 | MinIO 四桶：`agenthub` / `blog-media` / `sso-media` / `portal-media` | 均私有读，经各自 `/media` 或 `/files` 代理输出，支持 Range |
| 缓存隔离 | Redis 键前缀：`agenthub:*` / `blog:*` / `agenthub:sso:*` / `portal:*` | 会话、OIDC state、限流、验证码、资料广播 |
| 外链配置 | 运行时接口下发，不烘焙进前端包 | Agent 用 `/system/config`，Portal 用 `/portal/v1/links` |
| 实时能力 | Agent SSE 对话流 / 工作流流；博客弹幕 WebSocket | Nginx 需关 SSE 缓冲、配 WS `Upgrade` 头 |
| 统一响应 | 各系统 `Result{code,message,data,traceId,timestamp}` | 错误码以 `../contracts/` 为准 |

---

## 四、端口一览

| 服务 | 端口 | 说明 |
|---|---|---|
| SSO 后端 + 静态页 | 8070 | 身份中心，前端已打进 jar；dev 前端 8071 |
| Agent Web / 控制面 / 智能面 | 5173 / 8080 / 8000 | 浏览器 / `/api/v1` / 内部 `/internal/v1` |
| 博客 Web / 后端 | 4324 / 8090 | 浏览器 / `/blog/v1`（旧 Astro dev 4321） |
| 门户 Web / 后端 | 4334 / 8100 | 浏览器 / `/portal/v1` |
| MySQL / Redis / MinIO / Qdrant | 13306 / 6379 / 9005 / 6333 | 共享基础设施 |

本地一键启动、停止与最新构建包见 [`../dev-crafrstart/README.md`](../dev-crafrstart/README.md)；生产 Nginx 配置见 `../deploy/`。

---

## 五、文档索引

| 项目 | 说明 | 状态 |
|---|---|---|
| [agent/](./agent/) | Agent 工作台（Java 后端 + Vue 前端 + Python 智能面），已接入统一登录 | 阶段性收尾，持续维护 |
| [blog/](./blog/) | 个人博客（Vue 3 SPA + Spring Boot），文章 / 动态 / 食记 / 音乐 / 打卡 / 管理台 / 天气 / SSO 已上线 | 功能完整，本地运行中 |
| sso/ | 统一身份中心（OIDC Provider，8070），博客与 Agent 均已接入 | v1 已落地 |
| [portal/](./portal/) | 生态门户（项目矩阵 / 项目详情 / 生态关系图 / 动态 / 实验室 / 文章索引 / 关于 / SSO 登录态 / 后台媒体库与叙事编排） | M1–M6 已跑通（8100 / 4334，SSO 8070），含 MinIO 媒体资产、图片变体、使用位置保护与启动脚本 |
| [mobile/](./mobile/) | uni-app 移动端适配与 APK 打包规范 | 按需维护 |

## 六、分层规则

- 跨项目规范（设计令牌、身份契约、子域规划、ADR）不在本目录，见 `../ecosystem/docs/`
- 项目文档按段位编号：`0x` 概览 / `1x` 需求 / `2x` 设计 / `3x` 实施 / `4x` 记录 / `9x` 归档
- 接口字段与错误码以 `../contracts/agent/`（Agent）、`../contracts/portal/`（门户）为准，文档只写设计意图，不复制全表
- 文档状态三档：draft / active / frozen；归档须标注替代文档

> 完整结构说明见 `../ecosystem/reports/workspace-docs-and-blog-design.html`
