# AgentHub 门户：媒体资产与叙事系统设计

> 版本：1.0　日期：2026-11-25　范围：`projects/portal`（Spring Boot 3.5 + Vue 3）
> 目标：把「媒体库」从文件列表升级为「可治理的内容资产」，并让素材真正进入门面与叙事页面。

---

## 0. 结论先行（TL;DR）

现在的媒体库只解决「存」，没有解决「用」：

- `SiteContent` 里没有任何媒体字段，首屏、关于页全是纯文本；
- `ProjectManifest` 只有 `cover` 字符串和 `gallery[].url` 字符串，绕过了媒体库；
- 上传后的素材只能「复制地址」，靠人肉粘贴，alt、焦点、版权、引用关系全部丢失；
- 删除素材不会提示被谁引用，前台直接裂图。

本次设计给出四层闭环：

1. **资产层**：媒体有 ID、元数据（alt / 说明 / 版权 / 标签 / 集合 / 焦点）、多尺寸变体、回收站；
2. **引用层**：内容里存 `MediaRef`（资产 ID + 展示语义），不再散落 URL；保存时校验引用、解析出可直接渲染的 `ResolvedMedia`；
3. **叙事层**：站点与项目支持块式叙事（图文、全幅图、图库、视频、引言、数据、CTA），素材有明确落点；
4. **治理层**：使用位置追踪、被引用禁止删除、替换不换地址、操作审计。

推荐分期：**P0 打通「上传 → 选图 → 上墙」闭环**，P1 做叙事块编辑器，P2 做资产治理与检索，P3 做智能化。本文第 13 节给出可验收的阶段清单。

---

## 1. 现状诊断（基于当前代码）

