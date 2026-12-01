# PRD 实现差异核对与待办清单

> 核对日期：2026-10-30
> 最近更新：2026-11-06（工具中心权限申请闭环与模板审核，M36）
> 核对范围：`docs/02-PRD.md`（§2.2 页面清单、§3.4 快捷键、§5 功能详述、§11 验收清单）对照后端 Controller/Service、前端 views/api 模块、`contracts/endpoints.json` 与 `contracts/dictionary.json`

## 一、核对方法与总体结论

- 将 PRD §11 验收清单拆成 54 个可验证核对点（§11.1 5 项、§11.2 12 项含补充项、§11.3 8 项、§11.4 6 项含补充项、§11.5-11.8 共 20 项、§11.9 4 项），逐项查代码确认「前端有界面交互 + 后端有接口与校验」。
- 结果：**PASS 54 项 / PARTIAL 0 项 / MISSING 0 项**（2026-11-02 批次 Q 收尾后更新；T-01~T-20 全部关闭，归档见 §五）。
- 接口契约：`endpoints.json` 共 55 条（批次 Q 收尾新增 AD-02b），**后端缺失 0 条、前端未调用 0 条、前端悬空调用 0 条**；`dictionary.json` 与 `ErrorCode` 均为 98 条且逐条一致。
- 另有 **约 100 个后端接口未收录进契约文档**（详见 T-21），属于文档完备性缺口，不影响运行。
- 页面层面：PRD §2.2 的 15 个页面全部有对应路由与视图，另实现了通知中心、导出中心、公告管理、系统自检、匿名分享页等扩展页面，无占位页残留。

## 二、已通过项（不再排期）

| 模块 | 已通过核对点 |
|---|---|
| 登录与账户 | 登录跳转、统一错误文案、登出失效（令牌黑名单+轮换）、修改密码、个人访问令牌 CRUD（scopes/IP 白名单/限流）、偏好设置 |
| 对话工作台 | 会话增删改查与置顶搜索、SSE 流式渲染、停止生成保留内容、重新生成与版本切换、Markdown/高亮/复制、工具时间线、历史分页、附件上传、分享与来源统计、配额横幅与禁用 |
| 知识库 | 知识库权限区分、四类格式与大小校验、解析/切片/向量化/就绪流转、失败重试不重复切片、sha256 重复识别、切片预览与禁用、召回调试四阶段与分数 |
| 工具中心 | MCP 服务注册/编辑/启停/删除、测试连接与工具同步、未授权工具不可调用（后端拦截）、权限申请审批闭环、MCP 模板第三方提交与审核、授权矩阵懒加载/主体切换/过滤折叠 |
| 记忆 | 默认关闭、跨会话召回、单条删除与清空、关闭后不再注入 |
| 评测/工作流/看板 | 评测数据集 CRUD/导入导出、四项指标计算、取消与仅重跑失败、报告导出；工作流四类节点、保存不丢失、节点状态流转、失败节点重跑；看板概览指标、个人数据隔离、空态 |
| 全局 | 未登录跳登录、无权限跳 403、深浅色模式、1440x900 无横向滚动 |

## 三、待办清单

> 批次 Q（2026-11-01 ~ 2026-11-02）的 P0/P1 缺口已全部关闭并归档，明细见 §五；以下仅保留未完成的 P2 事项。

### M36 交付项（2026-11-06）

- [x] **工具权限申请审批闭环 + MCP 模板第三方提交审核 + 授权矩阵体验优化** — 已完成（2026-11-06）
  说明：工具市场未授权工具卡片只有「联系管理员申请权限」文案、没有可操作入口，申请流程断头；管理员授权矩阵一次性拉取全部服务与工具数据、无法按主体快速切换与过滤；第三方开发者缺少 MCP 模板提交渠道（此前仅管理员可建模板）。本轮交付三条线：① 权限申请完整闭环（提交 → 管理员审批 → 自动写授权 → 双向站内通知）；② 模板第三方提交与审核（普通用户提交进 pending 队列、管理员审核与上架上架分离）；③ 授权矩阵加载与操作体验优化（tab 懒加载 + 用户主体远程搜索 + 工具过滤与服务折叠）。
  落地：① V35 迁移：新增 `tool_permission_request` 表（`active_key` 唯一键：pending 时为 `userId:serverId:toolName`、决策后置空，挡并发重复提交）；`mcp_template` 增加 `review_status/review_comment/reviewed_by/reviewed_at` 四列（存量默认 approved，行为不变）+ `uk_mcp_template_slug(slug,deleted)` 唯一索引 + `idx_mcp_template_review`。② 后端 A（权限申请）：`ToolPermissionRequestService` create/list/decide，create 校验工具全名与已授权状态、重复申请返回 40015，decide 条件更新（`status=pending`）防并发双审（40017）、批准幂等直写用户级 `tool_permission`（不复用先删后插的 updatePermissions）、事务末尾通知申请人；`ToolPermissionRequestController` POST/GET/decision 三接口（T-24~T-26）。③ 后端 C（模板审核）：`McpMarketService` 提交入口放开给登录用户（管理员提交即 approved 快速路径、普通用户进 pending 且 enabled 强制 true）、list/ranking 普通用户仅见 approved、detail 本人可见、update/publishVersion 放宽到作者（pending/rejected 可改，改后重置 pending 并重新通知管理员）、新增 myTemplates 与 reviewTemplate（条件更新防重复审核，40018）；Controller 加 GET /my-templates 与 POST /templates/{id}/review（T-27/T-28）。④ 通知：`Notification` 加 TYPE_TOOL，偏好 SUPPORTED_TYPES、前端类型联合与筛选项同步补 tool。⑤ 审计：AuditLog 加 `tool.permission.request.create/decide`、`tool.template.submit/review` 四动作。⑥ 错误码 40015~40018。⑦ 前端：新增 PermissionRequestDialog（申请弹窗）、PermissionRequestReviewPanel（管理员待处理面板）、TemplateSubmitDialog（提交/编辑模板弹窗）、TemplateReviewPanel（管理员待审核面板）四组件；ToolCenterView 重构为 tab 懒加载（loadedTabs 缓存 + 安装/卸载/升级后失效重拉），工具市场卡片 footer 按「已授权/审批中/已驳回+重新申请/申请权限」状态机渲染，授权矩阵支持 role/user 主体切换（user 走远程搜索选择器）+ toolFilter 过滤 + 服务折叠（默认收起）+「全部工具(*)」快捷勾选，模板市场加「提交模板」「我的提交」区块与驳回意见展示。
  验收：`mvn -o clean test` 290 tests / 0 failures / 0 errors（54 个 surefire 报告，与 M35 基线一致；修复 McpMarketServiceTest 构造器参数、HttpMcpAgentClientTest/McpServerServiceMcpSyncTest 的 SyncResult 第 7 参 errorMessage——增量编译残留旧字节码导致的 NoSuchMethodError 一并清理）；`npm run build` 通过（vendor-echarts chunk 警告为既有问题）。重启 Java 后 Flyway V35 成功应用（`now at version v35`）。API 端到端走查（admin + uidemo01）：申请提交 201→重复提交 40015→驳回含理由→驳回后重新申请→批准→重复决策 40017→已授权再申请被拒（400）→`/tools` 中该工具 `authorized=true`（授权直写生效）→申请人收到 2 条 `tool` 通知（驳回 warning + 开通 success）；模板链路：普通用户提交 pending→用户市场列表不可见（admin 可见全部）→my-templates 可见→驳回→作者修改元信息后重置 pending（url 等配置项不改）→批准→重复审核 40018→slug 重复提交被拒→管理员下架。前端浏览器走查（三段，截图存档）：① uidemo01 视角——未授权卡片显示「申请权限」按钮（含历史驳回记录的卡片显示「已驳回」+「重新申请」，状态机符合设计）→ 弹窗提交 → 卡片变「审批中」；② admin 视角——「授权与申请」tab 待处理面板出现申请并「通过」成功（待处理数 2→1），矩阵的主体切换/用户远程搜索（keyword=uidemo 返回 UI Demo）/工具过滤（weather 过滤生效）/服务折叠（箭头与行隐藏）全部可用，「服务市场」tab 提交模板按钮与待审核面板正常（「我的提交」空态隐藏属 v-if 设计）；③ uidemo01 视角——「我的提交」区块渲染 walkthrough_9f3k2（已通过 + 已下架标记），重新编辑/翻页控件按条件正确隐藏；普通用户无「授权与申请」tab，角色差异正确。
  文档同步：docs/05 修订记录 v1.10——§4.4 补 `tool_permission_request` DDL 与申请闭环说明、`mcp_template` 补审核四列与唯一索引、动作编码补 4 项；§4.9/§4.10 通知与偏好类型补 `tool`；§9.5 接口总览补 T-14~T-28 十五行（市场接口 T-14~T-23 此前未收录，一并补齐）；§12.4 补市场、权限申请、模板审核三组契约与错误码 40015~40018；§14 错误码清单同步。

### M35 交付项（2026-11-03）

- [x] **三期整体回归走查与文档归档（M23~M34）** — 已完成（2026-11-03）
  说明：三期路线表（M23 查询分解/多路召回、M24 图谱、M25 融合优化、M26 图谱深化、M27 分层检索、M28 改写/同义词、M29 多向量、M30 多智能体、M31 对话式澄清、M32 检索质量回归、M33 ReAct 深度化、M34 多模态）逐项交付后，需要一次跨模块联跑确认「默认开关组合无相互干扰」，并核对文档中的链路描述与默认值口径。
  测试基线：Python `pytest` 392 passed（6.63s）；Java `mvn -o test` 290 tests / 0 failures / 0 errors（54 个 surefire 报告）。
  Phase A（默认组合，8000 + 临时假 LLM 9103）：① 含全角逗号的复合问句未分解（`subQueries=1`、`decomposeMethod=none`），含「？」的问句按规则分解为 2 条，说明分解只认强分隔符与并列词，符合 §7.13 口径。② 检索 `graphCount=3`、`graphExpandedCount=3`、`graphEntities=8`，`fusion.suppressedCount=1`，`layerInfo=null`、`multiVecInfo=null`、`rewriteInfo.enabled=false`、`degraded` 为空；默认下同义扩展因改写关闭而惰性，未出现第 4 条稀疏路。③ 表格理解关闭时两份文档的 BM25 `tokens.json` 均不含 `[表格结构化]`（`tableStructured=false`）。④ deep 对话返回 2 条引用、父块唯一、无 error、`finishReason=stop`，上游 `<context>` 为原始 Markdown 表格且 `hasTable=false`。⑤ 服务日志无 ERROR/Traceback。
  Phase B（全开组合，环境变量覆盖 + 假 LLM）：开启 `rewrite/layer/multivec`、2 跳图扩展与图加成、表格理解、多智能体、ReAct、澄清、回归调度与多模态。⑥ 复合问句 `subQueries=2`（rule）、`layerInfo.parentCount=2/siblingCount=1`、`multiVecInfo.queryCount=4`、同义命中 `报销/差旅/住宿` 共 3 词并新增稀疏路、`graphInfo.hops=2/hopCounts=[3,0]/bonus=0.05`、`suppressedCount=1`、`degraded` 为空，`timings` 各段均有值。⑦ 指代问句「这个住宿标准是多少」`rewrite.triggered=true`（LLM 未启用，method=none）、同义命中「住宿」、多向量 2 路、分层兄弟补齐 1 条。⑧ 全开 deep 对话走多智能体：1 次 planner 非流式 + 2 次 executor 非流式 + 1 次 aggregator 流式，`usage.inputTokens=480`（4×120），2 条引用按父块去重、无 error，上游 `hasTable=true`（表格视图生效）。⑨ 澄清第一轮仅 1 个 token、0 引用、正文以「请确认您想问的是…」开头；第二轮带历史补充后正常检索并返回 2 条引用。⑩ 多模态 vision/ASR/TTS 均 `code=0`，上游分别收到多段图片 content、`whisper-1/zh/ask.wav/RIFF` 与 `tts-1/alloy/mp3`。⑪ `REGRESSION__ENABLED=true` 但 `dataset_id` 为空时日志 `regression_scheduler_skipped`，未启动后台任务。⑫ 全程无 ERROR/Traceback；ASR 首测出现的 2 条 `61003` WARNING 系临时桩缺少 multipart 解析所致，修复桩后复测通过，产品侧错误映射正确。
  相互干扰结论：① 默认组合仅「分解 + 图谱 + 融合增强」生效，改写/分层/多向量/多智能体/澄清/ReAct/回归/多模态均关闭，链路与 M26 基线一致；② 同义扩展以改写开启为前提，默认 `rewrite=false` 时 `synonym=true` 为惰性配置，不改变召回路数；③ 澄清仅在 `route=deep` 且 `kbIds` 非空时短路单轮，其余场景不改变链路；④ 多智能体优先于单 Agent 深图（`use_team`），ReAct 配置在团队路径不生效，两者无叠加冲突；⑤ 分层基于抑制前的 `fused_all` 聚合，装箱按 `parent_id` 去重，不产生重复引用；⑥ 表格增强只改 BM25 索引文本与装箱展示，不改变向量与落库内容。
  收口：清理临时知识库/文档/父子切片（5 条）/图谱关联（35 条）/图谱实体（26 条）/Qdrant 集合与别名/BM25 分片，核对残留为 0；停止假上游，8000 以默认配置重启，健康检查 200，多模态三接口恢复 `61001`，`mysql/redis/qdrant/embedding/rerank` 正常（`llm/mcp` 保持 degraded，与交付前基线一致）。docs/03 §13 路线表新增 M35 并补充 §13.14 回归结论；docs/04 §7.1 链路图补齐同义/多向量/分层节点，新增「默认开关组合」基线说明；docs/05 契约无变更（本期不改接口、表结构与事件）。

### M34 交付项（2026-11-03）

- [x] **三期：多模态（图片/表格理解、语音输入输出）** — 已完成（2026-11-03）
  说明：三期最后一项按「Python 能力全量就绪」交付。表格理解接入真实入库与检索链路（BM25 索引增强 + 上下文表格视图），图片理解与语音输入输出以三个内部接口提供、默认关闭；Java 控制面、前端、数据库结构均无改动，不新增 SSE 事件。附件白名单仍为 pdf/docx/md/txt，聊天流不自动转写或播报，前端上传接入留待后续。
  落地：① `settings.py` 新增 `MultimodalSettings`（`enabled=false`、`table_enabled=false`，视觉/ASR/TTS 各含开关、模型、超时、上限与默认音色/格式，表格含 `table_min_rows=2`、`table_max_rows=20`、`table_cell_max_chars=60`、`table_max_chars=1200`），`config/application.yaml` 同步默认段。② 新建 `rag/tables.py`：`extract_tables()` 识别 GFM 表格（表头 + `---` 分隔行 + 数据行，支持 `\|` 转义与 `min_rows` 过滤），`index_text()` 生成「列名=值」结构化文本并追加 `[表格结构化]`，`table_view()` 生成 `[表格视图]`，单元格空白归一、截断加 `…`、行数与总字符受配。③ `ingest/service.py` 在开启时仅用增强文本构建 BM25 分片（向量与落库内容不变），`ingest_indexed` 日志新增 `tableCount`/`tableEnabled`。④ `pack.py` 新增 `table_enabled` 等参数，在父块文本后追加表格视图；`runtime/nodes.py` 与 `runtime/multi_agent.py`（新增 `_pack_context()`）统一透传，深度路径与多智能体同口径。⑤ 新建 `multimodal/client.py`：`describe_images()`（多段 content + `image_url`，模型按请求 → `vision_model` → `default_model` 回退）、`transcribe()`（multipart，`response_format=json`，可选 `language`）、`synthesize()`（`/audio/speech`，返回字节并映射 MIME），统一 `MultimodalError(61001/61002/61003)`。⑥ 新建 `api/multimodal.py`：`POST /internal/v1/multimodal/vision`、`POST /internal/v1/audio/transcribe`、`POST /internal/v1/audio/speech`，前置校验图片地址/数量、Base64、大小、文本长度与格式，`main.py` 注册路由，`infra/errors.py` 增加 `61001~61003` 文案。
  验收：新增 `tests/test_rag_tables.py` 10 用例（表格解析、`min_rows`、转义竖线、无表格原样返回、结构化行、单元格截断与行数上限、表格视图空/前缀、装箱开关对比）与 `tests/test_api_multimodal.py` 16 用例（视觉多段请求、图片数量、ASR multipart、TTS 字节与格式、客户端关闭、上游 500 → 61003、三接口默认 61001、非法图片/Base64/超长文本 61002、成功包裹、data URL 兼容、上游失败透传），全量 `pytest` 392 passed（基线 366 + 26，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（本机无模型密钥，使用临时假 OpenAI 服务 9103，同时提供 SSE 对话、视觉、ASR、TTS）：插入含 GFM 表格的 `document` + 父子 `chunk_meta` 后入库，默认配置下 BM25 `tokens.json` 不含 `[表格结构化]`，deep 对话上游请求不含 `[表格视图]`；`MULTIMODAL__ENABLED=true`、`MULTIMODAL__TABLE_ENABLED=true` 重启后重新入库，`tokens.json` 含 `[表格结构化]`，同一问句的上游请求 `<context>` 出现 `[表格视图]` 与 `第1行：城市=北京；标准（元/晚）=600；备注=含早餐`；视觉接口返回 `code=0` 且上游收到多段 content，ASR 返回文本且 multipart 含 `whisper-1`/音频/`zh`/文件名，TTS 返回 `audio/mpeg` 的 20 字节 `audioBase64`，非法图片地址返回 `61002`；恢复默认配置重启后三接口返回 `61001`。走查数据（document/chunk_meta/BM25 分片/Qdrant 集合与别名）已清理，临时假服务与脚本删除，8000 按默认配置重启，健康检查 `mysql/redis/qdrant/embedding/rerank` 正常（`llm`/`mcp` 保持 degraded，与交付前基线一致）。
  文档同步：docs/03 §13 路线表标注「多模态已交付 M34」并新增 §13.13；docs/04 新增 §3.15（视觉/ASR/TTS 接口与错误映射、日志、范围）与 §7.20（表格解析口径、索引增强、上下文表格视图、开关兼容），§13.1 参数表新增 19 项；docs/05 §9 接口表新增 I-27~I-29，新增 §13.12 接口契约，§14.1 编码规则新增 61xxx 段与 §14.7.1 错误码。

