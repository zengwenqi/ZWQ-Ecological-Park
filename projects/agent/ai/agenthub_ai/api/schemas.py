"""内部接口请求模型（docs/05 §13.2）。"""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from agenthub_ai.routing.labels import IntentLabel, RouteName, RouteReason


class Budget(BaseModel):
    model_config = ConfigDict(extra="ignore")

    contextTokens: int = Field(default=8000, ge=128, le=64000)
    historyTurns: int = Field(default=6, ge=0, le=20)
    maxToolCalls: int = Field(default=200, ge=0, le=1000)


class HistoryMessage(BaseModel):
    model_config = ConfigDict(extra="ignore")

    role: Literal["user", "assistant"]
    content: str = Field(min_length=1, max_length=4000)


class ChatStreamRequest(BaseModel):
    model_config = ConfigDict(extra="ignore")

    requestId: str = Field(min_length=1, max_length=64)
    traceId: str | None = Field(default=None, max_length=64)
    userId: str = Field(min_length=1, max_length=64)
    conversationId: str = Field(min_length=1, max_length=64)
    userMessageId: str = Field(min_length=1, max_length=64)
    assistantMessageId: str = Field(min_length=1, max_length=64)
    content: str = Field(min_length=1, max_length=4000)
    mode: Literal["auto", "fast", "deep"] = "auto"
    kbIds: list[str] = Field(default_factory=list, max_length=3)
    attachmentDocIds: list[str] = Field(default_factory=list, max_length=3)
    regenerateFromMessageId: str | None = None
    memoryEnabled: bool = False
    allowedTools: list[str] = Field(default_factory=list, max_length=50)
    # 会话绑定的工作空间目录；存在时注入内置文件工具
    workspaceFolderId: str | None = Field(default=None, max_length=64)
    model: str | None = Field(default=None, max_length=64)
    # 自定义模型请求级覆盖：Java 仅在管理员配置的模型被选中时下发
    baseUrl: str | None = Field(default=None, max_length=512)
    apiKey: str | None = Field(default=None, max_length=512)
    budget: Budget = Field(default_factory=Budget)
    deadlineAt: int
    # Java 控制面已算好的注入素材，避免 Python 重复检索（docs/04 §8.5）
    memorySnippets: list[str] = Field(default_factory=list, max_length=20)
    summary: str | None = Field(default=None, max_length=8000)
    history: list[HistoryMessage] = Field(default_factory=list, max_length=20)

    @field_validator("content")
    @classmethod
    def _content_not_blank(cls, value: str) -> str:
        cleaned = value.strip()
        if not cleaned:
            raise ValueError("content 不能为空")
        return cleaned


class MemorySummaryRequest(BaseModel):
    """I-08 摘要请求（docs/05 §13.5）。"""

    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    userId: str = Field(min_length=1, max_length=64)
    conversationId: str = Field(min_length=1, max_length=64)
    fromMessageId: str | None = Field(default=None, max_length=64)
    toMessageId: str | None = Field(default=None, max_length=64)
    previousSummary: str | None = Field(default=None, max_length=8000)
    maxTokens: int = Field(default=500, ge=50, le=2000)


class MemorySummaryResult(BaseModel):
    summary: str
    tokensIn: int = 0
    tokensOut: int = 0
    coversUpToMessageId: str | None = None
    model: str
    cost: float = 0
    truncated: bool = False


class MemoryExtractRequest(BaseModel):
    """I-09 记忆抽取请求（docs/05 §13.5）。"""

    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    userId: str = Field(min_length=1, max_length=64)
    conversationId: str = Field(min_length=1, max_length=64)
    messageIds: list[str] = Field(min_length=1, max_length=50)
    minConfidence: float = Field(default=0.6, ge=0, le=1)


class MemoryItemResult(BaseModel):
    id: str
    type: str
    key: str
    value: str
    confidence: float


class MemoryExtractResult(BaseModel):
    created: int = 0
    merged: int = 0
    skipped: int = 0
    items: list[MemoryItemResult] = Field(default_factory=list)


class RouteRequest(BaseModel):
    """I-01 意图分类请求（docs/05 §13.1）。"""

    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    userId: str | None = Field(default=None, max_length=64)
    conversationId: str | None = Field(default=None, max_length=64)
    question: str = Field(min_length=1, max_length=4000)
    hasKbSelection: bool
    attachmentCount: int = Field(ge=0, le=50)
    allowedToolCount: int = Field(ge=0, le=100)
    history: list[HistoryMessage] = Field(default_factory=list, max_length=6)

    @field_validator("question")
    @classmethod
    def _question_not_blank(cls, value: str) -> str:
        cleaned = value.strip()
        if not cleaned:
            raise ValueError("question 不能为空")
        return cleaned


class RouteResult(BaseModel):
    """I-01 响应，`data` 部分（docs/05 §13.1）。"""

    route: RouteName
    intent: IntentLabel
    confidence: float = Field(ge=0, le=1)
    reason: RouteReason
    cacheHit: bool = False
    latencyMs: int = Field(ge=0)