| 位置 | 现状 | 问题 |
| --- | --- | --- |
| [SiteContent.java](file:///d:/order/springboot/AgengtProject/projects/portal/backend/src/main/java/com/agenthub/portal/content/SiteContent.java) | `site / hero / now / stack / timeline / contact / aboutMarkdown`，全是文本 | 首屏没有主视觉，关于页不能配图 |
| [ProjectManifest.java](file:///d:/order/springboot/AgengtProject/projects/portal/backend/src/main/java/com/agenthub/portal/project/ProjectManifest.java) | `cover: String`、`gallery: List<MediaItem{type,url,caption}>` | 存的是裸 URL，无法关联资产、无法取 alt/焦点/尺寸 |
| [PortalMediaService.java](file:///d:/order/springboot/AgengtProject/projects/portal/backend/src/main/java/com/agenthub/portal/media/PortalMediaService.java) | 上传只存原文件，命名 `portal/yyyy/MM/uuid.ext` | 无元数据、无缩略图、无去重、无尺寸信息 |
| [AdminMediaPanel.vue](file:///d:/order/springboot/AgengtProject/projects/portal/web/src/components/admin/AdminMediaPanel.vue) | 网格 + 复制地址 + 删除 | 没有搜索、详情、批量、使用位置、回收站 |
| [MediaPicker.vue](file:///d:/order/springboot/AgengtProject/projects/portal/web/src/components/admin/MediaPicker.vue) | 平铺列表，点一下返回 URL | 不能搜索、不能上传、不能多选、不校验比例与分辨率 |
| [MediaPicker.vue](file:///d:/order/springboot/AgengtProject/projects/portal/web/src/components/admin/MediaPicker.vue) 的调用方 [SchemaNode.vue](file:///d:/order/springboot/AgengtProject/projects/portal/web/src/components/admin/SchemaNode.vue) | 选择后只写回一个 URL 字符串 | 表单里看不到缩略图、alt、焦点 |
| 内容存储 | `meta/site.yml`、`meta/projects/*.json` 在 MinIO（上一轮已完成） | 媒体元数据也应落 MinIO，保持一致 |

**结论**：不是「加几个字段」，而是要引入「资产 + 引用 + 叙事块」三层模型，并把编辑器、选择器、渲染组件一起补齐。

---

## 2. 设计目标与原则

### 2.1 目标

1. 上传的每张图/每段视频都能在 **3 次点击内**插入首页、关于页或项目页，无需写代码、无需粘 URL。
2. 任何素材都能回答三个问题：**它是谁（元数据）、被谁用（引用）、删了会怎样（影响面）**。
3. 前台图片自动多尺寸/多格式、带宽高、首屏优先、其余懒加载，视觉不跳。
4. 新增叙事内容（新章节、新故事线）只加数据与块类型，不改页面骨架。
5. 媒体不可用（MinIO 故障）时前台降级为占位色块，不裂版；后台明确报错。

### 2.2 原则

| 原则 | 落地方式 |
| --- | --- |
| 素材即内容 | 媒体有独立元数据文档，不是附属于某个页面的文件 |
| 引用而非复制 | 内容存 `assetId`，由服务端解析出 URL / 尺寸 / srcset |
| 叙事优先，不堆样式 | 块模型只描述语义（图文、图库、引言），排版由前端设计系统决定 |
| 保存即校验 | 引用不存在、alt 缺失、比例不符、分辨率过低，保存时给出明确结果 |
| 删除可逆、引用受保护 | 软删除进回收站；被引用素材禁止彻底删除，可「替换后再删」 |
| 兼容存量 | 旧 URL 字符串继续可用，迁移脚本一次性升级为引用 |
| 性能内建 | 上传即生成变体，渲染组件默认 `srcset` + `loading` 策略 |

### 2.3 非目标（本期不做）

多租户、完整 DAM 审批流、AI 自动打标/以图搜图、视频转码集群、独立 CDN 域名。数据模型为这些预留字段，但不实现。

---

## 3. 总体信息架构

```
┌────────────────────────────── 后台 ──────────────────────────────┐
│ 概览 │ 站点内容 │ 叙事编排 │ 项目 │ 媒体库                        │
└──────┬────────────┬────────────┬──────────┬──────────────────────┘
       │            │            │          │
       │      ┌─────┴─────┐ ┌────┴────┐ ┌───┴──────────────────┐
       │      │ Hero 主视觉│ │ Hero 块 │ │ 集合 / 标签 / 搜索    │
       │      │ Logo/OG   │ │ 图文块  │ │ 网格 / 列表           │
       │      │ 近况配图   │ │ 图库块  │ │ 详情抽屉（元数据）    │
       │      └───────────┘ │ 视频块  │ │ 使用位置 / 回收站     │
       │                    │ 引言/数据│ └──────────────────────┘
       │                    └─────────┘
       └──────────── 统一「媒体字段」组件 ←──────┘
                          │
                    MediaRef（assetId + alt + focal）
                          │
                  ┌───────┴────────┐
                  │ 内容文档（MinIO）│
                  │ meta/site.yml   │
                  │ meta/projects/* │
                  └───────┬────────┘
                          │ 服务端解析
                  ┌───────┴────────┐
                  │ ResolvedMedia  │
                  │ url / srcset   │
                  │ 宽高 / 主色     │
                  └───────┬────────┘
                          │
                  ┌───────┴────────┐
                  │ PortalImage 组件│
                  │ 响应式 / LCP   │
                  └────────────────┘
```

关键点：**媒体库与内容编辑不是两个孤岛**，所有放置素材的入口都复用同一个「媒体字段」与「选择器」。

---

## 4. 数据模型

### 4.1 媒体资产 `MediaAsset`

存储于 MinIO sidecar：`meta/media/{assetId}.json`（与 `meta/site.yml` 同一套 `MinioContentStore`）。

```json
{
  "id": "01JB8Q7K3M9X2R5T7V0W1Y2Z3A",
  "status": "active",
  "kind": "image",
  "original": {
    "key": "portal/2026/11/9f2c1d7a-workbench.jpg",
    "filename": "workbench.jpg",
    "contentType": "image/jpeg",
    "bytes": 1843200,
    "width": 2400,
    "height": 1600,
    "sha256": "9f2c1d7a...",
    "uploadedAt": "2026-11-25T10:12:31Z",
    "uploadedBy": "zengwenqi",
    "source": "upload"
  },
  "meta": {
    "title": "工作台俯拍",
    "alt": "深色桌面上的双屏工作台，右侧屏幕是 AgentHub 控制台",
    "caption": "2026 年工作台",
    "credit": "摄影 / 曾文琪",
    "license": "own",
    "tags": ["工作台", "硬件", "2026"],
    "collectionId": "studio",
    "focal": { "x": 0.62, "y": 0.38 },
    "dominant": "#1b1c22",
    "blurhash": "L6PZfSjE.AyE_3t7t7R**0o#DgR4"
  },
  "variants": [
    { "preset": "thumb", "key": "portal/variants/01JB.../thumb.webp", "width": 320, "height": 213, "format": "webp", "bytes": 14200 },
    { "preset": "sm",    "key": "portal/variants/01JB.../sm.webp",    "width": 640, "height": 427, "format": "webp", "bytes": 48200 },
    { "preset": "md",    "key": "portal/variants/01JB.../md.webp",    "width": 1280, "height": 853, "format": "webp", "bytes": 138000 }
  ],
  "video": null
}
```

- `status`：`active` / `trashed` / `processing`（变体生成中）。
- `kind`：`image` / `video`（预留 `file`）。
- 视频额外字段：`durationMs`、`posterAssetId`、`width/height`、`hasAudio`。
- 资产 ID 使用 ULID（时间有序、URL 友好、无需数据库自增）。

### 4.2 内容引用 `MediaRef`

内容文档里存引用，不存裸 URL：

```java
public record MediaRef(
        String asset,        // 资产 ID，新数据必填
        String url,          // 兼容旧数据；asset 为空时直接使用
        String alt,          // 图片替代文本；装饰图可为空但必须显式 decorative=true
        String caption,      // 展示说明
        String credit,       // 版权/摄影署名
        Focal focal,         // 焦点，0~1
        String ratio,        // 建议比例：16:9 / 4:3 / 1:1 / 3:4 / 21:9 / free
        Boolean decorative   // 纯装饰图，跳过 alt 校验
) {
    public record Focal(Double x, Double y) {}
}
```

YAML 形态（编辑器生成，人可读）：

```yaml
hero:
  image:
    asset: 01JB8Q7K3M9X2R5T7V0W1Y2Z3A
    alt: 深色桌面上的双屏工作台
    focal: { x: 0.62, y: 0.38 }
    ratio: "16:9"
```

服务端读取时解析为 `ResolvedMedia` 再返回给前台：

```java
public record ResolvedMedia(
        String asset, String url, String alt, String caption, String credit,
        int width, int height, Focal focal, String ratio,
        String dominant, String blurhash,
        List<Src> srcset, boolean legacy) {
    public record Src(String url, int width, String format) {}
}
```

这样前台只拿到「能直接渲染的数据」，后台只维护「语义引用」，职责清晰。

### 4.3 叙事块 `StoryBlock`

站点（关于页）与项目（案例页）共用同一套块模型：

```java
public record StoryBlock(
        String id,            // 块 ID，用于锚点与使用位置追踪
        String type,          // 见下表
        String title,
        String text,          // Markdown
        MediaRef media,       // 单图/单视频
        List<MediaRef> items, // 图库
        String layout,        // contained / full / left / right / grid / carousel
        String tone,          // normal / muted / accent
        List<Stat> stats,
        String url,           // cta / embed
        String source         // quote 出处
) {}
```

| 类型 | 名称 | 用途 | 必填 | 关键约束 |
| --- | --- | --- | --- | --- |
| `text` | 文本 | 一段 Markdown 叙事 | `text` | 800 字以内 |
| `image` | 单图 | 全幅/容器内大图 | `media` | 必须有 alt；可配 caption/credit |
| `imageText` | 图文 | 左图右文/右图左文 | `media` + `title` + `text` | `layout: left/right` |
| `gallery` | 图库 | 2–9 张 | `items` | 少于 2 张退化为单图 |
| `video` | 视频 | 视频 + 封面 | `media` | 需 poster；默认静音循环可选 |
| `quote` | 引言 | 一句话观点 | `text` | 可配 `source` |
| `stats` | 数据 | 2–4 组数字 | `stats` | value/label |
| `cta` | 行动 | 引导按钮 | `title` + `url` | 站内或 http(s) |
| `divider` | 分隔 | 视觉换气 | — | 无内容 |
| `embed` | 外链嵌入 | 可选，P2 | `url` | 仅白名单域名 |

约束：单页最多 30 块；`imageText` 相邻两块自动交替左右，避免连续同侧。

### 4.4 站点内容扩展

```diff
 public record SiteContent(
     SiteInfo site,
     Hero hero,
     Now now,
     List<StackGroup> stack,
     List<TimelineItem> timeline,
     List<Contact> contact,
-    String aboutMarkdown
+    String aboutMarkdown,          // 兼容保留：story 为空时回退渲染
+    List<StoryBlock> story         // 新增：关于页叙事
 ) {}

 public record SiteInfo(
     String name, String owner, String title, String description,
+    MediaRef logo,                 // 页头 Logo（无则用文字）
+    MediaRef ogImage,              // 社交分享图（1200×630）
+    MediaRef favicon               // 可选
 ) {}

 public record Hero(
     String eyebrow, String title, String subtitle,
     Cta primaryCta, Cta secondaryCta,
+    MediaRef image,                // 主视觉（桌面右侧/背景）
+    MediaRef portrait,             // 人物照（首页近况卡或关于页）
+    String imageLayout             // split / backdrop / none
 ) {}

 public record Now(
     String status, String main, String recent, String next, String updatedAt,
+    MediaRef image                 // 近况卡配图（可选）
 ) {}
```

### 4.5 项目清单扩展

```diff
 public record ProjectManifest(
     ...
-    String cover,
+    MediaRef cover,
     ...
-    List<MediaItem> gallery
+    List<GalleryItem> gallery,
+    List<StoryBlock> story          // 案例叙事（可选）
 ) {}

-public record MediaItem(String type, String url, String caption) {}
+public record GalleryItem(MediaRef media, String caption, String credit, String layout) {}
```

兼容：`cover` 若为纯字符串，Jackson 反序列化到 `MediaRef(url=...)`；输出时统一为对象，前端只认 `MediaRef`。`gallery` 同理，旧 `type` 由扩展名推断。

### 4.6 集合、标签与回收站

- 集合（Collection）：`meta/media/collections.json`
  ```json
  [{ "id": "studio", "name": "工作台", "order": 10, "createdAt": "..." }]
  ```
  单一归属，便于「按项目/主题归档」。
- 标签：多对多，存在资产 `meta.tags`，列表接口聚合 facets。
- 回收站：`status=trashed` + `trashedAt`，默认 30 天保留；彻底删除需二次确认且无引用。
- 审计：`meta/media/audit.ndjson` 追加写入（时间、操作者、动作、资产、影响）。

---

## 5. 存储设计

### 5.1 MinIO 布局

```
portal-media/
├── portal/2026/11/<sha-prefix>-<slug>.jpg       # 原图（保留现有前缀）
├── portal/variants/<assetId>/<preset>.<ext>     # 变体（与媒体同域，走同一代理）
├── meta/site.yml                                # 站点内容（已有）
├── meta/projects/*.json                         # 项目清单（已有）
└── meta/media/
    ├── <assetId>.json                           # 资产元数据 sidecar
    ├── collections.json                         # 集合
    └── audit.ndjson                             # 审计流水
```

- 媒体与内容仍分前缀：`portal/` 是二进制，`meta/` 是文本，媒体列表不会混入 YAML/JSON。
- sidecar 复用 `MinioContentStore`，与站点内容同一套「MinIO 为事实来源 + 本地镜像」策略。
- 本地 `data/portal/media/` 只做灾备镜像，不参与在线读取（与现有内容策略一致）。

### 5.2 变体规格

| preset | 目标宽 | 用途 | 生成格式 |
| --- | --- | --- | --- |
| `thumb` | 320 | 后台网格、选择器 | 原格式 + webp |
| `sm` | 640 | 手机卡片、图库 | 原格式 + webp |
| `md` | 1280 | 正文、平板 | 原格式 + webp |
| `lg` | 1920 | 详情页、桌面 | 原格式 + webp |
| `xl` | 2560 | 首屏 2x | 原格式 + webp |
| `og` | 1200×630 | 分享图（服务端裁剪） | jpg |

- 只放大不缩小：原图宽度小于目标宽时跳过该档。
- 视频生成 `poster`（若环境有 ffmpeg）；无 ffmpeg 时要求用户指定封面，或使用主色占位。
- 变体失败不阻塞上传：保留原图，资产 `status=active`，`variants` 缺档，后台显示「降级」提示。

### 5.3 文件命名与缓存

- 原图：`<sha256 前 8 位>-<slug>.<ext>`，内容寻址，可长缓存。
- 变体路径含 `assetId`，资产替换时生成新 `assetId` 或加 `?v=`，避免旧缓存。
- 响应头：`Cache-Control: public, max-age=31536000, immutable`（现有 `PortalMediaController` 已具备）。
- 公开访问继续走 `/portal/v1/media/**`，支持 Range 播放，不暴露 MinIO 地址。

---

## 6. 后端能力设计

### 6.1 API 契约

**后台媒体**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/portal/v1/admin/media?status=&kind=&q=&tag=&collection=&sort=recent&page=1&size=48` | 分页列表 + facets（集合、标签、计数） |
| `POST` | `/portal/v1/admin/media` | 多文件上传（`files[]`，可带 `collectionId`、`tags`） |
| `GET` | `/portal/v1/admin/media/{id}` | 详情（含变体、使用位置可选 `?usage=true`） |
| `PATCH` | `/portal/v1/admin/media/{id}` | 更新元数据（title/alt/caption/credit/license/tags/collection/focal） |
| `POST` | `/portal/v1/admin/media/{id}/replace` | 替换文件（保留 ID 与引用，生成新变体） |
| `GET` | `/portal/v1/admin/media/{id}/usage` | 使用位置列表 |
| `DELETE` | `/portal/v1/admin/media/{id}` | 移入回收站 |
| `POST` | `/portal/v1/admin/media/{id}/restore` | 从回收站恢复 |
| `DELETE` | `/portal/v1/admin/media/{id}/purge` | 彻底删除；有引用返回 `409 MEDIA_IN_USE` + 列表 |
| `GET/POST/PATCH/DELETE` | `/portal/v1/admin/media/collections` | 集合管理 |

**公开**

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/portal/v1/media/{key}` | 原图/变体，支持 Range、长缓存（已有） |
| `GET` | `/portal/v1/site` | 返回解析后的 `ResolvedMedia`，前端零拼装 |
| `GET` | `/portal/v1/projects/{id}` | 同上，cover/gallery/story 均已解析 |

**内容保存的返回结构**（新增 `warnings`，不破坏现有 `Result.ok`）：

```json
{
  "code": 0,
  "data": { "...": "保存后的内容" },
  "warnings": [
    { "path": "hero.image", "code": "ALT_MISSING", "message": "首屏主视觉缺少 alt 文本" },
    { "path": "story[2].media", "code": "LOW_RESOLUTION", "message": "建议宽度不低于 1600px，当前 1200px" }
  ]
}
```

### 6.2 校验规则

| 场景 | 级别 | 行为 |
| --- | --- | --- |
| `asset` 不存在或已删除 | 错误 | 400，拒绝保存 |
| 引用的是视频但字段要求图片 | 错误 | 400 |
| `alt` 为空且未标记 decorative | 警告 | 保存成功，后台展示黄标，前台渲染 `alt=""` |
| 首屏/OG 分辨率不足 | 警告 | 提示建议尺寸 |
| `ratio` 与实际裁切需求不符 | 提示 | 编辑器内提示，不阻断 |
| 图库超过 12 项 / 叙事块超过 30 | 错误 | 400 |
| 标题、正文超长 | 错误 | 400（沿用现有长度约束） |

### 6.3 引用解析与使用位置

- 保存内容后重建内存索引：`assetId -> List<UsageRef>`。
  - `UsageRef { kind: site|project|page, label: "站点 · 首屏主视觉", path: ["hero","image"], blockId? , projectId? }`
- 索引在内容加载/保存时构建，规模小（<200 资产、<100 项目），无需落库。
- 删除判断直接查索引；返回给后台的可读标签由后端生成，前端只渲染。
- 素材替换（replace）不改 ID，所有引用自动生效，这是「不换地址」的关键。

### 6.4 图片处理

- 依赖：`net.coobird:thumbnailator`（缩放、裁剪）+ `com.github.usefulness:webp-imageio`（WebP 编码）+ JDK `ImageIO`（尺寸、主色）。
- 主色：缩放到 1×1 或取量化众数；blurhash 可选依赖 `io.trbl:blurhash`，失败则只返回主色。
- 处理流程（同步，10MB 上限内可接受）：
  1. 读字节 → SHA-256 → 查重；
  2. 写原图；
  3. 读宽高、主色；
  4. 生成 4–5 档变体（跳过放大档）；
  5. 写 sidecar；
  6. 返回资产。
- 若耗时超过 2 秒：先返回 `status=processing`，后台轮询详情；变体完成后置 `active`。P0 可先同步实现，接口保持兼容。

### 6.5 迁移

一次性、可重入、默认 dry-run：

1. 扫描 `site.hero.*`、项目 `cover`、`gallery[].url`、`aboutMarkdown` 中的站内媒体 URL；
2. 按 URL 反查资产 key → assetId；找不到则创建「孤儿资产」记录（仅元数据，指向现有对象）；
3. 重写为 `MediaRef`，写回 MinIO；生成变更报告（数量、失败项）；
4. 保留 `aboutMarkdown` 原值，`story` 为空时前台继续渲染 Markdown。

---

## 7. 后台 UI 设计

### 7.1 导航与信息架构

保留现有四个 tab（概览 / 站点内容 / 项目 / 媒体库），新增 **叙事编排**：

```
概览 │ 站点内容 │ 叙事编排 │ 项目 │ 媒体库
```

- 站点内容：站点信息、首屏、近况、技术栈、时间线、联系方式；
- 叙事编排：关于页故事线（块编辑器），后续可扩展为项目故事；
- 媒体库：资产治理。

### 7.2 媒体库：三栏工作台

```
┌──────────────────────────────────────────────────────────────────────────────┐
│ 媒体库                                        [搜索 /]      [上传文件 ↑]      │
├──────────────┬───────────────────────────────────────────┬───────────────────┤
│ 集合          │ 全部 128 · 图片 112 · 视频 16             │  工作台俯拍        │
│ ● 全部       │ [图片][视频]  排序:最近 ▾   网格/列表     │  ┌─────────────┐  │
│ ○ 工作台 32  │ ┌──────┐ ┌──────┐ ┌──────┐ ┌──────┐      │  │   预览 4:3   │  │
│ ○ 品牌 14    │ │ 图1  │ │ 图2  │ │ 图3  │ │ 图4  │      │  └─────────────┘  │
│ ○ 项目 41    │ └──────┘ └──────┘ └──────┘ └──────┘      │  标题  [__________]│
│ ○ 未归类 8   │ ┌──────┐ ┌──────┐ ┌──────┐               │  alt*  [__________]│
│              │ │ 图5  │ │ 图6  │ │ 视频 │               │  说明  [__________]│
│ + 新建集合    │ └──────┘ └──────┘ └──────┘               │  署名  [__________]│
│              │                                           │  标签  [#工作台][+]│
│ 标签          │  已选 2 项  [加入集合] [移入回收站]       │  集合  [工作台 ▾]  │
│ #工作台 12    │                                           │  焦点  [编辑 ›]    │
│ #2026 9      │                                           │  使用位置 3 处 ›   │
│              │                                           │  ─────────────    │
│ 回收站 5 ›    │                                           │  [替换文件] [删除] │
└──────────────┴───────────────────────────────────────────┴───────────────────┘
```

**交互细节**

- 搜索：`/` 聚焦，300ms 防抖；支持文件名、标题、alt、标签、集合名。
- 上传：拖拽任意位置出现全屏虚线投放层；多文件顺序上传，单文件进度条；按 SHA-256 提示「已存在，复用 / 仍要上传」。
- 卡片：16:10 缩略图；右上角复选框；悬停显示「设为封面 / 复制地址 / 详情」；角标显示视频时长、`alt 缺失`、`被引用 N 次`。
- 键盘：方向键移动焦点，`Enter` 打开详情，`Delete` 移入回收站（需确认），`Esc` 清空选择。
- 批量：选中后底部浮条出现，支持加入集合、加标签、移入回收站。
- 空状态：分「还没上传」「搜索无结果」「回收站为空」三种文案 + 上传入口。
- 响应式：≥1440 三栏；1024–1440 详情抽屉浮层；<1024 单栏 + 全屏底部抽屉。

### 7.3 媒体详情抽屉

分区从上到下：

1. **预览**：图片/视频播放器，显示原始尺寸；按钮「查看原图」。
2. **基本信息**：标题、alt（必填标记，缺失时橙色提示「前台无障碍会读不到这张图」）、说明、署名、版权（own / licensed / cc / unknown）。
3. **分类**：集合、标签（输入回车添加，支持已有标签联想）。
4. **焦点**：`FocalPointEditor`。
5. **使用位置**：`N 处`，展开列表，每项可点击跳转到对应编辑区（站点首屏 / 关于页第 3 块 / 项目 agent 图库）。
6. **技术信息**：尺寸、体积、格式、SHA-256 前 8 位、变体清单（缺失档标灰）。
7. **危险区**：替换文件（保留 ID，删除旧变体）、移入回收站；回收站内显示恢复/彻底删除。

保存策略：字段级即时保存（失焦保存）+ 「已保存」轻提示；焦点拖拽结束保存。避免整页大表单。

### 7.4 焦点编辑器

```
┌──────────────────────────────────────┐
│  [16:9] [4:3] [1:1] [3:4]  [重置居中] │
│  ┌────────────────────────────────┐  │
│  │                                │  │
│  │              ✛                 │  │
│  │           (可拖动)              │  │
│  │                                │  │
│  └────────────────────────────────┘  │
│  当前比例下可见区域预览：             │
│  ┌────────────┐                      │
│  │  裁切预览   │                      │
│  └────────────┘                      │
│  提示：前台用 object-position 裁切，   │
│  不会修改原图。                       │
└──────────────────────────────────────┘
```

- 拖动十字准星，实时更新裁切预览；方向键微调 0.01。
- 存 `focal.x/y`，前台用 `object-position: x% y%`，不生成裁切文件（OG 图除外）。

### 7.5 媒体选择器（字段级）

从任意媒体字段打开，作为模态：

```
┌─────────────────────────────────────────────────────────────┐
│ 选择图片                                             [关闭] │
│ 要求：图片 · 建议 ≥1600px · 16:9                            │
│ [媒体库] [上传] [外链]                                      │
│ 搜索 [/]   [全部][工作台][品牌]   #工作台 ▾   排序:最近 ▾   │
│ ┌────┐ ┌────┐ ┌────┐ ┌────┐ ┌────┐                        │
│ │ ✓  │ │    │ │    │ │    │ │    │                        │
│ └────┘ └────┘ └────┘ └────┘ └────┘                        │
│ 已选 1 项（分辨率偏低会提示）        [取消]  [使用所选]      │
└─────────────────────────────────────────────────────────────┘
```

- 单图字段：单选，双击直接确认；多图字段（图库/故事图库）：多选、可拖拽排序。
- 「上传」页签内嵌拖拽上传，成功后自动选中。
- 「外链」页签保留 URL 输入（兼容外部图），但提示「外链不受媒体库治理，建议上传」。
- 过滤根据字段要求：`mediaKind=image` 时只显示图片；`ratio` 提示但不过滤。

### 7.6 表单里的媒体字段

`SchemaForm` 新增字段类型 `mediaRef`（替代现有 `media` 字符串）：

```
┌──────────────────────────────────────────────┐
│ 首屏主视觉                          [更换 ▾] │
│ ┌────────┐  工作台俯拍.jpg                   │
│ │ 缩略图  │  2400×1600 · 1.8MB · 被引用 2 次 │
│ └────────┘  alt [深色桌面上的双屏工作台____] │
│             焦点 [编辑]   比例 [16:9 ▾]      │
└──────────────────────────────────────────────┘
```

- 未选择时：虚线占位 +「从媒体库选择」+「上传」。
- alt 直接内联编辑，避免「选了图还得再去媒体库补 alt」。
- 图库项：横向卡片，支持拖拽排序、上下移、复制、删除；每项有独立 alt/说明/署名。

### 7.7 叙事编排器（块编辑器）

```
┌──────────────────────────────────────────────────────────────────────┐
│ 叙事编排 · 关于页            [预览 ▾] [放弃] [保存 ⌘S]   已保存 12:03 │
├───────────────────────────────────────────────┬──────────────────────┤
│ ① 文本                                      ⋮ │  预览（桌面 / 手机）  │
│   从 2023 年开始，我把…            [收起][×] │  ┌────────────────┐  │
│                                               │  │  关于          │  │
│ ② 图文  [左图右文 ▾]                        ⋮ │  │  ─────────     │  │
│   ┌────────┐ 标题 [从一张工作台开始____]     │  │  │  [图片]      │  │
│   │  图片  │ 正文 [Markdown______________]   │  │  │  从一张工作台 │  │
│   └────────┘                                 │  │  │  …           │  │
│                                               │  │  └────────────────┘  │
│ ③ 图库  3 张                                ⋮ │                      │
│   ┌────┐┌────┐┌────┐  [添加]                │  │                      │
│   └────┘└────┘└────┘                        │  │                      │
│                                               │  │                      │
│           [ + 添加块 ]                        │  │                      │
└───────────────────────────────────────────────┴──────────────────────┘
```

**块面板**

- 每块左侧：拖拽手柄、序号、类型图标、类型名；
- 悬停工具条：上移、下移、复制、折叠、删除；
- 折叠后显示「类型 + 摘要」（如「图文 · 从一张工作台开始」）；
- 块与块之间插入：悬停分隔线出现「+」，插入后自动展开。

**添加块面板**（按语义分组）

| 分组 | 块 |
| --- | --- |
| 文本 | 文本、引言、数据 |
| 媒体 | 单图、图文、图库、视频 |
| 引导 | CTA、分隔 |

**预览**

- 右侧实时预览，宽度切换 桌面 / 手机；
- 预览渲染复用前台的 `StoryRenderer`，保证「编辑所见即前台所得」；
- 保存后前台 `/about` 立即生效（MinIO 热加载机制已具备）。

**Markdown 输入能力**（2026-11-25）

叙事正文、引言、图注与旧版关于正文统一使用 `MarkdownEditor`：

- 工具栏：H1–H3、加粗、斜体、删除线、行内代码、无序/有序/任务列表、引用、链接、代码块、表格、分割线；
- 三种视图：编写、分栏、预览；预览复用 `marked`（GFM 表格/任务/删除线），与前台渲染保持一致；
- 快捷键：`Ctrl/⌘ + B / I / K`、`Tab` 缩进、`Enter` 自动续写列表并递增序号；
- 字数与上限提示；正文内不提供内联图片，图片必须用单图/图库/图文块，以保证使用位置与删除保护可追踪。

**脏状态与安全**

- 离开页面时拦截未保存修改；
- `Ctrl/⌘ + S` 保存；保存失败保留草稿到 `localStorage`（按路径 key）；
- 保存后停留在当前块位置。

### 7.8 视觉规范

沿用现有设计系统，不引入新视觉语言：

- 容器：媒体库最大宽 1440；编辑器画布 880；预览 420。
- 圆角：卡片 `--radius-md`，抽屉/模态 `--radius-lg`。
- 分隔：`1px solid var(--line)`，强调用 `--line-strong`。
- 强调色：`var(--accent)`，仅用于主操作、选中态、焦点十字。
- 动效：抽屉 260ms `--ease-pop`；卡片悬停 `translateY(-2px)`；尊重 `prefers-reduced-motion`。
- 状态色：错误 `--danger`，警告琥珀，成功沿用现有 success token；不新造色。
- 字体：正文沿用站点字体；技术信息用 `--font-mono`。
- 暗色/亮色主题全部复用现有 token，不写死颜色。

### 7.9 可访问性

- 所有图片必须有 alt（或显式「装饰图」）；
- 模态焦点陷阱、`Esc` 关闭、焦点返回触发按钮；
- 缩略图网格支持方向键导航与 `aria-selected`；
- 拖拽排序同时提供「上移/下移」按钮；
- 视频需字幕或文字说明字段（P2 强制）。

---

## 8. 前台渲染设计

### 8.1 `PortalImage` 组件

```vue
<PortalImage
  :media="hero.image"
  sizes="(max-width: 768px) 100vw, 640px"
  ratio="16:9"
  :priority="true"
/>
```

职责：

1. 根据 `srcset` 生成 `<img srcset sizes width height>`；
2. `priority=true` → `loading="eager"` + `fetchpriority="high"`；否则 `loading="lazy" decoding="async"`；
3. 用 `dominant` 作为占位背景，避免白闪；
4. 用 `object-position` 应用焦点；
5. 外层按 `ratio` 预留 `aspect-ratio`，CLS 为 0；
6. 失败时降级为主色块 + 替代文字，不裂版。

### 8.2 首页（门面）

- Hero 支持三种布局：`split`（左文右图）、`backdrop`（全幅背景 + 遮罩）、`none`（纯文字，现状）。
- 主视觉 `priority`，按 `sizes="(max-width: 1024px) 100vw, 55vw"` 加载，移动端只取 `md`。
- 近况卡可选配图，`thumb` 档。
- 精选项目卡优先使用带封面的项目，无封面保持现有渐变。
- OG 图：优先 `site.ogImage`，否则 hero 图服务端裁 1200×630。

### 8.3 关于页（叙事）

- `story` 非空时渲染块序列；为空时回退 `aboutMarkdown`（存量兼容）。
- 图文块交替排版；全幅图允许横向出血；图库在移动端横向滑动、桌面网格。
- 图片点击打开 Lightbox（P2）：大图、说明、署名、左右切换、`Esc` 关闭。
- 段落之间保持现有留白节奏（`--space-section`）。

### 8.4 项目详情

- 封面作为详情页主视觉（16:9，焦点裁切）。
- 简介 → 图库 → 案例叙事块 → 相关链接。
- 视频封面必须有 poster，避免黑块。
- 无封面时保持现有排版，不强制。

### 8.5 性能目标

| 指标 | 目标 |
| --- | --- |
| 首屏 LCP | ≤ 2.5s（4G 中端机） |
| 图片 CLS | 0（宽高/比例全部预留） |
| 桌面首页图片总体积 | ≤ 1.5MB |
| 变体覆盖 | 所有已上传图片 ≥ 3 档 |
| 首屏图尺寸 | 移动端不加载 >1280px 的图 |

实现要点：`srcset` 宽度描述与真实文件一致；`sizes` 与布局一致；首屏 `fetchpriority=high` 只给 1–2 张；其余懒加载；不把首屏图放 CSS `background-image`（失去 SEO 与调度能力）。

---

## 9. 权限与治理

- 管理员（本地 admin 或 SSO `role=admin`）可上传、编辑元数据、删除、恢复、彻底删除、管理集合。
- 素材删除默认软删除，30 天内可恢复；被引用素材禁止彻底删除。
- 替换文件保留 ID 与引用，前台地址不变（变体路径可带版本）。
- 所有写操作写审计：`who / when / action / assetId / detail`。
- 上传限制沿用现有：图片 10MB、视频 100MB；新增单次最多 20 个文件。
- 配额：桶总量超过阈值（如 5GB）时后台顶部提示，不阻断。

---

## 10. 兼容与迁移

| 存量 | 处理 |
| --- | --- |
| `cover` / `gallery[].url` 字符串 | 反序列化兼容，读取时解析为 `MediaRef(asset=null, url=...)`，前端按 legacy 渲染 |
| `aboutMarkdown` | `story` 为空时继续渲染，不删字段 |
| 已上传但无 sidecar 的文件 | 首次列表时自动补建资产记录（扫描 `portal/`，取尺寸/体积，`assetId` 持久化） |
| 本地 `data/portal` 镜像 | 继续作为灾备，不参与在线读取 |
| 旧后台 URL 粘贴习惯 | 「外链」页签保留，但默认引导上传 |

---

## 11. 文件级改动清单

### 后端（`projects/portal/backend`）

| 文件 | 改动 |
| --- | --- |
| `media/MediaAsset.java` | 新增：资产记录 + 元数据 + 变体 |
| `media/MediaMetadataStore.java` | 新增：`meta/media/{id}.json` 读写（复用 `MinioContentStore`） |
| `media/MediaVariantService.java` | 新增：缩放（JPEG/PNG）、主色提取，失败降级原图 |
| `media/MediaUsageService.java` | 新增：引用索引与使用位置标签 |
| `media/MediaReferenceResolver.java` | 新增：`MediaRef` → 可直接渲染的数据（srcset/宽高/主色） |
| `media/PortalMediaService.java` | 扩展：上传流水线、去重、详情、替换、回收站、集合 |
| `admin/AdminMediaController.java` | 扩展：分页筛选、PATCH、usage、restore、purge、collections |
| `content/StoryBlock.java` / `StoryValidation.java` | 新增：叙事块与校验 |
| `content/SiteContent.java` | 增加 `logo/ogImage/favicon`、`hero.image/portrait/imageLayout`、`now.image`、`story` |
| `content/SiteContentService.java` | 保存时校验媒体引用、首屏布局与叙事块 |
| `project/ProjectManifest.java` | `cover` → `MediaRef`，`gallery` → `GalleryItem`，增加 `story` |
| `project/ManifestService.java` | 引用校验、兼容旧字段、过滤空图库项 |
| `admin/AdminOverviewController.java` | 概览：数据目录、项目/隐藏计数、告警 |
| `pom.xml` | 增加 `thumbnailator`（不引入 webp-imageio，避免本地依赖风险） |

### 前端（`projects/portal/web`）

| 文件 | 改动 |
| --- | --- |
| `api/types.ts` | `MediaAsset`、`MediaRef`、`StoryBlock`、`GalleryItem` 等类型 |
| `api/admin.ts` | 媒体分页、PATCH、usage、restore、purge、collections |
| `components/PortalImage.vue` | 响应式图片：srcset / 焦点 / 主色占位 |
| `components/StoryRenderer.vue` | 前台叙事块渲染 |
| `components/admin/MediaPicker.vue` | 媒体选择弹窗（搜索、集合、上传） |
| `components/admin/MediaField.vue` | 表单媒体字段：预览、焦点、alt/caption/credit |
| `components/admin/AdminMediaPanel.vue` | 三栏媒体库工作台 |
| `components/admin/StoryEditor.vue` | 叙事块编辑器（9 类块） |
| `components/admin/MarkdownEditor.vue` | 新增：Markdown 工具栏 + 编写/分栏/预览 |
| `components/admin/AdminStoryPanel.vue` | 「叙事编排」tab |
| `components/admin/SchemaNode.vue` / `schema.ts` | `mediaRef`、`blocks`、`markdown` 三类控件 |
| `components/admin/siteSchema.ts` | 首屏主视觉/人物照/Logo/OG/近况配图 |
| `components/admin/projectSchema.ts` | 封面/图库改为 `MediaRef`，增加案例叙事 |
| `pages/AboutView.vue` | 渲染 `story`，回退 `aboutMarkdown`，人物照 |
| `pages/HomeView.vue` | Hero 主视觉/背景布局、近况配图 |
| `pages/ProjectDetailView.vue` | 封面焦点、图库、案例叙事 |
| `pages/AdminView.vue` | 新增「叙事编排」tab |

---

## 12. 端到端用户旅程（验收主路径）

1. 管理员拖 12 张工作台照片进「媒体库」，新建集合「2026 工作台」。
2. 打开第一张，补 `alt`、`署名`、`标签`，把焦点拖到屏幕区域，保存。
3. 站点内容 → 首屏 → 「从媒体库选择」，选中同一张，内联补 alt，布局选 `split`，保存。
4. 叙事编排 → 添加「图文」块，选第二张图，写标题与正文；再加一个「图库」块，多选 4 张、拖拽排序。
5. 保存，访问 `/` 与 `/about`：主视觉按焦点裁切、图库按顺序展示、移动端加载小图。
6. 回到媒体库看详情：使用位置显示「站点 · 首屏主视觉」「关于页 · 第 2 块」「关于页 · 第 3 块 · 图库」。
7. 尝试删除第一张：提示被 2 处引用，禁止彻底删除；选择「替换文件」，上传新图后前台自动更新且地址不变。
8. 把不再使用的素材移入回收站，30 天内可恢复。

---

## 13. 实施阶段与验收

### P0：媒体闭环（必须先做）

范围：资产模型、sidecar、变体、选择器、媒体字段、使用位置、软删除、`PortalImage`、首屏/封面/图库接入。

验收：

- [ ] 上传后 3 次点击可在站点或项目中选中并保存；
- [ ] 保存后前台立即显示，且自动加载合适尺寸；
- [ ] 媒体详情能看到使用位置，至少覆盖站点/项目/图库；
- [ ] 删除被引用素材被阻止，提示具体位置；
- [ ] 图片均有宽高，CLS 为 0；
- [ ] 存量 URL 内容不报错、不裂图。

### P1：叙事块

范围：`StoryBlock` 模型、块编辑器、`StoryRenderer`、关于页接入、项目案例故事。

验收：

- [ ] 关于页可自由增删/排序 9 类块；
- [ ] 编辑态预览与前台一致；
- [ ] 图文块交替排版，移动端正常；
- [ ] 图库 2–9 张、拖拽排序生效；
- [ ] `story` 为空时旧 Markdown 正常回退。

### P2：治理与检索

范围：集合/标签/搜索/批量、回收站恢复、替换、去重、Lightbox、OG 图、审计、孤儿资产清理。

验收：

- [ ] 搜索能在 300ms 内返回文件名/alt/标签命中；
- [ ] 替换文件后所有引用页面同步更新；
- [ ] 回收站恢复与彻底删除符合权限与引用规则；
- [ ] 分享链接 OG 图正确裁切。

### P3：智能化（可选）

自动 alt/标签建议、以图搜图、素材使用分析、视频封面自动抽取、多语言叙事。

---

## 14. 风险与待确认决策

| 风险/决策 | 说明 | 建议 |
| --- | --- | --- |
| 服务端图片处理依赖 | 需引入缩略图/WebP 库，增加构建体积与启动成本 | 采用 Thumbnailator + webp-imageio；失败降级为仅原图 |
| 叙事块复杂度 | 块模型会让编辑器变大，过度设计有维护成本 | P1 只做 9 类，`embed` 等放 P2 |
| 旧数据迁移 | URL → assetId 需要一次性扫描 | 默认 dry-run，先出报告再执行 |
| 媒体元数据存哪 | 本地 JSON 简单但与内容不一致 | 统一 MinIO sidecar，本地仅镜像 |
| alt 强制程度 | 强阻断会影响编辑效率 | P0 警告 + 黄标，P2 再做「发布前必须补齐」 |
| 视频处理 | 无 ffmpeg 时无封面 | P0 要求手选封面，P2 接 ffmpeg |

---

## 15. 参考资料

- Microsoft Dynamics 365 Commerce — Digital asset management（媒体库能力：裁剪、焦点、文件夹、本地化）: <https://learn.microsoft.com/en-my/dynamics365/commerce/dam-overview>
- Sanity — Structured content for page building（块式内容建模、hotspot/alt）: <https://www.sanity.io/docs/developer-guides/how-to-use-structured-content-for-page-building>
- Strapi — Content modeling / page builder best practices: <https://strapi.io/blog/building-a-page-builder-via-content-modeling-best-practices-in-strapi5>
- web.dev — Image performance（srcset、sizes、格式、懒加载）: <https://web.dev/learn/performance/image-performance>
- MDN — Fix LCP by optimizing image loading（AVIF/WebP、fetchpriority）: <https://developer.mozilla.org/en-US/blog/fix-image-lcp/>
- Shopware — Prevent deletion of referenced media（引用保护）: <https://developer.shopware.com/docs/v6.5/guides/plugins/plugins/content/media/prevent-deletion-of-media-files-referenced-in-your-plugins.html>
- RWS — Show Where Used / 删除前置条件（使用位置）: <https://docs.rws.com/en-US/content-manager-explorer-help-topics-816101/deleting-an-item-102279>
- Umbraco Media Audit — 已用/未用审计、批量清理: <https://packages.nuget.org/packages/ProWorks.Umbraco.MediaAudit>
- WordPress Gutenberg — 块编辑器交互参考: <https://wordpress.org/gutenberg/>
- 图片优化深度教程 2026（占位图、CDN、LQIP）: <https://xtechtools.com/learn/image-optimization-2026-deep/>