### M33 交付项（2026-11-03）

- [x] **三期：Agent 工具自主规划（ReAct 深度化）** — 已完成（2026-11-03）
  说明：M8 起的工具循环只是「回填 tool 消息 → 再调模型」，缺少结构化观察、重复调用识别与失败保护：模型看不到整理后的观察，同参数反复调用会真实执行，工具连续失败仍继续消耗步数。本轮在 `deep_agent ⇄ tools` 图上做增强：注入观察摘要驱动再规划、识别重复调用、连续失败熔断、失败重试与可配步数上限；默认关闭，关闭时事件、引用与用量与 M32 逐项一致。不新增 SSE 事件类型、不改表结构、Java 侧零改动。
  落地：① `settings.py` 新增 `ReactSettings`（`enabled=false`、`max_steps=8`（1~12）、`max_duplicate_calls=1`、`max_consecutive_failures=2`、`retry_failed_tools=1`（0~2）、`observation_max_chars=800`（128~2000）、`replan_hint=true`），`config/application.yaml` 同步默认段。② `runtime/nodes.py`：新增 `_REACT_RULES`（4 条工具使用规则）与 `_tool_signature()`/`_skip_duplicate()`/`_build_observation()`；`RuntimeContext` 新增 `react_seen`/`react_failures`/`react_disabled`/`react_stats`；`_deep_messages()` 支持 `react_on` 追加规则；`deep_agent_node` 在熔断后传 `tools=None`；`tools_node` 增加同签名计数（超出只发 `tool_call`/`tool_result`，`status=failed`、`errorCode=40007`，复用既有工具配额错误码，不新增错误码）、连续失败计数与熔断、成功后清零、结果非空时追加观察摘要；`_execute_tool()` 按 `1 + retry_failed_tools` 次重试，事件只发最终结果，`attempts` 记入统计；`finalize` 日志新增 `reactEnabled`/`reactStats`/`reactDisabled`。③ `runtime/engine.py`：`_attach_tools()` 在开启时用 `react.max_steps` 覆盖步数预算，`mcp_tools_ready` 日志新增 `reactEnabled`。④ 默认关闭时不注入规则与观察摘要、不做循环判定与重试、不覆盖步数预算。
  验收：新增 `tests/test_runtime_react.py` 6 用例（关闭时保持原工具循环、开启时观察摘要驱动第二轮工具、重复调用被跳过并停止注入工具、连续失败熔断、失败工具重试一次且不额外发事件、仅开启时覆盖步数预算），全量 `pytest` 366 passed（基线 360 + 6，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（本机无模型密钥，使用临时假 OpenAI SSE 服务 9101 + 假 MCP HTTP 服务 9102，临时改写 weather 服务 transport/url，走查后已还原）：OFF 时 2 次工具调用成功、无观察摘要、`finishReason=stop`，与 M32 一致；ON 时第 2/3 轮请求携带 `[观察摘要]`、首轮系统提示词含 `[工具使用规则]`，`stop`；重复调用场景第 3 次同签名调用被跳过（`tool_result.status=failed`、`errorCode=40007`），下一轮 `toolsPresent=false` 且摘要提示重复；工具失败场景每轮内部重试 1 次（MCP 共 4 次调用）、2 条 `tool_result` 均 failed/40008，连续失败 2 次后熔断，`stop`；`REACT__MAX_STEPS=2` 时 2 轮工具后 `finishReason=step_limit`，不再发起第三轮模型请求。走查临时脚本与假服务已清理，weather 服务配置已还原，服务已按默认配置（ReAct 关闭）重启在 8000，健康检查 `mysql/redis/qdrant/embedding/rerank` 正常（`llm`/`mcp` 因本机无密钥与 stdio 模块缺失保持 degraded，与交付前基线一致）。
  文档同步：docs/03 §13 路线表新增「工具自主规划已交付 M33」并新增 §13.12；docs/04 新增 §3.14（观察摘要/工具规则/循环检测/失败熔断/重试/步数覆盖/退出路径/观测/走查数据），§13.1 参数表新增 7 项；docs/05 §13.2 I-02 响应补充 M33 说明（事件契约不变、40007 仅用于重复调用回执、熔断后正常 stop）。

### M32 交付项（2026-11-03）

- [x] **三期：检索质量自动回归** — 已完成（2026-11-03）
  说明：三期连续交付分解、图谱、融合、分层、改写、多向量等检索增强后，每次调参「有没有变差」只能靠人工抽样，缺少可复现的量化结论。本轮把评测栈复用为检索质量回归：对本轮真实检索链路跑数据集，只算召回类指标（不触发生成与 judge，无需模型密钥），再与基线比对给出门禁结论；支持手动发起与进程内定时调度，默认关闭，关闭时既有评测链路与 M31 完全一致。不改表结构、不新增 SSE 事件，Java 侧零改动。
  落地：① `settings.py` 新增 `RegressionSettings`（`enabled=false`、`interval_s=86400` 且 ≥300、`initial_delay_s=60`、`dataset_id=""`、`kb_ids=[]`、`top_k=5`、`max_cases=200`、`concurrency=4`、`baseline_run_id=""`、`regression_delta=0.03`、`target_recall=0.85`、`target_mrr=0.75`、`max_p95_ms=800`、`keep_runs=30`），`config/application.yaml` 同步默认段。② `api/schemas.py`：`EvalRetrievalConfig` 新增 `engine`（`lexical`/`pipeline`），`EvalRunConfig` 新增 `maxCases`/`retrievalOnly`/`kind`/`baselineRunId`，新增 `EvalRegressionRequest`。③ `eval/metrics.py` 新增最近秩法 `percentile()`，`aggregate_metrics` 补充 `latencyP50`/`latencyP95`/`rerankP95`。④ `eval/runner.py`：`_snapshot_config` 校验 `engine`（`pipeline` 必须 `retrievalOnly`）、`kind`（`regression` 必须 `retrievalOnly`）与 `maxCases` 非负；`create_run`/`execute_run` 支持按 `maxCases` 截断；`_process_case` 增加 `retrieval_only`/`engine` 分支；新增 `_process_retrieval_case()` 与 `_retrieve_pipeline()`（局部导入 `runtime.nodes.build_retrieval_options` + `rag.retrieve.service.retrieve`，覆盖 `rerank_top_k`，取 `result.reranked` 映射并记录 `timings.rerank`）；`_result_for_metrics` 补 `latencyMs` 使延迟分位可用；`kind=regression` 时调用 `finalize_regression()`。⑤ `eval/store.py` 新增 `list_regression_runs()`（按 `config_json.kind` 过滤、`created_at` 倒序）。⑥ 新建 `eval/regression.py`：`compare_with_baseline()`（绝对目标优先、相对回退阈值、P95 与空召回率告警、最严重项定 verdict）、`select_baseline()`（显式 → 配置 → 同数据集最近 completed）、`finalize_regression()`（异常降级为 baseline 并只记日志）、`create_regression_run()`（固定 `kind=regression`/`retrievalOnly`/`engine=pipeline`，缺 `datasetId` 返回 60007）、`trend()`、`RegressionScheduler`（`initial_delay_s` 后 `run_once`，1s 轮询至终态上限 1h，异常不退出循环）。⑦ `api/eval.py` 新增 `POST /regression/runs`、`GET /regression/runs/{id}`、`GET /regression/trend`；`main.py` lifespan 挂载与停止调度器。
  验收：新增 `tests/test_eval_regression.py` 15 用例（无基线判 baseline、绝对目标 fail、相对回退 fail、P95/空召回率 warn、基线优先级、创建请求契约、缺数据集 60007、finalize 合并 verdict 与异常降级、pipeline 单例指标、retrievalOnly 跳过生成、percentile、调度器关闭/空数据集跳过、调度器自动 tick 与停止），全量 `pytest` 360 passed（基线 345 + 15）。真实 8000 走查（差旅报销知识库，2 条用例）：默认 OFF 启动日志 `regression_scheduler_skipped`；手动 run1（topK=5）completed，recall 1.0、mrr 1.0、rerankP95 143、latencyP50 1671、latencyP95 2047，`verdict=baseline`；把 case1 相关切片改为 2 条后 run2（topK=1）recall 0.75、`verdict=fail`（原因「recall 低于目标值 0.85」），`baselineRunId` 自动指向 run1，同时 P95 超预算记 warn；`trend` 返回 2 条倒序记录（verdict 分别 fail/baseline）；错误路径校验缺 `datasetId` → 60007、`/runs` 传 `pipeline` 且 `retrievalOnly=false` → 60007、不存在运行详情 → 60004。`REGRESSION__ENABLED=true` 重启后日志 `regression_scheduler_started` 与 `eval_regression_created`，自动创建运行 `01M6G8PDKP9MHW5HHPMGFJSTFC` 完成（2/2），recall 1.0、mrr 1.0、rerankP95 165、latencyP95 2217，基线自动选为最近一次 run2（recall 0.75），结论 `warn`（召回 pass、P95 超 800ms 告警），随后 `regression_finalized` 与 `eval_run_completed` 日志齐全。走查数据（数据集、用例、3 条运行及结果）已物理清理，临时脚本删除，服务已按默认配置（回归关闭）重启，健康检查通过。
  文档同步：docs/03 §13 路线表标注「检索质量回归已交付 M32」并新增 §13.11；docs/04 新增 §10.10（运行类型/执行路径/指标/门禁规则/基线与调度），§13.1 参数表新增 14 项；docs/05 §9.12 接口表新增 I-24~I-26，新增 §13.7.1 接口契约（请求、响应、metrics.regression 结构、趋势）。

### M31 交付项（2026-11-03）

- [x] **三期：对话式检索（多轮澄清）** — 已完成（2026-11-03）
  说明：深路径原先是「一问一答」，问句过短或含「这个/那个」时仍照常检索，容易用一份无关上下文生成泛泛回答。本轮在检索前增加轻量澄清判定：命中歧义时本轮只输出澄清问句与候选方向，下一轮把用户补充与上一轮原问题合并为有效查询再检索；默认关闭，关闭时链路与 M30 完全一致。不新增 SSE 事件类型、不改表结构、不重建索引，Java 侧零改动。
  落地：① `settings.py` 新增 `ClarifySettings`（`enabled=false`、`min_chars=6`、`max_rounds=1`、`llm_enabled=false`、`timeout_s=3`、`max_tokens=200`、`max_options=3`、`history_turns=2`），`config/application.yaml` 同步默认段。② 新建 `runtime/clarify.py`：`ClarifyDecision` 承载判定结果；`is_clarify_text()`/`extract_pending()` 用固定模板前缀 `CLARIFY_MARKER` 识别待澄清状态并用「」提取原问题；`merge_query()` 合并补充内容（含原问题或本身是完整问句时直接采用）；`rule_reason()` 实现 `too_short_no_entity`、`pronoun_no_context` 两条规则；`_llm_judge()`/`_parse_llm()` 支持可选 LLM 判定与追问句生成，超时、`LLMError`、非法 JSON 回退规则；`build_clarify_answer()` 生成固定模板问句；`plan_clarification()` 串起关闭/轮次上限/待澄清合并/规则与 LLM 判定。③ `runtime/engine.py` 新增 `_stream_clarification()`，在 `route` 事件后、图执行前判定：仅 `enabled && route=deep && kbIds` 进入；命中澄清时本轮只发 `token/usage/done`、不发 `citation`，未命中时把合并后的查询写入 `state["question"]` 再走既有深路径。④ 默认关闭时不调用澄清模块，事件、引用与用量与 M30 逐项一致。
  验收：新增 `tests/test_runtime_clarify.py` 18 用例（默认关闭、`CLARIFY__ENABLED=true` 覆盖、短问句规则澄清、明确问句不追问、指代无历史追问、指代有历史不追问、澄清回复合并查询、正常回答后结束待澄清、完整补充问句直接采用、LLM 判定追问、LLM 判定明确、超时回退规则、`LLMError` 回退规则、非法输出回退规则、`max_rounds=0` 关闭、引擎澄清轮短路且无 citation、引擎使用合并查询、关闭时保持原问题），全量 `pytest` 345 passed（基线 327 + 18，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（差旅报销知识库）：默认 OFF 时「怎么弄」按 M30 正常检索，events 含 3 citation，usage 323/185，durationMs 3818，无澄清文本；`CLARIFY__ENABLED=true` 重启后同一问题 events 为 `start/route/token/usage/done`，输出模板问句与 3 个方向、0 citation，日志 `clarify_required reason=too_short_no_entity`；带澄清历史的「住宿标准」日志 `clarify_decision method=merge reason=clarified`，合并查询「怎么弄 住宿标准」正常检索并输出 3 citation，回答命中住宿标准；明确问句「差旅住宿标准是多少？」日志 `reason=clear`；「这个怎么处理」命中 `pronoun_no_context`；未选知识库的「怎么弄」不进入澄清逻辑。走查临时文件已清理，服务已按默认配置（澄清关闭）重启运行在 8000。
  文档同步：docs/03 §13 路线表标注「对话式检索已交付 M31」并新增 §13.10；docs/04 §3.1 设计选择表新增「多轮澄清（规则优先，M31）」，新增 §3.13（判定/澄清生成/待澄清识别/查询合并/轮次保护/输出契约/走查数据），§13.1 参数表新增 8 项；docs/05 §13.2 I-02 响应补充 M31 说明（事件契约不变、澄清轮无 citation、历史模板识别、查询合并、轮次上限）。

### M30 交付项（2026-11-03）