class EvalRetrievalConfig(BaseModel):
    """检索参数快照（docs/05 §13.7）。"""

    model_config = ConfigDict(extra="ignore")

    denseTopK: int = 20
    sparseTopK: int = 20
    rerankTopK: int = 5
    rrfK: int = 60
    rerankMinScore: float = 0.2
    rerankEnabled: bool = True
    # 检索引擎：lexical 为评测自带的词面检索（默认，行为与 M31 一致）；
    # pipeline 走真实 RAG 召回链路，用于检索质量回归（docs/04 §10.10）
    engine: str = "lexical"


class EvalModelRuntime(BaseModel):
    """Java 控制面解析出的模型运行时参数。

    <p>仅随请求下发，用于按模型配置的上游网关调用；不进入运行快照，
    避免 API Key 落库。</p>
    """

    model_config = ConfigDict(extra="ignore")

    baseUrl: str | None = Field(default=None, max_length=512)
    apiKey: str | None = Field(default=None, max_length=512)
    judgeBaseUrl: str | None = Field(default=None, max_length=512)
    judgeApiKey: str | None = Field(default=None, max_length=512)


class EvalRunConfig(BaseModel):
    """评测配置快照；取值范围由服务层校验并映射 60007/60010。"""

    model_config = ConfigDict(extra="ignore")

    kbIds: list[str] = Field(default_factory=list, max_length=20)
    retrieval: EvalRetrievalConfig = Field(default_factory=EvalRetrievalConfig)
    promptVersions: dict[str, int] = Field(default_factory=dict)
    model: str | None = Field(default=None, max_length=64)
    judgeModel: str | None = Field(default=None, max_length=64)
    modelRuntime: EvalModelRuntime = Field(default_factory=EvalModelRuntime)
    concurrency: int = 10
    seed: int = 42
    maxTokens: int = 1024
    # 最多执行的用例数；0 表示不限制，回归场景用它控制耗时（docs/04 §10.10）
    maxCases: int = 0
    # 仅检索不生成：跳过生成与 judge，用于质量回归的召回指标（docs/04 §10.10）
    retrievalOnly: bool = False
    # 运行类型：standard 为常规评测，regression 结束后执行门禁对比（docs/04 §10.10）
    kind: str = "standard"
    baselineRunId: str | None = Field(default=None, max_length=64)


class EvalRunCreateRequest(BaseModel):
    """I-15 发起评测请求（docs/05 §13.7）。"""

    model_config = ConfigDict(extra="ignore", populate_by_name=True)

    traceId: str | None = Field(default=None, max_length=64)
    userId: str = Field(min_length=1, max_length=64)
    runId: str = Field(min_length=1, max_length=64)
    datasetId: str = Field(min_length=1, max_length=64)
    name: str = Field(default="", max_length=100)
    runConfig: EvalRunConfig = Field(default_factory=EvalRunConfig, alias="config")


class EvalRunCreated(BaseModel):
    runId: str
    datasetId: str
    status: str
    total: int
    createdAt: int | None = None


class EvalRunDetail(BaseModel):
    runId: str
    datasetId: str
    name: str
    status: str
    progress: int
    total: int
    succeeded: int
    failed: int
    metrics: dict[str, Any] | None = None
    errorMessage: str | None = None
    startedAt: int | None = None
    finishedAt: int | None = None
    createdAt: int | None = None


class EvalCancelResult(BaseModel):
    status: str


class EvalRetryFailedRequest(BaseModel):
    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    newRunId: str = Field(min_length=1, max_length=64)
    # 重跑沿用原配置快照，但运行时参数不落库，需由 Java 重新下发
    modelRuntime: EvalModelRuntime = Field(default_factory=EvalModelRuntime)


class EvalRegressionRequest(BaseModel):
    """I-19 发起检索质量回归请求（docs/05 §13.11）。"""

    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    userId: str = Field(default="system", min_length=1, max_length=64)
    runId: str = Field(min_length=1, max_length=64)
    datasetId: str | None = Field(default=None, max_length=64)
    kbIds: list[str] | None = Field(default=None, max_length=20)
    topK: int | None = Field(default=None, ge=1, le=20)
    baselineRunId: str | None = Field(default=None, max_length=64)


class EvalRetryFailedResult(BaseModel):
    newRunId: str
    total: int
    status: str


class WorkflowRunRequest(BaseModel):
    """I-19 工作流运行（docs/05 §13.8）。"""

    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    runId: str = Field(min_length=1, max_length=64)
    workflowId: str = Field(min_length=1, max_length=64)
    workflowVersion: int | None = Field(default=None, ge=0)
    userId: str = Field(min_length=1, max_length=64)
    inputs: dict[str, Any] = Field(default_factory=dict)
    resumeFromNodeId: str | None = Field(default=None, max_length=64)


class WorkflowRerunRequest(BaseModel):
    """I-21 工作流重跑（docs/05 §13.8）。"""

    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    fromNodeId: str = Field(min_length=1, max_length=64)
    resumeFromNodeId: str | None = Field(default=None, max_length=64)
    userId: str | None = Field(default=None, max_length=64)
