# dev-crafrstart · 四个项目一键启动与最新包

工作区四个项目的本地一键启动目录，同时存放最近一次构建的可执行包与前端产物。
所有脚本互不依赖，先跑哪个都行；重复执行会自动跳过已在运行的服务。

## 目录

```
dev-crafrstart/
├── start-all.ps1      # 一键启动全部（身份中心 → Agent → 博客 → 门户）
├── start-all.cmd      # 同上，双击即可
├── stop-all.ps1       # 一键停止（按 pid + 端口兜底）
├── stop-all.cmd       # 同上，双击即可
├── status.ps1         # 端口与包版本一览
├── start-sso.ps1      # 只启动身份中心（jar 内含前端页面）
├── start-sso-web.ps1  # 只启动身份中心前端 dev（8071，调试用）
├── start-agent.ps1    # 只启动 Agent（智能面 / 控制面 / 前端）
├── start-agent-ai.ps1 # 只启动 Agent 的 Python 智能面（8000）
├── start-blog.ps1     # 只启动博客（后端 / 前端）
├── start-portal.ps1   # 只启动生态门户（后端 / 前端）
├── _common.ps1        # 公共函数（端口、等待、启停）
├── logs/              # 运行日志与 pid（自动生成）
└── packages/          # 最新构建产物
    ├── sso/agenthub-sso-0.1.0.jar   # 已把前端构建进 static，单进程即可访问
    ├── sso/web-dist/                # 同一份前端静态产物（单独留存/可静态托管）
    ├── agent/agenthub-control-plane-0.1.0.jar
    ├── agent/web-dist/
    ├── agent/ai/                    # Python 智能面：wheel + 源码 + config
    ├── blog/agenthub-blog-service-0.1.0.jar
    ├── blog/web-dist/
    ├── portal/agenthub-portal-service-0.1.0.jar
    ├── portal/manifests/            # 项目清单，随包发布，运维可用环境变量覆盖
    └── portal/web-dist/
```

## 端口

| 服务 | 端口 | 说明 |
| --- | --- | --- |
| sso | 8070 | 身份中心，静态页面与 OIDC 同进程（前端已打进 jar） |
| sso-web | 8071 | 身份中心前端 dev server（可选，代理到 8070） |
| agent-ai | 8000 | Python 智能面（FastAPI，源码 `.venv` 启动） |
| agent-api | 8080 | Agent 控制面（上下文 `/api/v1`） |
| agent-web | 5173 | Agent 前端（Vite dev，代理 `/api`） |
| blog-api | 8090 | 博客后端（上下文 `/blog/v1`） |
| blog-web | 4324 | 博客前端（Vite dev，代理 `/blog/v1`） |
| portal-api | 8100 | 生态门户后端（上下文 `/portal/v1`，依赖 Redis） |
| portal-web | 4334 | 生态门户前端（Vite dev，代理 `/portal/v1`） |

## 前置依赖

先确保以下基础设施在运行（本地 Docker 或宿主服务）：

| 组件 | 端口 | 用途 |
| --- | --- | --- |
| MySQL | 13306 | `agenthub` / `agenthub_sso` / `blog` 三个库 |
| Redis | 6379 | 会话、限流、路由缓存 |
| MinIO | 9005 | 头像、文章配图、食记图片、曲库音频 |
| Qdrant | 6333 | 向量检索（仅 Agent 知识库，可选） |

端口不通时脚本只提醒不中断；对应后端会启动失败或功能降级。

## 使用

```powershell
# 全部启动并自动打开博客
.\start-all.ps1

# 只起某两个项目
.\start-all.ps1 -SkipAgent

# 单独启动
.\start-sso.ps1
.\start-agent.ps1
.\start-blog.ps1
.\start-portal.ps1

# 状态与停止
.\status.ps1
.\stop-all.ps1
```

Agent 前端、博客前端、门户前端使用 `npm run dev` 从源码目录启动（需要各自 `node_modules`，
Vite 代理负责把 `/api`、`/blog/v1`、`/portal/v1` 转到后端）；官方推荐用这种方式做本地联调。

门户启动脚本会设置 `PORTAL_MANIFESTS_DIR`：开发态指向 `ecosystem/manifests`，新增 JSON 无需重新打包；
该目录不存在时回退到 `packages/portal/manifests`。生产可直接用包内清单，或由运维覆盖该变量。