- [x] **三期：多智能体协作（轻量团队模式）** — 已完成（2026-11-03）
  说明：深度路径目前是单 Agent 顺序执行，复合问题（「差旅住宿标准是多少？报销需要提交哪些材料？」）只能一次性检索后回答，多个子问题共享同一份上下文，既互相干扰又无法并行。本轮引入「规划者 → 并行执行者 → 聚合者」轻量团队图，仅在 `multi_agent.enabled=true` 且 `route=deep` 时启用；默认关闭，关闭时执行器与 M29 完全一致。不新增 SSE 事件类型、不改表结构、不重建索引，Java 侧零改动。
  落地：① `settings.py` 新增 `MultiAgentSettings`（`enabled=false`、`max_subtasks=3`、`planner_timeout_s=8`、`planner_max_tokens=512`、`executor_timeout_s=30`、`executor_max_tokens=512`、`aggregate_max_tokens=2048`），`config/application.yaml` 同步默认段。② `runtime/state.py` 新增 `subtasks`/`subtask_results`/`agent_stats` 三个字段并在 `initial_state()` 初始化。③ `runtime/nodes.py` 抽出 `build_retrieval_options(cfg)` 供子任务复用（完整继承 M23~M29 的分解、图谱、融合、分层、改写、多向量参数），`_stream_answer` 新增 `max_tokens` 参数支持聚合者独立配额。④ 新建 `runtime/multi_agent.py`：`_planner_prompt` 要求输出 `{"subtasks":[{"title","instruction","kbNeeded"}]}`，`_parse_plan()` 截取首个 `{` 到末个 `}` 解析并校验、截断（title 40 / instruction 300 / 上限 `max_subtasks`）；非法或超时回退 `_rule_split()`（按 `；;。\n?？!！` 切片，过滤 <2 字，超限时尾部合并）；`executors_node` 用 `asyncio.Semaphore` + `asyncio.gather` 并发，`_run_subtask()` 独立 `retrieve()` + `pack_context()` + `complete_chat`，超时记 `timeout`、异常记 `failed`，互不影响；`_renumber()` 以 chunkId→全局编号映射重写子任务结论中的 `[n]`，不可映射的标记丢弃；`aggregator_node` 合并全部命中重新打包，先 emit 全局 `citation` 再流式生成，usage 三段合并。⑤ `runtime/graph.py` 新增 `build_team_graph()`/`run_team_graph()`（prepare→planner→executors→aggregator→finalize），`runtime/engine.py` 按 `use_team = route == "deep" and settings.multi_agent.enabled` 选择执行器，`turn_start` 日志新增 `multiAgent` 标记。
  验收：新增 `tests/test_runtime_multi_agent.py` 13 用例（默认配置保持单 Agent、`MULTI_AGENT__ENABLED=true` 环境变量覆盖生效、规划者解析 JSON 计划、非法输出回退规则切分、规划超时回退规则切分、规则切分尊重上限、解析计划尊重上限、两子任务 0.05s 并发总耗时 <0.09s、单子任务失败不阻塞其他、执行者超时隔离、聚合者先 citation 后 token 且编号重写正确、token 仅由聚合者产生、无知识库时执行者走空上下文），全量 `pytest` 327 passed（基线 314 + 13，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（差旅报销知识库，query「差旅住宿标准是多少？报销需要提交哪些材料？」）：默认 OFF 时 events 为 143 token + 3 citation，answer 含 `[1]`，usage 355/143，durationMs 4240，与 M29 一致；`MULTI_AGENT__ENABLED=true` 重启后规划出 2 个子任务，日志 `multi_agent_plan`、`multi_agent_executors_end succeeded=2 failed=0`、`multi_agent_aggregate_end` 齐全，events 139 token + 3 citation，usage 1416/292，durationMs 7580；将 `MULTI_AGENT__PLANNER_TIMEOUT_S=0.001`、`MULTI_AGENT__EXECUTOR_TIMEOUT_S=0.001` 后日志出现 `multi_agent_planner_timeout` 与两次 `multi_agent_executor_timeout`，`succeeded=0 failed=2`，聚合仍输出 63 token、3 条 citation，`done.finishReason=stop`，usage 410/63，durationMs 4950，降级路径正常。走查临时文件已清理，服务已按默认配置（多智能体关闭）重启运行在 8000。
  文档同步：docs/03 §13 路线表标注「多智能体协作已交付 M30」并新增 §13.9；docs/04 §3.1 设计选择表由「放弃」改为「采用（轻量团队模式，M30）」，新增 §3.12（团队图、引用重编号、token 不交错、成本与降级、对 Java 透明、走查数据），§13.1 参数表新增 7 项；docs/05 §13.2 I-02 响应补充 M30 说明（事件契约不变、citation 统一重编号、token 仅聚合节点、usage 三段合并、单任务失败不影响整体）。

### M29 交付项（2026-11-03）

- [x] **高级检索：多向量 / ColBERT 式表示（三期第七项）** — 已完成（2026-11-03）
  说明：当前嵌入只有 `BAAI/bge-m3` 的切片级单向量，查询与切片各自压成一个点，细粒度词项匹配（「住宿标准」中的「住宿」与「标准」分别落在不同切片）只能靠单点相似度近似。真 ColBERT 需要 token 级向量与独立索引，现有嵌入服务不提供。本轮采用「晚期交互近似」：查询侧扩成多向量（改写问题 + 子查询 + 同义扩展文本），文档侧按 payload `parent_id` 聚合同父块多条子切片向量，用 MaxSim 做细粒度匹配，作为第 5 条召回路参与 RRF；不重建索引、不改表、不新增向量库集合。
  落地：① 新建 `rag/retrieve/multivec.py`：`build_query_texts()`（按「改写问题 → 子查询 → 同义扩展文本」顺序去重、空白归一、单条截断 200 字符、上限 `multivec_max_queries`）；`collect_documents()`（从 Qdrant 结果提取 `DocVector`，跳过缺 `vector`/`chunk_id` 的记录）；`cosine()`（维度不一致或零向量返回 0）；`maxsim_documents()`（按 `parent_id` 分组，父块得分取组内子切片最优 MaxSim，再对查询向量维取 max，支持 `min_score` 过滤与 `limit` 截断，返回命中与父块组数）。② `rag/qdrant.py` 的 `search()` 新增 `with_vector: bool = False`，仅在需要时向 Qdrant 追加 `with_vector`，默认请求体与 M28 完全一致。③ `rag/retrieve/service.py`：`RetrievalOptions` 新增 5 项；`retrieve()` 在分解完成后构建 `multivec_texts`，gather 由 4 路扩为 5 路（dense/sparse/graph/synonym/multivec）；新增 `_multivec_route()`（依赖未就绪记 `unavailable`、嵌入失败记 `embed_failed`、按知识库并发检索且需全部失败才记 `search_failed`、无向量记 `no_vector` 视为正常空路）；`fuse_routes()` 新增 `multivec_routes`/`multivec_weight`，multivec 通道只累加 `dense_contrib`，保持 `contributions` 四分量与 `denseRank` 语义不变。④ `RetrievalResult`/`to_dict()` 新增 `multiVecInfo`（`enabled`/`queryCount`/`queryVectors`/`docTopK`/`docVectorCount`/`parentGroups`/`hitCount`/`weight`/`minScore`/`reason`/`maxsimHits` 前 5 条明细），`timings` 新增 `multivec`，失败追加 `degraded=["multivec_failed"]`。⑤ `settings.py`、`config/application.yaml` 新增 `multivec_enabled`（默认 false）、`multivec_max_queries`（4，1~8）、`multivec_doc_top_k`（20，1~100）、`multivec_weight`（0.8，0~10）、`multivec_min_score`（0.0，0~1）；`api/rag.py` 调试参数新增 `options.multivec`（请求级覆盖总开关），`runtime/nodes.py`、`workflow/engine.py` 调用点全部透传。⑥ 默认关闭时不额外嵌入、不请求 `with_vector`、不参与融合，排序与 M28 完全一致。
  验收：新增 `tests/test_rag_multivec.py` 13 用例（配置默认关闭、关闭时等价 M28 且无额外嵌入与 `with_vector`、开启后第 5 路贡献 `(1.0+0.8)/61`、权重参数生效、父块聚合取最佳子切片与 `childCount`、`min_score` 过滤、嵌入失败 `embed_failed`、检索失败 `search_failed`、依赖不可用 `unavailable`、`fuse_routes` 中 multivec 并入 `dense_contrib` 且 `denseRank` 保持 0、`build_query_texts` 去重与上限、`maxsim_documents` 单元、`collect_documents` 跳过缺向量），全量 `pytest` 314 passed（基线 301 + 13，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（差旅报销知识库，查询「住宿标准是什么」）：默认关闭时 `multiVecInfo.enabled=false`、`hitCount=0`、`timings.multivec=0`，Top1 RRF 0.045902、`contributions={dense:0.016393,sparse:0.016393,graph:0.013115,expand:0.0}`，与 M28 逐项一致；`RETRIEVAL__MULTIVEC_ENABLED=true` 重启后 `queryCount=1`、`docVectorCount=4`、`parentGroups=4`、`hitCount=4`、`timings.multivec=1003ms`、`degraded=[]`，Top1 RRF 升至 0.059016（`dense` 由 0.016393 升至 0.029508），`maxsimHits[0]={chunkId:01M62MWWGRVW1V34BV2XAABRX9, score:0.646, queryIndex:0, childCount:1}`；服务保持开启时以请求级 `options.multivec=false` 复跑，Top1 回到 0.045902、`timings.multivec=0`，开关优先级的降级路径正常。走查临时文件已清理，服务已按默认配置（多向量关闭）重启运行在 8000。
  文档同步：docs/03 §13 路线表标注「多向量 / ColBERT 式表示已交付 M29」并新增 §13.8；docs/04 新增 §7.19（晚期交互近似）、§13.4 参数表新增 5 项；docs/05 §13.4 I-07 请求补 `options.multivec`，响应补 `multiVecInfo`、`timings.multivec`、`degraded.multivec_failed`，并在 `contributions` 说明中标注 multivec 通道并入 `dense` 分量。

### M28 交付项（2026-11-03）

