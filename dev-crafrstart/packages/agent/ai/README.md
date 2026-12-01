# Agent Python 智能面 · 发布包

FastAPI 服务，端口 **8000**，供控制面（8080）调用。这里放的是最近一次构建的
wheel 与可直接运行的源码/配置，便于离线恢复到一台新机器。

## 内容

```
ai/
├── agenthub_ai/                     # Python 包源码（与 projects/agent/ai 一致）
├── config/application.yaml          # 运行时配置（模型、检索、路由）
├── pyproject.toml                   # 依赖与打包定义
├── .env.example                     # 环境变量模板，复制为 .env 后填密钥
└── dist/
    └── agenthub_ai-1.0.0-py3-none-any.whl
```

> `.env` 含密钥，**未**放进包内；首次部署请 `copy .env.example .env` 后填写
> `INTERNAL_TOKEN`、`DEEPSEEK_API_KEY`、`EMBEDDING_API_KEY`。

## 运行方式

本机已有项目虚拟环境时，一键脚本会直接用
`projects/agent/ai/.venv` 启动（`dev-crafrstart/start-agent-ai.ps1`）。

在全新机器上从本包恢复：

```powershell
cd dev-crafrstart\packages\agent\ai
python -m venv .venv
.\.venv\Scripts\pip install .\dist\agenthub_ai-1.0.0-py3-none-any.whl
copy .env.example .env    # 填写密钥
.\.venv\Scripts\python -m uvicorn agenthub_ai.main:app --host 127.0.0.1 --port 8000
```

或按源码方式安装（需要本目录下的 `agenthub_ai/` 与 `pyproject.toml`）：

```powershell
.\.venv\Scripts\pip install -e .
```

依赖：Python ≥ 3.11；MySQL `13306`、Redis `6379`、Qdrant `6333` 需可达
（Qdrant 不可用时知识库能力降级，健康检查为 `degraded`）。

## 健康检查

```powershell
curl -H "X-Internal-Token: <INTERNAL_TOKEN>" http://127.0.0.1:8000/internal/v1/health
```