博客与 Agent 顶栏的“生态”入口默认指向 `http://localhost:4334/`；生产构建时用
`VITE_PORTAL_URL=https://portal.example.com/` 覆盖。

## 包的来源与刷新

`packages/` 下是最近一次构建产物，刷新命令：

```powershell
# 后端（sso 打包前必须先构建前端，产物会进 static）
cd projects\sso\web       ; npm run build
cd projects\sso\backend   ; mvn -DskipTests clean package
cd projects\agent\backend ; mvn -DskipTests clean package
cd projects\blog\backend  ; mvn -DskipTests clean package
cd projects\portal\backend ; mvn -DskipTests clean package

# 前端
cd projects\agent\web     ; npm run build
cd projects\blog\web-next ; npm run build
cd projects\portal\web    ; npm run build

# Python 智能面（wheel 可选，源码本身即可运行）
cd projects\agent\ai      ; .\.venv\Scripts\python -m pip wheel . --no-deps -w dist
```

构建后把产物拷回本目录：

```powershell
copy projects\sso\backend\target\agenthub-sso-0.1.0.jar              dev-crafrstart\packages\sso\
copy projects\agent\backend\target\agenthub-control-plane-0.1.0.jar dev-crafrstart\packages\agent\
copy projects\blog\backend\target\agenthub-blog-service-0.1.0.jar   dev-crafrstart\packages\blog\
copy projects\portal\backend\target\agenthub-portal-service-0.1.0.jar dev-crafrstart\packages\portal\
robocopy projects\sso\backend\src\main\resources\static dev-crafrstart\packages\sso\web-dist /MIR
robocopy projects\agent\web\dist     dev-crafrstart\packages\agent\web-dist /MIR
robocopy projects\blog\web-next\dist dev-crafrstart\packages\blog\web-dist  /MIR
robocopy projects\portal\web\dist    dev-crafrstart\packages\portal\web-dist /MIR
robocopy ecosystem\manifests         dev-crafrstart\packages\portal\manifests /MIR
```

Python 智能面包（不含 `.env` 密钥）刷新方式：

```powershell
robocopy projects\agent\ai\agenthub_ai dev-crafrstart\packages\agent\ai\agenthub_ai /MIR /XD __pycache__
copy projects\agent\ai\config\application.yaml dev-crafrstart\packages\agent\ai\config\
copy projects\agent\ai\pyproject.toml           dev-crafrstart\packages\agent\ai\
copy projects\agent\ai\.env.example             dev-crafrstart\packages\agent\ai\
copy projects\agent\ai\dist\agenthub_ai-1.0.0-py3-none-any.whl dev-crafrstart\packages\agent\ai\dist\
```

## 当前包版本（2026-11-24）

| 包 | 大小 | 构建时间 |
| --- | --- | --- |
| agenthub-sso-0.1.0.jar（含前端） | 55.9 MB | 2026-11-19 14:11 |
| sso web-dist | — | 2026-11-19 14:10 |
| agenthub-control-plane-0.1.0.jar | 68.5 MB | 2026-11-19 13:55 |
| agent web dist（含“生态”入口） | — | 2026-11-24 16:11 |
| agenthub_ai-1.0.0-py3-none-any.whl | 220 KB | 2026-11-19 14:11 |
| agenthub-blog-service-0.1.0.jar | 55.6 MB | 2026-11-19 13:42 |
| blog web dist（含“生态”入口） | — | 2026-11-24 16:12 |
| agenthub-portal-service-0.1.0.jar | 32.4 MB | 2026-11-24 16:47 |
| portal manifests（3 份） | — | 2026-11-24 |
| portal web dist（含新页面与动效） | — | 2026-11-24 17:41 |

> 生产部署时后端用 jar、前端用 `web-dist` 静态托管即可；本地联调优先用 dev server，
> 以便 Vite 代理生效。端口与环境变量覆盖见 `docs/blog/09-上线检查清单.md`、
> `docs/agent/08-环境启动与部署.md` 与 `docs/portal/07-实施与验收.md`；
> 门户单机网关示例见 `deploy/portal/nginx.conf`。