- [x] **高级检索：查询改写与同义词扩展（三期第六项）** — 已完成（2026-11-03）
  说明：多轮对话中的指代与省略（「它的标准是多少」「上面那条」）直接检索会失焦；制度文本存在同义写法（报销/报账、住宿/酒店、差旅/出差），BM25 严格词面匹配会漏召回。本轮在检索入口增加「LLM 改写 → 字典同义扩展」两级预处理，改写问题贯穿分解/稠密/稀疏/图/重排，扩展词只追加一条稀疏路，不改稠密输入与重排口径。
  落地：① 新建 `rag/retrieve/rewrite.py`：`needs_rewrite()`（指代词命中，或长度 < `rewrite_min_chars` 且有历史）、`llm_rewrite()`（3s 超时，调用 `complete_chat`）、`parse_llm_rewrite()`（去 ``` 围栏、JSON 校验、长度 ≤ 原问题 × `rewrite_max_multiplier`、keywords 去重截断 5 个）、`expand_synonyms()`（子串命中触发词、扩展词去重且跳过已出现词、上限 `synonym_max_expansions`）、`merge_keywords()`/`build_expansion_text()`、`RewriteCache`（LRU + TTL）与 `rewrite_query()` 统一入口。② `rag/retrieve/service.py`：`RetrievalOptions` 新增 12 项配置；`retrieve()` 新增 `llm`/`history` 入参，改写先于分解，`search_query` 贯穿全链路；4 路并发新增 `_synonym_route()`（仅稀疏）；扩展路以 `sparse_weight × synonym_weight` 并入 RRF，贡献记入 `contributions.expand` 保持字段集不变；`RetrievalResult`/`to_dict()` 新增 `rewriteInfo`，`timings` 新增 `rewrite`/`synonym`，失败追加 `degraded=["rewrite_failed"]`。③ `settings.py`、`config/application.yaml` 新增 12 项配置并内置 6 组同义词；`api/rag.py` 请求新增 `history`、`options.rewrite` 改为总开关；`runtime/nodes.py` 从会话状态提取用户历史并透传，`workflow/engine.py` 同步透传。④ `rewrite_enabled` 默认 `false`，关闭时不调模型、不发扩展路，排序与 M27 完全一致。
  验收：新增 `tests/test_rag_rewrite.py` 16 用例（配置默认关闭、关闭时等价 M27 且 BM25/嵌入只用原问题、指代+历史触发 LLM 改写并贯穿子查询/嵌入/重排、长问句无指代不触发、短问句无历史不触发、LLM 异常与非法 JSON 回退、超长改写拒绝、同义扩展新增稀疏路与 `synonymMatched`/`synonymTerms`/`expansionQuery`、扩展权重贡献 0.6/61、`synonym_enabled=false` 不扩展、缓存命中第二次不再调模型、`needs_rewrite` 四分支、`parse_llm_rewrite` 围栏与非法输入、`expand_synonyms` 去重与上限、`RewriteCache` TTL 过期），全量 `pytest` 301 passed（基线 285 + 16，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（差旅报销知识库，查询「住宿标准是什么」）：`rewrite_enabled=false` 时 `rewriteInfo.enabled=false`、`synonymTerms=[]`、`timings.synonym=0`、fused 4 条，与 M27 一致；开启后 `synonymMatched=["住宿"]`、`synonymTerms=["酒店","住宿费"]`、`synonymHits=1`、`expansionQuery="住宿标准是什么 酒店 住宿费"`，Top1 RRF 由 0.045902 升至 0.055738（新增 `contributions.expand=0.009836` = 0.6/61），`degraded=[]`；LLM 改写走查（query「它适用于哪些员工以及需要哪些材料」+ 上一轮 history）得到 `method=llm`、`rewritten` 正确补全、`keywords` 3 个、`timings.rewrite=1331ms`、`degraded=[]`，同样请求复跑 `cacheHit=true`、`timings.rewrite=0`；短问句「它的标准是多少」因改写超 2 倍长度限制按契约回退 `rewrite_failed`，验证降级路径正常。走查临时文件已清理，服务已按默认配置（改写关闭）运行在 8000。
  文档同步：docs/03 §13 路线表标注「查询改写与同义词扩展已交付 M28」并新增 §13.7；docs/04 §7.2 补充 M28 实现细则、新增 §7.18（同义词扩展）、§13.4 参数表新增 11 项（`rewrite_timeout_s` 由原 `_ms` 口径校正）；docs/05 §13.4 I-07 请求补 `history`，响应补 `rewriteInfo`、`timings.rewrite/synonym` 与字段说明，更新「改写未接入」的过期说明与 Redis 缓存口径。

### M27 交付项（2026-11-03）

- [x] **高级检索：分层检索（三期第五项）** — 已完成（2026-11-03）
  说明：子块召回负责精度、父块回溯负责完整度，但候选排序始终只看子块自身分数：同一父块下多条切片无法体现父块级证据强度，命中切片之外的兄弟切片也不会进入重排候选。本轮在检索期增加「父块层聚合 → 切片层补齐」两级视图，复用既有 `chunk_meta.level/parent_id/seq`，不新增表、不改索引。
  落地：① `rag/retrieve/service.py` 新增 `_layer_expand()`：在 M25 同父块抑制之前，对完整融合结果按 `parent_id` 聚合，父块得分取该父块下最高子块的 RRF 并记录 `childHits`，按得分取前 `layer_parent_top_k`；对入选父块查询同 `parent_id`、`level=1`、`enabled=1` 的兄弟切片，按 `seq` 与父块内最高分子块的距离升序取前 `layer_sibling_limit` 条，已在抑制后候选中存在的切片不再补入。② 兄弟切片以「父块最高分 × `layer_sibling_weight`」作为融合分数并入候选，贡献记入 `contributions.expand` 保持字段集不变；`_merge_layer()` 按 RRF 重排后继续走候选池裁剪、重排与父块回溯。执行位置在抑制之后、候选池裁剪之前，补入切片参与重排但不回退抑制决策。③ `_load_contents()` 增查 `seq` 作为兄弟距离锚点；`RetrievalResult`/`to_dict()` 新增 `layerInfo`（`enabled`/`parentTopK`/`parentCount`/`selectedParentCount`/`siblingLimit`/`siblingWeight`/`siblingCount`/`parents`）与 `timings.layer`，SQL 失败只追加 `degraded=["layer_failed"]`。④ `RetrievalOptions`、`settings.py`、`config/application.yaml` 新增 `layer_enabled`（默认 false）、`layer_parent_top_k`（默认 5）、`layer_sibling_limit`（默认 1）、`layer_sibling_weight`（默认 0.4）；`api/rag.py` 调试参数新增 `options.layer`，`runtime/nodes.py`、`workflow/engine.py` 调用点全部透传。⑤ 默认关闭时不发兄弟切片 SQL，排序与 M26 完全一致。
  验收：新增 `tests/test_rag_layer.py` 9 用例（配置默认关闭、关闭时无兄弟 SQL 且 `contributions` 字段集不变、父块按最高子块聚合、按 seq 距离取最近兄弟、兄弟分数按父块最高分×权重、`parentTopK` 截断、无父块命中跳过、`siblingLimit=0` 不补齐、SQL 失败降级），全量 `pytest` 285 passed（基线 276，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（差旅报销知识库，查询「住宿标准」）：`options.layer=false` 时 `layerInfo` 全零、fused 4 条、reranked 3 条；`options.layer=true` 时 `parentCount=4`、`selectedParentCount=4`、Top 父块 `score=0.045902`、`siblingCount=1`，补入兄弟切片分数 `0.018361`（= 0.045902 × 0.4），fused 升至 5 条且该切片由第 2 位进入 rerank 第 1 位，`degraded=[]`。走查用 2 条临时兄弟切片已物理删除（`chunk_meta` 恢复 8 条，`M27%` 计数为 0），删除后重跑 `options.layer=true` 得到 `siblingCount=0`、`parents` 明细正常，服务已按默认配置（分层检索关闭）运行在 8000。
  文档同步：docs/03 §13 路线表标注「分层检索已交付 M27」并新增 §13.6；docs/04 新增 §7.17（分层检索）、§13.4 参数表新增 4 项；docs/05 §13.4 I-07 请求补 `options.layer`，响应补 `layerInfo`、`timings.layer`、`layer_failed` 与字段说明。

### M26 交付项（2026-11-03）

- [x] **高级检索：图谱增强深化（三期第四项）** — 已完成（2026-11-03）
  说明：M24 的实体图只有「实体直达 + 一跳扩展」，边权重恒为 1。跨文档的链式关联需要两跳才能覆盖，同义表述（如「差旅」与「差旅费」）被拆成不同节点导致召回断裂，弱关系与强关系同权也会稀释图路排序。本轮在既有「切片-实体」二分图内补齐多跳扩展、别名归并、边置信度过滤与图路加成，不引入图数据库与实体间关系表。
  落地：① `rag/graph.py` 新增 `apply_aliases()`（别名键值统一 `normalize_entity`，归并去重保序）；`build_document_graph()` 新增 `aliases` 参数，入库时应用别名并按实体在本文档切片中的出现频次计算边权重 `min(1.0, 0.6 + 0.1 × 次数)`；`query_entities()`/`expand_neighbors()` 新增 `min_weight`，仅在 `> 0` 时追加 `ce.weight >= %s` / `ce2.weight >= %s`，默认 SQL 与 M24 完全一致。② `rag/retrieve/service.py` 的 `_graph_expand()` 改为按 `graph_expand_hops`（1~2）逐层扩展，第二跳排除种子与第一跳已命中切片，每跳独立成 route；`fuse_routes()` 新增 `graph_bonus`（按 `hit.score / 本路最大 score` 归一化后并入 `contributions.graph`）与 `expand_weights`（按跳分别取 `graph_weight × graph_expand_decay^hop`）；`RetrievalResult`/`to_dict()` 新增 `graphInfo`（`enabled`/`hops`/`hopCounts`/`minWeight`/`aliasCount`/`bonus`）。③ `RetrievalOptions`、`settings.py`、`config/application.yaml` 新增 `graph_expand_hops`（默认 1）、`graph_entity_aliases`（默认空）、`graph_min_weight`（默认 0.0）、`graph_bonus`（默认 0.0）；`rag/ingest/service.py` 透传别名，`api/rag.py`、`runtime/nodes.py`、`workflow/engine.py` 三处调用点全部透传。④ 四项默认值下融合排序与 M24 完全一致，可逐项开启对比。
  验收：新增 `tests/test_rag_graph_enhance.py` 12 用例（别名归并与去重、无配置原样返回、入库别名合并与频次权重、权重过滤 SQL 与默认不追加条件、图路加成排序、按跳扩展权重、两跳扩展与回跳排除、默认参数 `graphInfo`、别名与 bonus 集成），全量 `pytest` 276 passed（基线 264，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（差旅报销知识库，31 实体/31 边）：默认配置下 `graphInfo={enabled:true,hops:1,hopCounts:[0],minWeight:0.0,aliasCount:0,bonus:0.0}`，`graphEntities=["差旅","报销","标准"]`，fused Top1 RRF 0.045902、`contributions.graph=0.013115`，与 M24 公式一致；以临时桥接实体构造「切片C→切片B→切片D」链并用 `seeds=1`、`hops=2` 走查，`hopCounts=[1,1]`、扩展命中 score 分别为 0.5 与 0.25（decay²），`graph_bonus=0.5` 时 Top1 的 `contributions.graph` 由 0.013115 升至 0.513115；`graph_min_weight=0.8` 时第二跳权重 0.6 的弱关系被过滤、`hopCounts=[1,0]`；查询「出差报销标准」在别名 `{"出差":"差旅"}` 下 `graphEntities` 归并为 `["差旅","报销","标准"]`，恢复默认后回到 `["出差","报销","标准"]`。走查后临时实体与边已物理删除，库内恢复 31 实体/31 边，服务已按默认配置重启（四项新能力默认关闭/为 1 跳）。
  文档同步：docs/03 §13 路线表标注「图谱增强深化已交付 M26」并新增 §13.5；docs/04 新增 §7.16（图谱增强深化）、§13.4 参数表新增 4 项；docs/05 §13.4 I-07 响应补 `graphInfo` 与字段说明、`graphExpanded` 补充两跳扁平输出语义。

### M25 交付项（2026-11-03）

- [x] **高级检索：多路召回融合优化（三期第三项）** — 已完成（2026-11-03）
  说明：M23/M24 把召回路从单路扩到「分解 × 稠密/稀疏/图谱」，但融合仍是固定权重、逐条透出。词面特征强的查询（编号、英文缩写、精确数值、引号短语）容易被稠密语义路稀释；同一父块的多条子切片与正文近重复切片会占据多个候选位，挤压结果多样性。本轮只改融合层：自适应路权重、融合期去重与单文档配额、贡献明细可解释，检索与生成链路不变。
  落地：① `rag/retrieve/service.py` 新增 `adaptive_weights()`：抽取 `digits`/`latin`/`quoted` 三类查询特征，命中任一特征时稀疏权重按 `min(1 + 0.2 × 特征数, 1.6)` 放大；无特征且问题长度 ≥ 24 字时稠密权重 ×1.3；权重只作用于 `w_i/(k+rank)` 的分子，`rrfK` 与融合公式不变。② `Hit` 新增 `dense_contrib`/`sparse_contrib`/`graph_contrib`/`expand_contrib`，`fused_dict()` 输出 `contributions` 四路 RRF 分量；`fuse_routes()` 在累加时按路记账，扩展路仍写 `graphRank` 但分量单独计量。③ 新增 `suppress_fused()`：按 `parent_id` 保留同父块中融合排名最高的一条（其余记 `duplicate` 并给出 `duplicateOf`）→ 对正文计算 64 位 SimHash（`blake2b` digest_size=8、字符二元组、剔除非字母数字），汉明距离 ≤ `fusion_simhash_distance` 判定近重复 → 按 `doc_id` 施加 `fusion_doc_quota` 单文档上限（超出记 `quota`）；空正文不参与相似度比较。抑制在正文回填后、`candidate_pool` 裁剪前执行，避免去重后候选不足。④ `RetrievalResult`/`to_dict()` 新增 `fusion` 对象（`adaptiveEnabled`/`dedupeEnabled`/`denseWeight`/`sparseWeight`/`features`/`denseMultiplier`/`sparseMultiplier`/`docQuota`/`simhashDistance`/`suppressedCount`/`suppressed`）与 `timings.suppress`。⑤ `settings.py`、`config/application.yaml` 新增 `fusion_adaptive_enabled`、`fusion_dedupe_enabled`（默认 true）、`fusion_doc_quota`（默认 3，1~20）、`fusion_simhash_distance`（默认 3，0~32）；`api/rag.py` 调试参数新增 `options.fusion`（同时控制自适应与抑制），`runtime/nodes.py`、`workflow/engine.py` 调用点全部透传。
  验收：新增 `tests/test_rag_fusion.py` 10 用例（数字/英文特征稀疏加权、长语义问句稠密加权、短问题零权重不变、四路 contributions 与 `fused_dict`、同父块/近重复抑制、单文档配额、空正文不判重、自适应改变排序、关闭开关恢复 M24 等权平局、抑制调试视图与 `result.fused` 裁剪），全量 `pytest` 264 passed（基线 254，运行时以 `PYTHONDONTWRITEBYTECODE=1` 避免沙箱写缓存失败）。真实 8000 走查（差旅报销知识库）：`options.fusion=false` 时 `features=[]`、`denseWeight/sparseWeight=1.0/1.0`，fused 顺序 `GRVW, FYEW, GBH8, H4WK`；查询含「500」时 `features=["digits"]`、`sparseWeight=1.2`，排序不变但各项 `contributions` 同步放大（GRVW 的 sparse 由 0.016393 升至 0.019672），`timings.suppress` 有值；长语义问句时 `features=[]`、`denseWeight=1.3`，Top1 由 `GRVW`（0.07213）变为 `H4WK`（0.07347），稠密加权按预期生效。该知识库仅 4 篇文档、8 条切片且只有子块进入 Qdrant，`suppressedCount` 为 0、无 false positive；同父块/近重复/超配额分支由单测覆盖。未产生业务数据，走查临时文件已清理，服务保持默认配置运行（融合开关默认开启）。
  文档同步：docs/03 §13 标注「融合优化已交付 M25」并新增 §13.4；docs/04 §7.12 补充 `suppressedCount`/`fusionFeatures` 打点、新增 §7.15（多路召回融合优化）、§13.4 参数表新增 4 项；docs/05 §13.4 I-07 请求补 `options.fusion`，响应补 `fused[].contributions`、`fusion` 对象、`timings.suppress` 与字段说明。

### M24 交付项（2026-11-03）

- [x] **高级检索：图谱增强（三期第二项）** — 已完成（2026-11-03）
  说明：M23 交付查询分解与多路召回后，稠密/稀疏仍只按语义与词面相似度召回，对「同一概念的邻近切片」不敏感（如标准条款与审批流程分处不同切片）。本轮补一条轻量实体图召回路，作为额外 route 参与 RRF，不引入外部图数据库。
  落地：① 新增 `projects/agent/backend/src/main/resources/db/migration/V28__rag_entity_graph.sql`，建立 `rag_entity`（实体，`uk_entity_kb_name`）与 `rag_chunk_entity`（切片-实体边，`(chunk_id, entity_id)` 联合主键）两张表。② 新增 `agenthub_ai/rag/graph.py`：`extract_entities()` 用 `jieba.posseg` 取名词与 `vn/v/eng`，停用词表压掉疑问词与泛化动词，长度 2~32、去重保序、每切片上限 12；`entity_id()` 用 `sha1(kb_id:name)[:26]` 确定性生成；`build_document_graph()` 先按 `(kb_id, doc_id, index_version)` 删旧边再批量写实体与边；`query_entities()` 按命中实体数排序做实体直达；`expand_neighbors()` 按共享实体数取一跳邻居。③ `rag/ingest/service.py` 在 BM25 分片成功后调用图谱构建，`IndexOutcome`/日志/响应新增 `entityCount`、`linkCount`，构建异常只记 `graph_build_failed` 不阻断入库。④ `rag/retrieve/service.py` 三路并发（稠密/稀疏/图路由），`fuse_routes()` 支持 `graph_routes`/`expand_routes` 与 `graph_rank`；首轮融合后取头部 `graph_expand_seeds`（默认 3）做一次一跳扩展，扩展路按 `graph_weight × graph_expand_decay` 衰减后二次融合；`RetrievalResult`/`to_dict()` 新增 `graph`、`graphExpanded`、`graphEntities`、`fused[].graphRank`、`timings.graph`，图查询失败只追加 `graph_failed`。⑤ `settings.py`、`config/application.yaml` 新增 8 个 `retrieval.graph_*` 配置；`api/rag.py` 调试参数新增 `options.graph`，`runtime/nodes.py`、`workflow/engine.py` 调用点全部透传。
  验收：新增 `tests/test_rag_graph.py` 13 用例（实体抽取/停用词/去重截断、实体主键确定性、图谱构建写删幂等、空内容跳过、图查询与扩展 SQL 参数、图路由参与 RRF、图查询失败降级、关闭图路不触发 SQL、头部一跳扩展、仅图路命中的融合），全量 `pytest` 254 passed（基线 241）；过程中修复 `candidate_ids` 把 `graph_hits`/`expanded` 多包一层 list 导致 `AttributeError` 的缺陷。真实 8000 走查（差旅报销知识库 4 篇文档，先按 V28 脚本建表）：`/internal/v1/ingest/index` 重建 4 篇文档图谱，返回 `entityCount/linkCount` 分别为 12/12、2/2、12/12、5/5，库内共 31 实体、31 条边；`/internal/v1/retrieval/debug` 查询「差旅住宿标准和报销审批流程是什么？」时，`graph=true` 抽取实体 `["差旅","住宿","标准","报销","审批","流程"]`、图路命中 1 条（命中 5 个实体），fused Top1 的 RRF 由 0.065574 提升到 0.078689，`timings.graph=69ms`、`degraded=[]`；`graph=false` 时 `graphEntities=[]`、`timings.graph=0`、Top1 结果不变。一跳扩展以临时邻居切片验证：`graphExpanded` 返回该邻居（score 2.0 = 4 个共享实体 × 0.5 衰减），并以 RRF 0.019461 进入 fused；验证后临时切片与边已物理删除，库内恢复 31 实体/31 边，服务保持默认配置运行（图谱默认开启）。
  文档同步：docs/03 §13 标注「图谱增强已交付 M24」并新增 §13.3；docs/04 §7.1 链路图加入图路由与一跳扩展、新增 §7.14、§13.4 参数表新增 8 项；docs/05 §4.3 新增两张图谱表 DDL、§13.3 I-03 响应补 `entityCount`/`linkCount`、§13.4 I-07 补 `graph` 开关与 `graphEntities`/`graph`/`graphExpanded`/`graphRank`/`timings.graph`/`graph_failed`。

### M23 交付项（2026-11-03）

- [x] **高级检索：查询分解 + 多路召回（三期首项，图谱增强未做）** — 已完成（2026-11-03）
  说明：docs/03 §13 三期规划「高级检索：查询分解、多路召回、图谱增强」。此前一个问题只做一次检索，复合问句的后半问（如「另外住宿超标如何处理？」）会被前半问语义稀释；本轮先交付查询分解与多路召回，图谱增强留待后续。
  落地：① 新增 `rag/retrieve/decompose.py`：规则分解先按强分隔符（`；？！。` 与换行）切段，再在段内按并列连接词切分，并列词仅在每段都不短于 `decompose_min_sub_chars` 时采用；子查询去重保序、上限 `decompose_max_queries`（默认 3，超出时尾段合并进最后一条），拆出 ≥ 2 条且原问题不短于 `decompose_min_chars` 才生效。LLM 分解为可选（`decompose_llm_enabled` 默认 false，`decompose_timeout_s` 默认 3s），失败或输出非法时回退规则并追加 `decompose_failed`。② `rag/retrieve/service.py` 新增 `fuse_routes()`：所有子查询合并为一次批量嵌入，按「子查询 × 知识库」并发检索 Qdrant 与 BM25，单路内去重排序截断并记录路内排名，跨路按 `RRF(d)=Σ w_i/(k+rank_i)` 累加（rank 取该路最优名次）；融合后先按 `candidate_pool`（默认 20）裁剪召回池，再取前 `rerank_candidates`（默认 12）送重排，重排仍使用原问题。`dense`/`sparse` 调试视图由多路结果 `_flatten` 去重合并。③ `settings.py` 与 `config/application.yaml` 新增 `candidate_pool`、`decompose_enabled`、`decompose_max_queries`、`decompose_min_chars`、`decompose_min_sub_chars`、`decompose_llm_enabled`、`decompose_timeout_s`；`api/rag.py`、`runtime/nodes.py`、`workflow/engine.py` 三处调用点全部透传，`RetrievalResult` 新增 `subQueries`/`decomposeMethod`，`timings` 新增 `decompose`，调试接口新增 `options.decompose` 开关。④ `RetrievalOptions` 新增对应字段，默认值保持原有单路行为不变。
  验收：新增 `tests/test_rag_decompose.py` 14 用例（规则拆分、简单问题不拆、短片段安全回退、`max_queries` 合并、LLM 围栏解析、分解关闭、LLM 失败回退并标记 degraded、LLM 有效输出、多路一次批量嵌入、跨路去重融合顺序、候选池/重排两级裁剪、debug `decompose` 透传），全量 `pytest` 241 passed（基线 227）。真实 8000 走查（`/internal/v1/retrieval/debug`，差旅报销知识库）：分解关闭时 `subQueries` 仅 1 条、`decomposeMethod=none`，`timings` 为 dense 1099ms / sparse 1094ms / rerank 155ms / pack 154ms，fused 4 条、reranked 3 条；分解开启后规则拆出 `["差旅报销的住宿标准","发票提交时限分别是什么","住宿超标如何处理"]`、`decomposeMethod=rule`，`timings` 为 decompose 0ms / dense 183ms / sparse 14ms / fusion 0ms / rerank 115ms / pack 123ms，fused 4 条无重复、Top1 仍为差旅报销制度切片（rerank 0.9891），Top2/Top3 与关闭时一致，说明该语料下未引入质量下降；简单问题「住宿标准是多少」仍为 `decomposeMethod=none` 单路，行为不变。上述密集阶段差异含首次调用的冷启动/缓存影响，仅作趋势参考。走查临时请求/响应文件位于系统临时目录，已可清理；未产生业务数据，服务保持默认配置运行。
  文档同步：docs/03 §13 标注「查询分解、多路召回已交付 M23」并新增 §13.2；docs/04 §7.1 链路图更新、新增 §7.13（查询分解与多路召回）、§7.12 补打点字段、§13.4 参数表新增 6 项；docs/05 §13.4 I-07 请求/响应补 `decompose`、`subQueries`、`decomposeMethod`、`decompose` 耗时与 `decompose_failed`。

### M22 交付项（2026-11-03）

- [x] **多实例运行与网关：SSE 跨节点停止生成 + 定时任务分布式互斥 + Nginx SSE 配置** — 已完成（2026-11-03）
  说明：docs/03 §13 二期规划「部署与多实例：引入网关、会话外部化、SSE 跨节点路由」，docs/05 §17.1 P-06 记录「入库锁、检查点、并发计数均假设单实例」。此前取消句柄与定时任务均只存在于单进程内，扩到多实例后停止生成会落到错误节点失效，公告发布、用量汇总、生命周期清理等任务会在每个实例重复执行。
  落地：① `StreamRegistry` 重写为「本地句柄 + Redis 归属登记」：`register` 写入 `agenthub:stream:running:{messageId}`=userId（TTL 10 分钟），`cancel` 命中本地直接取消、否则校验归属后向 `agenthub:stream:cancel` 发布 messageId，新增 `StreamCancelConfig` 为每个实例注册 `RedisMessageListenerContainer`，只有持有连接的节点响应广播；`unregister` 同步清理 Redis 键；Redis 异常时降级为本节点可停止，不阻断生成。② 新增 `common/lock/DistributedLock`，采用领导权租约：空闲时 `SET NX PX` 抢占并写入节点 token，token 一致时 `EXPIRE` 续约、不一致时跳过，不主动释放，持有者宕机后由 TTL 过期触发接管；Redis 不可用时降级本地执行。③ `UsageAggregationJob`（2）、`ReconciliationJob`（3）、`LifecycleCleanupJob`（4）、`AnnouncementPublishJob`（1）、`AttachmentCleanupJob`（1）、`SystemCheckJob`（2）、`IngestService.advanceMockPipeline`（1）共 8 处定时任务接入，租约 TTL 统一调整为大于调度间隔（1 分钟任务 5 分钟、5 分钟任务 15 分钟、小时任务 2 小时、每日任务 26 小时、Mock 流水线 10 秒）；`PythonHealthMonitor` 保留每节点独立探测，不参与互斥。④ 新增 `deploy/nginx.conf` 双实例网关示例：`least_conn` upstream 8080/8081、SSE 路由 `proxy_buffering off`/`gzip off`/`X-Accel-Buffering no`/`proxy_read_timeout 600s`，普通 API 走通用 `location /api/`。
  验收：新增 `DistributedLockTest` 4 用例（首次抢占、他节点跳过、本节点续约、Redis 异常降级）与 `StreamRegistryTest` 6 用例（本地取消与越权、登记/清理 Redis 键、跨节点归属校验广播、归属不符、广播只取消本地任务、Redis 故障降级）；全量 `mvn -o test` 290 passed、`pytest` 227 passed。真实双实例走查（同一 MySQL/Redis，8080 + 8081，锁日志 DEBUG）：在 8080 发起含「工具超时」的 SSE，`start.messageId` 对应 Redis 键存在且 `TTL=600`；在 8081 调用 `POST /api/v1/messages/{id}/stop` 返回 `stopped=true`，8080 日志输出「收到跨节点取消广播 messageId=… userId=…」并在 11s 内输出「SSE 生成中止 stoppedByUser=true」，库中助手消息为 `interrupted`，Redis 键随流结束被删除；锁日志显示 `job:ingest:mock-pipeline` 由 8080 获得 leadership 并续约 14 次、8081 连续 15 次输出「其他节点持有分布式锁，跳过本次执行」，`job:announcement:publish` 也仅由 8080 执行。走查会话、消息、`message_version` 已物理清理，Redis `job:*` 与 `agenthub:stream:*` 键已删除，8081 已停止，8080 已恢复默认 Mock 配置单实例运行。
  文档同步：docs/03 §13 标注 M22 已交付并新增 §13.1（多实例与网关）、AR-07 更新；docs/04 新增 §3.11（多实例与跨节点取消）与 §13.9（Redis 键/频道/租约键表）；docs/05 §17.2 将原 P-06 移入已关闭事项。

### M21 交付项（2026-11-03）

- [x] **模型路由：按任务复杂度在 economy / quality 两档选择模型** — 已完成（2026-11-03）
  说明：docs/03 §13 二期规划「模型路由，按任务复杂度选择模型，平衡成本与质量」；此前所有对话固定使用 `agent.model`，长文深度问题与简单问题同价，成本与质量无法分层。
  落地：Java 新增 `ModelRouter`，按「deep +40 / fast +10、长文 +20（过半 +10）、选库 +15、附件 +10、已授权工具 +10」打分（0~100），决策顺序为：开关关闭→默认模型、fast 或已降级→economy、低于 `quality-min-score`（默认 60）→economy、含工具且质量档不支持工具→economy、其余→quality；`AppProperties.Agent` 新增 `modelRouting`（`AGENT_MODEL_ROUTING_ENABLED/ECONOMY/QUALITY/QUALITY_MIN_SCORE/LONG_CONTENT_CHARS/QUALITY_SUPPORTS_TOOLS`，默认关闭）。`ChatStreamService` 在发送与重新生成入口计算模型并写入 `StreamContext`，SSE `start.model`、`message_version.model` 与上游请求统一使用路由结果；`AgentStreamRequest` 新增 `model`，`HttpAgentStreamClient` 优先透传请求模型、缺省回退构造器默认值。Python 侧 `settings.py` 新增 `ModelRoutingSettings`（enabled/allowed_models/profiles）与 `ModelProfileSettings`（max_tokens/temperature/supports_temperature），`runtime/engine.resolve_model` 对白名单外模型回退 `default_model`，`runtime/nodes` 与 `llm/deepseek.stream_chat` 按档位套用 `max_tokens`，`supports_temperature=false` 时不向推理模型下发 `temperature`；`config/application.yaml` 预置 deepseek-chat（1024/0.3/true）与 deepseek-reasoner（2048/0.3/false）。
  验收：新增 `ModelRouterTest` 7 用例（开关关闭、fast、复杂 deep→quality、简单 deep→economy、含工具回退、质量档支持工具、降级）与 `HttpAgentStreamClientTest#forwards_routed_model_from_request`；Python 新增 5 用例（关闭时保持请求模型、白名单外回退、允许模型返回档位、推理模型不下发 temperature、快路径节点透传档位）。全量 `mvn -o test` 280 passed、`pytest` 227 passed。真实 8080 走查（`AGENT_MODEL_ROUTING_ENABLED=true`，Mock）：fast 短问复杂度 10 → deepseek-chat（fast_route）；deep 短问 50 → deepseek-chat（below_threshold）；临时停用 weather 服务后 deep 长文 60 → deepseek-reasoner（high_complexity），库中 `message_version.model=deepseek-reasoner`；恢复服务后同一问题 70 → deepseek-chat（tool_capability）；停用 Python 并以不可达地址启动真实模式，熔断后 deep 长文路由降为 fast/degraded、模型为 deepseek-chat；看板 `/dashboard/cost` 按模型拆分出 deepseek-chat（380/465 tokens）与 deepseek-reasoner（122/105 tokens）。关闭开关重启后 deep 长文仍为 deepseek-chat（tier=default，routing_disabled），默认行为不变。走查会话、消息、`usage_daily` 当日行与 Redis 用量/配额键均已清理，weather 服务恢复启用，后端已按默认 Mock 配置重启。

### M20 交付项（2026-11-03）

- [x] **MCP 工具市场：一键安装/卸载 + 版本管理与升级 + 评分与使用排行** — 已完成（2026-11-03）
  说明：docs/03 §13 二期规划「MCP 市场」，此前工具中心仅有手工注册服务，缺少模板目录、安装计数、版本升级与评分统计。
  落地：`V27__mcp_market.sql` 新增 `mcp_template`（当前版本配置）、`mcp_template_version`（版本历史）、`mcp_template_rating`（模板+用户唯一）三表，`mcp_server` 增加 `template_id/template_version` 与 `idx_mcp_template`，内置天气查询（v1.2.0，必填 `WEATHER_KEY`）、联网检索、连通性自检 3 个模板。新增 `McpMarketService`/`McpMarketController`，提供 T-14~T-23 共 10 个接口：列表（keyword/category）、详情（含版本历史与我的评分）、新建/更新模板、发布版本、安装、卸载、升级、评分、排行。安装复用 `McpServerService.create`（Mock 模式按 slug 预置工具、真实模式探活同步、注册者角色自动授权），成功后回写模板关联并 `install_count+1`；卸载复用 `delete` 并回退计数；升级覆盖 transport/command/args/url/timeout，保留用户已填 env/header，同步失败仅置 `synced=false` 不阻断；评分按模板+用户 upsert 并回写均分；排行按 callCount→installCount→ratingAvg 降序（limit 1~20）。新增错误码 40010~40014，同步 `dictionary.json`、`endpoints.json`、docs/05 §4.4/§14.5。前端 `ToolCenterView` 新增「服务市场」页签：模板卡片（分类/版本/安装数/评分/可升级提示）、按 `params` 动态生成 env/header 安装表单、★ 评分、安装/升级/卸载、使用排行。
  修复：① V27 版本表 INSERT 列清单漏 `created_at` 导致 `Column count doesn't match`（补列）；② `TemplateParam#isHeader()` 被 Jackson 序列化为 `header` 字段，模板写回后再次读取报 `Unrecognized field "header"`，加 `@JsonIgnore` 与 `@JsonIgnoreProperties(ignoreUnknown = true)`。种子 `params_json` 统一为 `{"params":[...]}` 结构并同步 docs/05 说明。
  验收：`McpMarketServiceTest` 10 用例（安装/升级/评分状态、重复安装 40011、缺参 40009、安装绑定与计数、未安装卸载 40012、已最新 40014、升级保留用户 env、重复版本 40013、详情版本历史与我的评分、评分均分回写），全量 `mvn -o package` 272 passed；前端 `npm run type-check` 通过。真实 8080 走查（默认 Mock）：列表 3 个模板；不带 `WEATHER_KEY` 安装返回 40009；带密钥且 `slug=weather_mkt` 安装 201（`toolCount=2`）；重复安装 40011；评分 5 星后 `ratingAvg=5.0`；发布 1.3.0 后 `upgradeAvailable=true`；升级 `1.2.0→1.3.0`、`synced=true`，实例 `timeout_ms` 更新为 20000 且 `WEATHER_KEY` 保留；重复升级 40014；排行按安装数排序；卸载 204、重复卸载 40012；分类/关键词筛选与自建模板参数往返均正确。走查数据已清理（评分、1.3.0 版本、自建模板、安装实例、模板审计），模板恢复 1.2.0 且计数归零，服务保持默认 Mock 配置。

### M19 交付项（2026-11-03）

- [x] **检索延迟优化：稠密/稀疏并发召回 + 重排候选裁剪 + P95 复核** — 已完成（2026-11-03）
  说明：docs/03 §12.4 遗留两项——深度路径首 token 3712ms 超出 §11.1 预算，主要耗在检索链路串行执行；E3 初测重排平均 432ms 高于 250ms 预算，需按 P95 复核并考虑候选裁剪。
  落地：`rag/retrieve/service.py` 的 `retrieve()` 将稠密与稀疏召回改为 `asyncio.gather` 并发执行，新增 `_timed()` 保证 `timings.dense`、`timings.sparse` 仍记录各自独立耗时（与 docs/05 示例及前端 `RetrievalDebugTimings` 语义一致）；RRF 融合后按新配置 `retrieval.rerank_candidates`（默认 12）截取重排输入池，候选不足时自动收敛，重排 Top5 与父块回溯、装箱逻辑不变。`settings.py` 新增 `rerank_candidates`（1~100，默认 12），`config/application.yaml` 增加同名配置；`api/rag.py`、`runtime/nodes.py`、`workflow/engine.py` 三处调用点全部透传。评测侧 `eval/experiment.py` 的 `run_config` 支持 `rerank_candidates`，`_summarize` 用最近秩法新增 `p95RerankMs`；`scripts/m7_retrieval_experiments.py` 增加候选 12/8/6 三组对比并输出「重排P95(ms)」列。新增 Python 用例 2 个：`test_retrieve_runs_dense_and_sparse_concurrently`（用 `threading.Event` 让稠密路阻塞等待稀疏路完成，串行实现必失败）、`test_retrieve_limits_rerank_candidates`（断言送入重排条数与融合池保留条数）。全量 `pytest` 222 passed；本次未改 Java，Java 侧不受影响。
  验收数据（2026-11-03 真实 E3 复测，14 条查询 × 2 轮）：候选 20 → Recall@5 0.8155、MRR 0.7054、重排均值 319ms、P95 447ms；候选 12 → Recall@5 0.8155、MRR 0.7083、均值 218ms、P95 243ms，质量不降且落入 250ms 预算；候选 8 → Recall@5 0.8155、MRR 0.7381、均值 177ms、P95 243ms；候选 6 → Recall@5 跌至 0.7381，判定质量下降。生产默认取 12，不建议低于 8。实验证据：`projects/agent/ai/data/experiments/m7-retrieval-20261103-133742.json`、`m7-retrieval-20261103-133918.json`。服务侧验证：重启 8000 后 `retrieval.rerank_candidates=12` 已生效，直接调用 `/internal/v1/retrieval/debug`（产品手册 KB）返回 `dense=1016ms`、`sparse=1008ms`（并发执行，串行约为两者之和）、`rerank=128ms`、`degraded` 为空。文档同步：docs/03 §12.3（E1/E3 结论）、§12.4（两项遗留关闭）、docs/04 §7.1 流程图与 §7.6 候选裁剪说明。
  未完成说明：完整深度路径首 token 复测需要 LLM 密钥，本机 `.env` 仅配置 `INTERNAL_TOKEN` 与 `EMBEDDING_API_KEY`，已在 docs/03 §12.4 标注待补测。

### M18 交付项（2026-11-03）

- [x] **T-35 Java 记忆删除/清空接入 Python 智能面（I-10/I-11）** — 已完成（2026-11-03）
  说明：docs/05 §13.5 要求 I-10 单条删除、I-11 清空由 Python 校验归属后物理删除 MySQL 行与 Qdrant Point，但 `MemoryService.delete/clear` 只做 `status=deleted` 软删除（注释称「向量清理由内部接口异步执行」却从未调用），向量清理与契约一直未落地。
  落地：`HttpMemoryAgentClient` 新增 `deleteItem(userId,memoryId)` 与 `clearItems(userId)`，分别调用 `DELETE /internal/v1/memory/items/{id}?userId=` 与 `DELETE /internal/v1/memory/items?userId=`，复用独立 `RestClient`（读超时固定 10s，覆盖 I-10 的 5s 与 I-11 的 10s，固定 HTTP/1.1、连接超时 1s、携带 `X-Internal-Token`），`204` 视为成功，信封 `50003` 原样返回、其他异常统一 `50006`，不向业务层抛穿。`AppProperties.Agent.Memory` 扩展 `manageEnabled`（默认 false），`application.yml` 增加 `AGENT_MEMORY_MANAGE_ENABLED`。`MemoryService.delete` 在非 Mock 且开关开启时先本地校验归属/状态，再调用 I-10，成功后 Java 不再写库；Python `50003` 映射 `MEMORY_NOT_FOUND`，其余失败映射 `MEMORY_WRITE_FAILED(50002)`；`clear` 直接返回 I-11 的 `deleted` 计数，失败返回 `50002`；Mock 或开关关闭时完整保留原软删除行为。新增 `HttpMemoryAgentClientTest` 6 个（`204` 与 query、`50003`、网络失败、清空计数、清空失败）与 `MemoryServiceManageTest` 8 个（远端成功不写库、`50003`/`50006` 映射、越权前置拦截、开关关闭软删除、清空远端计数与失败）。全量 `mvn -o test` 262 passed（50 suites）、`pytest` 220 passed。真实 8080+8000 走查（`AGENT_MOCK_ENABLED=false`、`AGENT_MEMORY_MANAGE_ENABLED=true`）：插入 2 条 `active` 记忆后 `DELETE /memories/{id}` 返回 `204`，库中该行物理消失仅剩 1 条；`DELETE /memories` 返回 `deletedCount=1` 且库中归零；再插入 2 条后清空返回 `deletedCount=2` 且库中归零；删除不存在 ID 返回 `50003`。走查记忆已清理、管理员记忆开关恢复关闭、临时文件已删除，Java 已恢复默认配置重启并确认自检 `python: 未启用（Mock 模式）`。

### M17 交付项（2026-11-03）

- [x] **T-34 Java 长期记忆抽取接入 Python 智能面（I-09）** — 已完成（2026-11-03）
  说明：docs/04 §8.3、docs/05 §13.5 要求「每 6 轮抽取一次、Python 写 `memory_item` 与 Qdrant 并做相似度合并」，但 `MemoryService.capture` 只有本地正则规则，没有调用 I-09，抽取质量与记忆去重链路不一致。
  落地：`HttpMemoryAgentClient` 新增 `extract`，按 docs/05 §13.5 调用 `POST /internal/v1/memory/extract`，只传 `traceId/userId/conversationId/messageIds/minConfidence`（消息 ID 上限 50、置信度收敛到 0~1），响应解析 `created/merged/skipped/items`，网络异常或 `code!=0` 统一返回失败结果并记录 `50006`，不向对话链路抛异常；摘要与抽取各用独立 `RestClient`，固定 HTTP/1.1、连接超时 1s、读超时取各自配置，携带 `X-Internal-Token`。`AppProperties.Agent` 新增 `Memory(extractEnabled/extractTimeout)`（默认 false/30s），`application.yml` 增加 `AGENT_MEMORY_EXTRACT_ENABLED/AGENT_MEMORY_EXTRACT_TIMEOUT`。`MemoryService.capture` 注入 `MessageMapper` 与客户端：Mock 关闭且开关开启时，按会话内用户消息数每 6 轮携带最近 12 条已落定消息 ID 调 I-09，成功直接复用 Python 落库结果、Java 不再重复写入；失败/超时/`50006` 回退原有本地规则抽取当前提问，开关关闭或 Mock 模式完整保留原行为。新增 `HttpMemoryAgentClientTest` 4 个、`MemoryServiceExtractTest` 5 个（触发轮次、成功跳过本地落库、失败回退、开关关闭、记忆关闭），全量 `mvn -o test` 249 passed、`pytest` 220 passed。真实 8080+8000 走查（`AGENT_MOCK_ENABLED=false`、`AGENT_MEMORY_EXTRACT_ENABLED=true`）：开启长期记忆后发送 6 轮对话，第 6 轮 Java 日志出现「记忆抽取完成 created=2 merged=0 skipped=0」，库中新增 `fact/姓名`（0.950）与 `preference/回答风格`（0.900）两条 `active` 记忆且 `source_conversation_id/source_message_id` 为空（由 Python 写入），Java 记忆列表与设置 `itemCount=2` 同步可见。走查记忆已通过 I-11 物理删除（含 Qdrant）、会话已删除，管理员记忆开关恢复关闭，临时脚本已删除，Java 已恢复默认配置重启并确认自检 `python: 未启用（Mock 模式）`。

### M16 交付项（2026-11-03）

- [x] **T-33 Java 上下文摘要接入 Python 智能面（I-08）** — 已完成（2026-11-03）
  说明：docs/04 §8.2、docs/05 §13.5 要求「Python 读取水位之后的消息生成摘要、Java 写回 summary 与 watermark」，但 `ContextWindowService` 仍是本地拼接式摘要（「用户：…；助手：…」），没有调用 I-08，摘要质量与长期记忆链路不一致。
  落地：新增 `memory/agent/HttpMemoryAgentClient`，按 docs/05 §13.5 调用 `POST /internal/v1/memory/summary`，使用 Spring `RestClient` + `SimpleClientHttpRequestFactory` 固定 HTTP/1.1（规避 uvicorn h2c 丢请求体）、连接超时 1s、读超时取配置、携带 `X-Internal-Token`，只传 `traceId/userId/conversationId/fromMessageId/toMessageId/previousSummary/maxTokens`（Python 自行读库），响应解析 `summary/tokensIn/tokensOut/coversUpToMessageId/model/truncated`，网络或 `code!=0` 统一返回失败结果并记录 `20014`，不向对话链路抛异常。`AppProperties.Agent.Context` 扩展 `summaryEnabled`（默认 false）与 `summaryTimeout`（默认 30s），`application.yml` 增加 `AGENT_CONTEXT_SUMMARY_ENABLED/AGENT_CONTEXT_SUMMARY_TIMEOUT`。`ContextWindowService` 注入客户端与配置：仅 Mock 关闭且开关开启时构造远程摘要器，触发阈值与预算裁剪路径都优先走 I-08；水位取 `coversUpToMessageId` 且必须落在本次摘要区间内，否则回落到区间最后一条消息 ID；客户端失败、响应为空或水位异常时自动回退本地拼接摘要，原有纯静态 `buildPlan` 与水位/截断语义保持不变。新增 `HttpMemoryAgentClientTest` 4 个、`ContextWindowServiceTest` 5 个（远程摘要、失败回退、越界水位、Mock 跳过、开关生效），全量 `mvn -o test` 240 passed、`pytest` 220 passed。真实 8080+8000 走查（`AGENT_MOCK_ENABLED=false`、`AGENT_CONTEXT_SUMMARY_ENABLED=true`）：直接调用 I-08 返回 `model=deepseek-flash`、`coversUpToMessageId` 与请求 `toMessageId` 一致；构造 8 轮（16 条）会话后发送一轮对话，Java 日志出现「会话摘要完成 coversUpTo=M16MSG...0004」与「上下文摘要已更新 摘要消息数=4 历史条数=12」，库中 `conversation.summary` 为模型生成的分点摘要、`summary_watermark` 等于第 4 条消息 ID。走查会话、消息、message_version、citation 已清理，临时脚本已删除，Java 已恢复默认配置重启并确认自检 `python: 未启用（Mock 模式）`。

### M15 交付项（2026-11-03）

- [x] **T-32 MCP 服务接入 Python 智能面（I-13 同步工具 / I-14 工具试用）** — 已完成（2026-11-03）
  说明：docs/05 §13.6 已定义 I-12~I-14，Python 侧真实 MCP 握手（stdio/HTTP）也已完成，但 Java `McpServerService` 的测试连接/同步只做本地 TCP 探活并写入 `MockToolCatalog` 预置目录，`ToolCatalogService.test` 用固定伪造结果，管理端无法验证真实工具。
  落地：新增 `tool/agent/HttpMcpAgentClient`（Spring `RestClient` + `SimpleClientHttpRequestFactory` 固定 HTTP/1.1，连接超时 1s、读超时取配置 +1s，携带 `X-Internal-Token`），封装 I-13 `syncServer` 与 I-14 `callTool`，网络/解析异常按 40005、本地超时按 40001 返回而不抛穿。`AppProperties.Agent` 新增 `Mcp(syncTimeout/callTimeout)`（默认各 15s）与 `application.yml` 对应配置。`McpServerService` 真实模式下注册先落库再调 I-13，回写 `tools_json/health_status/last_check_at`，失败仍保存为 `unhealthy`；`test`/`sync` 复用同一链路，`sync` 失败返回 40005；Mock 模式完整保留原行为。`ToolCatalogService.test` 真实模式调用 I-14，先写 `tool_call_log`（`status/duration_ms/error_code/result_digest`）与审计，再按错误码映射业务异常。Python 侧 `api/mcp.py` 在 I-13/I-14 入口增加 `registry.invalidate()`，避免 60s 注册表缓存读到旧配置。新增 Java 用例 16 个、Python 单测断言 2 处，全量 `mvn -o test` 231 passed、`pytest` 220 passed。真实 8080+8000 走查（`AGENT_MOCK_ENABLED=false`）：用临时 stdio MCP 服务注册 `m15walk` 后返回 `healthStatus=healthy` 且工具来自真实 `tools/list`；`/test` 返回 `reachable=true, latencyMs=112`；`/sync` 返回真实工具清单；`POST /tools/m15walk.get_weather/test` 返回 `success` 与真实 `content/structuredContent`，库中 `tool_call_log` 为 `success/NULL`、`mcp_server.tools_json` 长度 1。走查服务、授权、调用日志与审计已清理，临时脚本已删除，Java 已恢复默认配置重启并确认自检 `python: 未启用（Mock 模式）`。

### M14 交付项（2026-11-03）

- [x] **T-31 Prompt 缓存失效与版本运行时生效** — 已完成（2026-11-03）
  说明：docs/04 §5.1 与 docs/05 §13.9 要求「Python 只读启用版本、本地缓存 5 分钟、发布时 Java 调用 I-23 主动清除」，但 Python 运行时只使用 `llm.system_prompt`，`prompt_version` 仅在 workflow 节点按引用读取；Java 发布/回滚也没有通知智能面，模板修改在对话中不生效。
  落地：Python 新增 `prompts/cache.py`（`PromptCache`，进程内 TTL 缓存、`get_active(prompt_key, default)`、`invalidate(keys)`、`get_prompt_cache()` 单例）与 `PromptSettings(enabled/cache_ttl_s=300)`；`prepare` 节点按路由读取启用版本——快速 `chat.system`、深度 `rag.answer`，读库失败或无启用版本时回退 `llm.system_prompt` 且不缓存失败结果。新增 `api/prompts.py` 注册 `POST /internal/v1/prompts/cache/invalidate`，`keys` 为空清空全部并返回实际清除条数，指定键返回请求键数。Java 新增 `prompt/agent/HttpPromptAgentClient`（Spring `RestClient` 固定 HTTP/1.1、3s 超时、`X-Internal-Token`，信封异常或网络失败仅 `log.warn` 返回 false），`AppProperties.Agent` 增加 `promptInvalidateTimeout`（默认 3s）与 `application.yml` 配置；`PromptService.publish/rollback` 在事务提交后调用 I-23（`mock-enabled=true` 跳过，失败不阻断发布）。新增 Python 12 个、Java 7 个用例，全量 `pytest` 220 passed、`mvn -o test` 215 passed。真实 8080+8000 走查（`AGENT_MOCK_ENABLED=false`）：新建并发布 `chat.system` v1 后立即对话返回 `M14_PROMPT_V1`（Python 缓存已失效并按 v1 读取）；再发布 v2，下一轮对话立即返回 `M14_PROMPT_V2`（无需等待 5 分钟 TTL）；回滚 v1 后对话恢复 `M14_PROMPT_V1`；直接调用 I-23 指定 `chat.system` 返回 `invalidated=1`，再清空返回 `invalidated=0`。走查版本已删除、Python 缓存已清空，Java 已恢复默认配置重启。

### M13 交付项（2026-11-03）

- [x] **T-30 智能面健康探测与熔断降级** — 已完成（2026-11-03）
  说明：docs/05 §13.10 已定义 Python I-22 健康检查契约，docs/04 §12.1/§12.2 要求「Python 不可用/熔断 → 强制快路径、禁用检索与工具」，但 Java 完全未接入，系统自检也没有智能面组件，Python 宕机时仍按原路由继续请求。
  落地：新增 `agent/health/PythonHealthClient`（固定 HTTP/1.1，2s 超时，携带 `X-Internal-Token`，连接失败→`AGENT_UNAVAILABLE`，信封异常→`AGENT_EXECUTION_FAILED`）与 `agent/health/PythonHealthMonitor`（`@Scheduled(fixedDelayString="${agenthub.agent.health.interval:30s}")` 定时探测，连续失败计数达阈值打开熔断并记录 `openUntil`，到期半开放行、探测成功关闭并清零；Mock 模式或 `health.enabled=false` 不探测）。`AppProperties.Agent` 新增 `Health` 配置 record，`application.yml` 增加 `enabled/interval/timeout/breaker-failures/breaker-open`（默认 true/30s/2s/3/30s，均可环境变量覆盖）。`ChatStreamService.decideRoute` 在手动 `deep` 之前插入 `isDeepAvailable()` 判定，熔断期间直接返回 `fast/degraded`，不调分类器、不带检索与工具。`SystemSelfCheckService` 聚合 `python` 组件（未启用提示「未启用（Mock 模式）」、degraded 拼接组件降级摘要、熔断中追加「熔断中，深度能力已降级」），`SystemSelfCheckVO` 与前端 `system.ts`/`AdminSystemView.vue` 同步展示「Python 智能面」卡片。新增 `PythonHealthClientTest` 3 个、`PythonHealthMonitorTest` 5 个用例，`mvn -o test` 208 passed，前端 `npm run type-check` 通过。真实 8080 走查（`AGENT_MOCK_ENABLED=false`、`INTERVAL=5s`、`FAILURES=3`、`OPEN=10s`）：Python 正常时自检 `status=up`、`python.ok=true`（`降级：llm:degraded, mcp:degraded`），`mode=deep` 路由 `deep/manual`；停止 Python 8000 后连续 3 次探测失败日志出现「智能面熔断打开」，自检转 `degraded` 且提示「熔断中，深度能力已降级」，`mode=deep` 路由变为 `fast/degraded`；重启 Python 后探测成功打印「智能面熔断已关闭」，自检恢复 `up`、路由恢复 `deep/manual`。走查会话已清理，Java 已恢复默认配置重启，Python 8000 保持运行。

### M12 交付项（2026-11-03）

- [x] **T-29 Java 控制面评测接入 Python 引擎** — 已完成（2026-11-03）
  说明：M6/M8 已交付 Python 侧 I-15~I-18 评测接口（真实生成 + DeepSeek judge + 落库），但 Java `EvalRunner` 仍跑本地模拟执行器，答案固定带「（本地模拟答案）」、指标为哈希模拟值，Python 评测能力没有接入。
  落地：新增 `eval/agent/HttpEvalAgentClient`，按 docs/05 §13.7 调用 I-15/I-17/I-18，使用 Spring `RestClient` + `SimpleClientHttpRequestFactory`（固定 HTTP/1.1，规避 uvicorn h2c 丢请求体）、10s 超时、携带 `X-Internal-Token` 与可选 `X-Trace-Id`；信封 `code!=0` 时 60002→`EVAL_DATASET_EMPTY`、60004→`EVAL_STATE_INVALID`、60007→`EVAL_CONFIG_INVALID`、60010→`EVAL_CONCURRENCY_LIMIT`，其余→`AGENT_EXECUTION_FAILED`，HTTP 异常→`AGENT_UNAVAILABLE`。`EvalRunService` 在 `agenthub.agent.mock-enabled=false` 时进入远程分支：发起仍做归属/数据集/用例数/配置/并发校验并生成 `runId`，但**不预建 `eval_run`、不提交本地执行器**，调用 I-15 后回读落库行构造 VO；取消只调 I-17 不本地 UPDATE；重跑把 `failed`+`judge_failed` 都计入失败用例、生成 `newRunId` 调 I-18 且不 insert；列表/详情/结果/报告/对比继续读同一套表。`EvalRunner` 注入 `AppProperties`，远程模式跳过启动恢复，避免把 Python 正在跑的任务误标 failed；运行名按 100 字符截断。新增 `HttpEvalAgentClientTest` 5 个用例（契约体与鉴权、60002、60007/60010、503→90001、取消与重跑路径），`mvn -o test` 200 passed。真实 8080 联调（`AGENT_MOCK_ENABLED=false`）：发起后 Python 3s 内完成 4 条用例，Java 详情显示 `completed/100%` 且 `metrics` 为 Python 聚合值（`faithfulness/emptyRate/avgFirstTokenMs/totalCost` 等），结果为真实模型答案（无「本地模拟答案」）；取消在 1s 时生效，Python 置 `cancelled` 并保留已完成的 2 条结果，Java 立即读到 `cancelled`；注入一条失败结果后调用重跑，Python 生成 `-重跑失败` 新运行且只执行 1 条失败用例并成功，Java 返回新 `runId`；Markdown 报告正常导出。走查产生的运行、结果、Redis judge 缓存与临时脚本已清理，Java 已恢复默认配置重启。

### M11 交付项（2026-11-03）

- [x] **T-28 Java 控制面工作流接入 Python 执行引擎** — 已完成（2026-11-03）
  说明：M9/M10 已交付 Python 侧 I-19/I-20/I-21，但 Java `WorkflowExecutionService` 仍只跑本地 Mock DAG，运行记录与节点事件都由 Java 自己生成，真实智能面能力没有接入。
  落地：新增 `workflow/agent/HttpWorkflowAgentClient`，按 docs/05 §13.8 调用 `POST /internal/v1/workflows/run` 与 `POST /internal/v1/workflows/runs/{runId}/rerun`，固定 HTTP/1.1（沿用 `HttpAgentStreamClient` 规避 uvicorn h2c 的约定）、携带 `X-Internal-Token`，用私有 SSE 帧解析器按空行分帧、忽略 `:` 注释，只转发 `start/workflow_node/token/usage/error/done`，以 `done.finishReason=stop` 且无 `error` 判定成功，非 2xx/IO 异常映射为 `AGENT_UNAVAILABLE(90001)`。`WorkflowExecutionService` 在 `agenthub.agent.mock-enabled=false` 时进入远程分支：仍由 Java 做归属校验、DAG 校验、幂等抢占、审计、SSE 心跳与站内通知，但**不预建 `workflow_run`、也不预置 running**，运行/节点记录、快照与上游复用全部交给 Python（`prepare_run` 对已存在 runId 返回 70010，`prepare_rerun` 要求原状态为 failed/cancelled）；Python 正常结束按 `StreamOutcome` 发成功/失败通知，Python 不可达时由 Java 补发 `error` + `done(error)` 并通知失败，浏览器断开以 `ClientGoneException` 透传、不误报失败通知。新增 `HttpWorkflowAgentClientTest` 5 个用例（事件转发、error 失败、重跑路径、503 降级、断连透传），`mvn -o test` 195 passed。真实 8080 联调（`AGENT_MOCK_ENABLED=false`）：成功运行事件序列 `start → workflow_node(start running) → token* → start success → judge running/success → hit skipped → miss running → token* → miss success → usage → done(stop)`，Python 写入 `workflow_run(success)` 与 4 条 `workflow_node_run`，Java 详情/节点接口可读、成功通知已生成；非法正则工作流得到 `workflow_node(judge failed) → hit/miss skipped → error(70001) → done(error)` 且落库 failed、失败通知正确；修正正则后 I-21 从 judge 重跑成功（start 仅 attempt 1 未重跑，judge/hit attempt 2，miss skipped，run 转 success 并生成成功通知）。走查产生的运行、节点、通知、审计与 Redis 幂等/快照键已清理，DAG 已还原。

### M10 交付项（2026-11-03）

- [x] **T-27 Python 工作流引擎 fan-out 并发与汇聚屏障** — 已完成（2026-11-03）
  说明：docs/04 §11.4 要求「并发分支最多 3 路并行、汇聚等待全部入边完成」，而 M9 的 `engine.py` 为顺序拓扑执行，多分支只能一路一路跑。
  落地：`settings.WorkflowSettings` 新增 `max_fanout`（默认 3，1~10），`config/application.yaml` 同步 `workflow.max_fanout: 3`；`store.TERMINAL_STATUSES` 纳入 `skipped`，使被跳过分支也能解锁汇聚节点。`engine.execute` 改为「就绪队列 + `asyncio.wait(FIRST_COMPLETED)`」调度：按拓扑序挑出所有入边终态的就绪节点，在 `max_fanout` 内并发创建任务，汇聚节点必须等全部入边终态才调度，分支命中判定仍复用 `dag.is_active`。为保持 docs/05 §11.5「token 无 nodeId、按最近一次 `workflow_node(running)` 归属」，LLM 节点从 running 到终态独占 `asyncio.Lock` 事件通道，兄弟 LLM 节点串行；工具/检索/条件节点只在事件发射时短暂加锁，执行过程真正并行。新增 `_run_node`（单节点落库/事件/快照）、`_mark_skipped`、`_cancel_node`，重写 `_persist_cancelled`（在跑节点 cancelled、其余 pending skipped）；分支失败时取消在跑兄弟、未启动节点 skipped，再发 `error` + `done(error)`。修正节点输出内 `usage.inputTokens` 误用运行级累加值的问题。新增 5 个用例覆盖并发峰值、`max_fanout=1` 串行、汇聚屏障顺序、并行 LLM token 归属不交错、分支失败取消兄弟并跳过汇聚；全量 pytest 208 passed。真实 8000 走查：入口 LLM → 检索A/检索B（真并发、执行窗口重叠）+ 并行 LLM（事件段独占）→ 汇聚，`usage 116/101`、`done(stop)`，5 个节点落库均为 success，token 归属仅落在 n1/b1/j1，汇聚 running 时刻晚于三条分支 success；临时工作流、运行与节点记录已清理。

### M9 交付项（2026-11-03）

- [x] **T-26 Python 工作流执行引擎 I-19~I-21** — 已完成（2026-11-03）
  说明：Java 侧工作流此前只有本地 Mock 执行器，智能面缺少 docs/05 §13.8 定义的三条内部接口，失败节点重跑无法复用上游结果。
  落地：Python 新增 `workflow/` 包：`dag.py` 完成 DAG 解析与 V1~V8、V11 结构校验（错误码 70002/70005/70007）、Kahn 拓扑排序、`{{vars.x}}`/`{{inputs.x}}`/`{{nodeId.key}}` 渲染、条件比较与 ≤2048 字符摘要裁剪；`store.py` 只读写 `workflow_run`/`workflow_node_run` 并解析 active Prompt 模板；`snapshot.py` 提供 Redis 优先、进程内兜底的运行快照（键 `agenthub:workflow:snapshot:{runId}`，TTL 24h）；`engine.py` 顺序执行四类节点，单节点 60s（工具/检索 10s）、总 300s、LLM 失败仅在未发 token 时重试 1 次，发送 `start → workflow_node(running/success/skipped/failed) → token → usage → done`，失败补发 `error` 后 `done(error)`，断连落库 `cancelled`；`service.py` 实现 I-19 版本/幂等/快照预检与 I-21 重跑起点、`max_rerun_attempts` 与上游复用；`api/workflow.py` 注册 I-19/I-20/I-21 路由。新增 `tests/test_workflow_engine.py`、`tests/test_workflow_api.py` 共 31 个用例，全量 pytest 203 passed。真实 8000 走查：I-19 线性 DAG 真实模型输出成功（`usage 685/1189`、`done(stop)`）；非法正则 DAG 得到 `error(70001)` + `done(error)` 且节点状态为 n1 success、c1 failed、t1/f1 skipped；修正 DAG 后 I-21 从 c1 重跑成功（n1 仅 attempt 1 未重跑，c1/f1 attempt 2，t1 skipped），I-20 详情与落库一致；临时工作流、运行与节点记录及走查脚本已清理。

### M8 交付项（2026-11-02）

- [x] **T-25 Python 智能面 MCP 工具与 ReAct 循环接入** — 已完成（2026-11-02）
  说明：M7 深度路径只做检索增强回答，docs/04 §3.5 的工具节点尚未接入；当时 Java 侧 `HttpAgentStreamClient` 仍传空 `allowedTools`，用户授权结果未下发到智能面。
  落地：Python 新增 `mcp/` 模块（`mcp_server` 只读投影注册表、stdio/HTTP JSON-RPC 客户端、Schema 裁剪与参数校验、SSRF/摘要/截断安全处理、I-12/I-13/I-14 路由）；`runtime/engine.py` 按 `allowedTools` 与预算装配工具；`runtime/nodes.py` 实现 `deep_agent ⇄ tools` ReAct 循环（`max_steps=6`、`max_tool_calls=min(请求预算, 5)`、deadline 兜底，终止原因 stop/tool_limit/step_limit/timeout/cancelled/error），SSE 输出 `tool_call`/`tool_result`，错误按 40001~40009 映射。修复模型侧函数名非法问题：注入模型用 `weather_get_weather` 下划线形式，事件/落库/授权仍用 `weather.get_weather` 点号逻辑名，回填前双向映射。Java 侧同步打通：`ChatStreamService.resolveAllowedTools` 仅在最终路由为 `deep` 时调用 `McpServerService.authorizedToolNames`，按「用户级 > 角色级 > 默认拒绝」过滤启用且非 `unhealthy` 的服务，输出小写点号逻辑名、去重、上限 50，经 `AgentStreamRequest.allowedTools` 与 `HttpAgentStreamClient` 请求体透传，`regenerate` 同规则；`ToolCallLogService.resolveServerId` 兼容上游回传的 slug 与 service id，修复审计 `server_id` 落 `unknown` 的问题。新增 5 个测试文件共 41 个 Python 用例、`HttpAgentStreamClientTest`/`McpServerServiceToolCountTest`/`ToolCallLogServiceTest` 等 Java 用例，全量 pytest 172 passed、`mvn -o test` 190 passed；两次真实联调事件序列均为 `start → route(deep/manual) → tool_call(weather.get_weather) → tool_result(success,159ms) → token* → usage → done(stop)`，第二次确认 `tool_call_log.server_id` 落真实服务 ID。临时会话、消息、引用、审计日志、Qdrant 集合、BM25 分片、MinIO 对象与临时脚本均已清理，weather 服务配置已还原。

### M7 交付项（2026-11-02）

- [x] **T-24 深度路径与父块回溯落生产** — 已完成（2026-11-02）
  说明：M7 前深度路径为本地占位回答，检索只返回子块、未回溯父块，SSE 也没有引用事件。
  落地：Python 新增 `prepare → retrieve → deep_llm → finalize` 深度子图，命中子块回溯父块并按 docs/04 §7.7~§7.9 装箱（总预算 2800 token、单父块 1200、单文档 2 个父块、最多 3 个文档），SSE 新增 `citation` 事件；Java 新增 `HttpAgentStreamClient`（`agenthub.agent.mock-enabled=false` 时启用），解析 start/route/token/citation/tool/usage/memory/done/error，并修复 JDK `HttpClient` 默认 h2c 升级导致 uvicorn 丢弃请求体返回 400 的问题（强制 HTTP/1.1）。真实联调已验证 `citation → token* → usage → done` 全链路，E1/E4/E6 结果与结论见 03 §12.2~§12.3，联调产生的会话、知识库、Qdrant 集合、BM25 分片与对象存储文件均已清理。

### P2（文档与体验完善）

- [x] **T-21 契约文档补录约 100 个契约外接口** — 已完成（2026-11-02）
  说明：后端 34 个 Controller 共 155 个映射注解，`endpoints.json` 原收录 55 条，约 100 条未收录。建议按模块分批补录（认证/用户、会话与消息、知识库、记忆、评测、工作流、工具、管理端、看板），并保持 id 与 method+path 唯一。
  落地：分四批补录完成，`endpoints.json` 由 55 条增至 155 条，与后端 155 个映射一一对应（脚本比对 `missing=0`）。批次 1 认证/用户 + 会话/消息/SSE/附件（20 条，C-01 与既有 K-25 路由重复已剔除）；批次 2 知识库/文档/切片 K-01~K-15 + 工具/MCP T-01~T-12（27 条）；批次 3 评测 E-01b/E-02b、E-03~E-19 + 工作流 W-01~W-12 + 记忆 M-01b~M-06b（37 条）；批次 4 看板 D-01~D-06 + 管理端 AD-01~AD-08 + 系统 S-01/S-02（16 条）。因 `E-01/E-02` 已被导出接口、`M-01~M-05` 已被分享接口占用，评测数据集列表/创建与记忆接口采用 `b` 后缀编号（与既有 `AD-02b` 约定一致）。每批均通过 `mvn -o test -Dtest=ContractDictionaryTest`，JSON 可解析，id 与 method+path 无重复。
- [x] **T-22 「过滤规则」单元格排版** — 已完成（2026-11-02）
  说明：关键字与静默时段两段文案换行无分隔，建议加分隔符或分行标签（系统自检页）。
  落地：`AdminSystemView.vue` 为两段规则增加 `sys-channel__filter-item` 块级样式，统一为「关键字：…」「静默：…」两行展示（行高 1.5、间距 2px）；前端构建通过，浏览器走查确认两行不重叠、不截断，同行其它列无错位。
- [x] **T-23 会话标题乱码排查** — 已完成（2026-11-02）
  说明：走查发现某历史会话标题显示为「??????」，需确认是导入数据编码问题还是写入链路问题。
  结论：全库扫描无含 `?`/`？？` 的会话标题；调用 `POST /conversations` 写入「中文标题回归-差旅报销流程」后 `GET` 回读完全一致，`TitleSummarizerTest` 已覆盖中文标题。判定为早期 PowerShell GBK 测试入参遗留，相关数据已随测试数据清理，写入链路无编码问题；本次回归产生的会话已删除。

### P2 排期建议（2026-11-02）

| 里程碑 | 内容 | 交付物 | 前置/说明 |
|---|---|---|---|
| M0-a | ~~T-23 标题乱码收口：全库扫描 + 手工中文标题回归 + 必要时修复~~（已完成 2026-11-02） | 扫描结论与回归记录；无问题则直接关闭 | 全库无乱码标题；`POST /conversations` 中文标题写入/回读一致，判定为历史测试数据遗留，已关闭 |
| M0-b | ~~T-22 过滤规则排版：确认分行效果并补分隔/标签~~（已完成 2026-11-02） | `AdminSystemView.vue` 小改 + 构建与走查 | 已改为「关键字：…」「静默：…」两行展示，走查通过 |
| M1 | ~~T-21 批次 1：认证/用户 + 会话/消息/SSE/分享/搜索/附件/导出（约 40 条）~~（已完成 2026-11-02） | `endpoints.json` 增量 + 契约测试通过 | 与 Python 对话链路关联度最高，优先补录 |
| M2 | ~~T-21 批次 2：知识库 + 工具/MCP（约 30 条）~~（已完成 2026-11-02） | 同上 | RAG 与工具面 |
| M3 | ~~T-21 批次 3：评测 + 工作流 + 记忆（约 38 条）~~（已完成 2026-11-02） | 同上 | 能力面 |
| M4 | ~~T-21 批次 4：通知/公告/Prompt/系统/看板/用量（约 30 条）~~（已完成 2026-11-02） | 同上 | 管理与观测面 |

**排期结论**：T-22、T-23 体量小且与 Python 无文件冲突，可先行收口；T-21 为纯文档补录，按模块分四批独立交付，建议与 Python 开发并行穿插（批次 1 与 Python P0/P1 同期，批次 2~4 穿插在后续里程碑），不阻塞 Python 主线。每批统一验收：`mvn -o test -Dtest=ContractDictionaryTest` 通过、JSON 可解析、id 与 method+path 无重复、必要时同步 05 §9 接口总览。

## 四、复核方式建议

1. 每完成一项，在对应页面做一次浏览器走查并补 1 条单测（后端能力优先）。
2. P0/P1 全部完成后，再按 PRD §11 清单做一轮回归勾选，并更新 `docs/05`、`docs/06` 与 `contracts/endpoints.json`。

## 五、附录：批次 Q 已完成项归档（T-01 ~ T-20）

> 归档日期：2026-11-02；状态：全部完成，并已通过后端单测、前端类型检查与构建、接口实测与浏览器走查。以下保留原始证据与落地说明，便于回溯。

### 5.1 完成总览

| 编号 | 缺口 | 级别 | 完成批次 | 完成日期 |
|---|---|---|---|---|
| T-01 | 上下文预算与摘要压缩未实现 | P0 | Q 组一 | 2026-11-01 |
| T-02 | 引用角标无法定位到具体切片 | P0 | Q 组一 | 2026-11-01 |
| T-03 | 对话页缺模式切换控件 | P1 | Q 组二 | 2026-11-01 |
| T-04 | 附件单轮上限 3 个，PRD 要求 5 个 | P1 | Q 组二 | 2026-11-01 |
| T-05 | 工具超时无判定与提示 | P1 | Q 组一 | 2026-11-01 |
| T-06 | 召回调试无「一键加入评测集」 | P1 | Q 组二 | 2026-11-01 |
| T-07 | 工具市场未展示参数结构、未授权工具被隐藏 | P1 | Q 组二 | 2026-11-01 |
| T-08 | 调用审计筛选与导出不全 | P1 | Q 组三 | 2026-11-02 |
| T-09 | 评测运行配置不完整 | P1 | Q 组三 | 2026-11-02 |
| T-10 | 评测对比未按劣化优先并标红 | P1 | Q 组三 | 2026-11-02 |
| T-11 | 工作流节点面板不支持拖拽入画布 | P1 | Q 组三 | 2026-11-02 |
| T-12 | 工作流连线校验滞后 | P1 | Q 组四 | 2026-11-02 |
| T-13 | 工作流缺节点级输入输出查看 | P1 | Q 组四 | 2026-11-02 |
| T-14 | 看板筛选维度不足 | P1 | Q 组四 | 2026-11-02 |
| T-15 | 登录锁定剩余时间未透传 | P1 | Q 组四 | 2026-11-02 |
| T-16 | 刷新失败无「登录已过期」提示 | P1 | Q 组四 | 2026-11-02 |
| T-17 | 忘记密码邮件闭环缺失 | P1 | Q 收尾 | 2026-11-02 |
| T-18 | 用户管理缺角色修改与重置密码 | P1 | Q 收尾 | 2026-11-02 |
| T-19 | 全局错误提示未统一提供 traceId 复制 | P1 | Q 收尾 | 2026-11-02 |
| T-20 | 快捷键未覆盖 Esc 停止与新建会话 | P1 | Q 收尾 | 2026-11-02 |

### 5.2 归档明细

#### P0（功能缺失，影响 PRD 核心承诺）

- [x] **T-01 上下文预算与摘要压缩未实现（MISSING）** — 批次 Q 组一已完成（2026-11-01）
  证据：`Conversation.summary / summaryWatermark` 仅建表与回读，无写入逻辑；`AgentStreamRequest` 只携带当前 content，不带历史消息（`ChatStreamService.java:374-378`、`AgentStreamRequest.java:21-33`）。
  验收：多轮对话超过预算时自动摘要并继续回答，不报错；摘要水位落库。
  落地：新增 `ContextWindowService`（预算 8000 / 最近 6 轮 / 触发 2800 token 或 >6 轮 / 摘要上限 500），超阈值时压缩旧消息并 `lambdaUpdate` 写 `conversation.summary` 与 `summary_watermark`；`AgentStreamRequest` 携带 `summary` 与最近历史，单测 `ContextWindowServiceTest` 覆盖 5 例。
- [x] **T-02 引用角标无法定位到具体切片（PARTIAL）** — 批次 Q 组一已完成（2026-11-01）
  证据：右栏仅展示页码/相似度/片段文本，未使用 `chunkId` 做定位或跳转（`ChatView.vue:1154-1168`、`1364-1386`）。
  验收：点击角标可定位到具体切片，并提供「查看原文」入口。
  落地：新增 `GET /chunks/{chunkId}`（K-16，返回正文/页码/标题路径/父块/前后切片）；引用随助手消息落库 `citation` 表，刷新后可回放；右栏展示切片 ID 与「查看原文」按钮，弹窗支持上一片/下一片翻页。

#### P1（与 PRD 描述不一致或能力不完整）

- [x] **T-03 对话页缺模式切换控件（PARTIAL）** — 批次 Q 组二已完成（2026-11-01）
  证据：后端支持 `auto/fast/deep` 强制路由（`ChatStreamService.java:586-604`），前端只回显文本，无切换控件（`ChatView.vue:1040`）。
  验收：可切换「自动/快速/深度」，手动选择强制生效并有状态标识。
  落地：Composer 新增自动/快速/深度分段按钮，切换即 `PATCH /conversations/{id}` 持久化 `defaultMode`（非法值 400），发送体携带 `mode`；头部显示当前模式，非自动时追加「手动路由」标识；`ConversationUpdateModeTest` 覆盖持久化与非法值 2 例。
- [x] **T-04 附件单轮上限 3 个，PRD 要求 5 个（PARTIAL）** — 批次 Q 组二已完成（2026-11-01）
  证据：`useAttachments.ts:20`。
  验收：单轮最多 5 个附件，超限提示与计数正确。
  落地：前端 `MAX_FILES=5`、拖拽提示同步为 5；后端 `AttachmentPolicy.MAX_PER_MESSAGE=5`，`AttachmentPolicyTest` 改为 6 拒绝 / 5 通过；契约 05 §12.2 与错误码 20010 说明同步。
- [x] **T-05 工具超时无判定与提示（MISSING）** — 批次 Q 组一已完成（2026-11-01）
  证据：`ToolCallLog.STATUS_TIMEOUT` 与 `ErrorCode.TOOL_TIMEOUT` 全项目零引用；`MockAgentStreamClient` 不产生工具事件。
  验收：工具超时落库为 timeout，回答完整并附「工具超时」说明。
  落地：新增 `ToolCallTracker` 按上游上报与本地观察耗时的较大值判定超时（默认 10 秒，可配 `agent.tool-timeout`），`tool_result` 改判 `status=timeout`/`errorCode=40001` 并写 `tool_call_log`；未返回的调用在流结束补发结果；回答末尾追加「工具超时提示」段落，流不中断；单测 `ToolCallTrackerTest` 覆盖 3 例。
- [x] **T-06 召回调试无「一键加入评测集」（MISSING）** — 批次 Q 组二已完成（2026-11-01）
  证据：`KnowledgeDetailView.vue:567-652` 仅展示结果，无写评测集接口。
  验收：调试结果可勾选写入指定评测集为用例。
  落地：Rerank 列增加勾选，工具条展示已选数量；「加入评测集」弹窗可选数据集并填写问题/标准答案，调用 E-07 `POST /eval/datasets/{id}/cases` 写入 `relevantChunkIds` 与当前 `kbIds`，仅管理员可见入口。
- [x] **T-07 工具市场未展示参数结构、未授权工具被隐藏（PARTIAL）** — 批次 Q 组二已完成（2026-11-01）
  证据：`ToolCenterView.vue:429-449`；`ToolCatalogService.java:95-108` 直接过滤未授权工具。
  验收：卡片可展开参数表；未授权工具置灰并提示申请权限。
  落地：`GET /tools` 改为返回全部工具并保留 `authorized` 标识；市场卡片可展开参数结构表（参数名/类型/必填/说明），未授权卡片置灰并展示「联系管理员申请权限」，调用权限仍由后端拦截。
- [x] **T-08 调用审计筛选与导出不全（PARTIAL）** — 批次 Q 组三已完成（2026-11-02）
  证据：前端仅工具名/状态筛选（`ToolAuditView.vue:37-54`），后端已支持 from/to/userId 但无 CSV 导出。
  验收：支持时间范围与用户筛选，并可导出当前筛选结果。
  落地：审计页新增用户下拉与起止时间（`datetime-local`）筛选，参数并入 `GET /tool-call-logs`；新增 `GET /tool-call-logs/export`（管理员，最多 5000 行），输出带 BOM 的 UTF-8 CSV（时间/工具/调用人/状态/耗时/入参摘要/链路），引号与换行转义；单测 `ToolCallLogCsvTest` 覆盖 3 例。
- [x] **T-09 评测运行配置不完整（PARTIAL）** — 批次 Q 组三已完成（2026-11-02）
  证据：缺 Prompt 版本选择、重排开关、最大 token，TopK 语义有偏移，无预估调用次数/消耗（`EvalView.vue:372-386`、`993-1034`）。
  验收：配置项与 PRD §5.6 对齐，运行前展示预估消耗。
  落地：运行表单新增 Prompt 版本选择（取启用版本）、TopK（1-20，同时写入 dense/sparse/rerank）、重排开关、最大 token（64-8192，缺省 1024）；`EvalRunConfig` 增加 `maxTokens`，`RetrievalConfig` 增加 `rerankEnabled`，`EvalConfigValidator` 归一化与越界校验（60007）；新增 `POST /eval/runs/estimate` 返回用例数、预估调用次数与 token，表单创建/改参时实时展示；`EvalConfigValidatorTest` 同步覆盖缺省值与越界。
- [x] **T-10 评测对比未按劣化优先并标红（PARTIAL）** — 批次 Q 组三已完成（2026-11-02）
  证据：有 improved/regressed 结论，但未排序、未标红/箭头（`EvalReportView.vue:269-325`）。
  验收：劣化项置顶并高亮，含指标变化值与箭头。
  落地：报告页与评测中心对比弹窗均按「劣化 > 改善 > 持平」排序（同组按变化幅度）；差值统一使用 `formatDeltaArrow` 展示 ▲/▼，劣化行浅红底、差值文字红色加粗；变化用例结论中文化（劣化/改善/持平），并正确识别空回答率、首字延迟、成本等越低越优指标。
- [x] **T-11 工作流节点面板不支持拖拽入画布（PARTIAL）** — 批次 Q 组三已完成（2026-11-02）
  证据：仅点击添加（`WorkflowEditorView.vue:545-560`）。
  验收：支持从节点面板拖拽到画布。
  落地：节点面板按钮设为 `draggable`，拖拽写入自定义 MIME；画布监听 `dragover/drop`，按落点坐标换算为节点左上角并即时创建（保留点击添加）；新增节点自动选中并标记未保存。
- [x] **T-12 工作流连线校验滞后（PARTIAL）** — 批次 Q 组四已完成（2026-11-02）
  证据：成环仅保存/校验时后端拦截；无连线类型匹配校验（`DagValidator.java:92-143`）。
  验收：拖拽连线时即时阻止成环与类型不匹配，并给出提示。
  落地：前端 `finishLink` 在落边前做 DFS 可达性检测阻止成环，自连/重复/条件节点第三条出边即时提示；`condition` 出边自动分配未占用的 true/false，非条件节点出边禁用分支下拉。后端新增 V11 规则兜底：条件节点出边必须 true/false 且不可重复，非条件节点出边不得带 when；新增 3 条单测。
- [x] **T-13 工作流缺节点级输入输出查看（PARTIAL）** — 批次 Q 组四已完成（2026-11-02）
  证据：仅展示状态/耗时/错误（`WorkflowEditorView.vue:809-819`）。
  验收：运行后可按节点查看入参、出参与错误详情。
  落地：新增 Flyway `V26__workflow_node_payload.sql` 为 `workflow_node_run` 增加 `input_json/output_json`；执行引擎写入渲染后的入参与节点出参快照（16384 字符截断）；`NodeRunVO` 与前端类型透传，运行记录节点表新增「输入/输出」展开行，JSON 美化展示，错误仍保留在错误列。
- [x] **T-14 看板筛选维度不足（PARTIAL）** — 批次 Q 组四已完成（2026-11-02）
  证据：仅日期范围 + 管理员全局开关（`DashboardView.vue:252-263`）。
  验收：补齐路径、模型、用户、MCP 服务、工具、数据集维度筛选。
  落地：后端 `/dashboard/usage` 增加 route/model，`/dashboard/cost` 增加 user（管理员全局范围生效），`/dashboard/tools` 增加 serverId/toolName，`/dashboard/eval-trend` 增加 datasetId；前端筛选区补齐六个维度控件与重置按钮，用户/服务/工具/数据集选项分别取自用户列表、MCP 服务列表、服务工具与评测数据集。
- [x] **T-15 登录锁定剩余时间未透传（PARTIAL）** — 批次 Q 组四已完成（2026-11-02）
  证据：后端返回「请 X 分钟后重试」（`AuthService.java:180-184`），前端 10003 固定文案（`errors.ts:4`）。
  验收：登录页展示剩余锁定分钟数。
  落地：`toApiError` 对 10003 优先使用服务端 message，登录页原有错误提示直接展示剩余分钟数。
- [x] **T-16 刷新失败无「登录已过期」提示（PARTIAL）** — 批次 Q 组四已完成（2026-11-02）
  证据：`http.ts:39-54` 派发事件后 `main.ts:26-33` 仅跳转，无提示。
  验收：跳转登录页同时展示过期提示。
  落地：登录态失效跳转时携带 `expired=1`，登录页据此展示「登录已过期，请重新登录」提示。
- [x] **T-17 忘记密码邮件闭环缺失（PARTIAL）** — 批次 Q 收尾已完成（2026-11-02）
  证据：令牌仅在服务端日志打印（`PasswordResetService.java:32-34`），无邮件发送。
  验收：接入邮件通道，或明确「开发环境仅日志」并写入交付说明。
  落地：新增 `PasswordResetMailer`（Angus Mail 2.0.2 直连 SMTP），配置 `agenthub.mail.enabled/from/reset-url-base` 与 `agenthub.mail.smtp.*`；默认关闭时重置链接打印到服务端日志，配置后真实发信，发送失败自动降级为日志，交付说明写入 05 §9.2 A-10；实测日志降级与令牌一次性使用均正常。
- [x] **T-18 用户管理缺角色修改与重置密码（PARTIAL）** — 批次 Q 收尾已完成（2026-11-02）
  证据：仅有列表、状态、配额（`AdminUserController.java:31-45`、`AdminUsersView.vue:135-175`，契约也仅 AD-01/02）。
  验收：管理员可改角色、重置用户密码；同步契约。
  落地：`PATCH /admin/users/{id}` 支持 `role`（禁止改自己、禁止降级最后一个启用管理员），新增 `POST /admin/users/{id}/reset-password`（密码策略校验、吊销全部会话、安全通知、审计 `admin.user.reset-password`）；前端编辑弹窗增加角色选择与行内「重置密码」；契约 05 §9.9 AD-02/AD-02b 与 §12.9 同步；实测角色提升/降级、改自己 403、非法角色 400、重置后旧密码失效。
- [x] **T-19 全局错误提示未统一提供 traceId 复制（PARTIAL）** — 批次 Q 收尾已完成（2026-11-02）
  证据：仅登录/注册页展示 traceId，其余仅消息体（`errors.ts:104-108`）。
  验收：所有错误提示附带可复制 traceId。
  落地：新增 `utils/errorToast.ts` 的 `showApiError`（toast 展示追踪号 + 一键复制）与 `apiErrorMessage`（内联错误附加追踪号），全量替换 30 个页面/组件的 113 处错误提示；会话页等页面级错误态同样提供「复制」按钮（加载失败时隐藏空态与输入区）；复制复用 `utils/clipboard.ts`，样式见 `styles/global.css`。
- [x] **T-20 快捷键未覆盖 Esc 停止与新建会话（PARTIAL）** — 批次 Q 收尾已完成（2026-11-02）
  证据：仅 Ctrl/Cmd+Enter 发送、Ctrl/Cmd+K 全局搜索。
  验收：Esc 停止生成、Ctrl/Cmd+N 新建会话。
  落地：会话页监听 Esc 停止生成、Ctrl/Cmd+N 新建会话；其它页面 Ctrl/Cmd+N 跳转 `/chat?new=1` 后自动新建；输入框提示与 docs/06 同步。
