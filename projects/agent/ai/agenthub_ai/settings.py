"""配置加载：YAML 打底、环境变量覆盖（docs/04 §2.2）。"""

from __future__ import annotations

import os
from functools import lru_cache
from pathlib import Path
from typing import Any

import yaml
from pydantic import BaseModel, Field, field_validator, model_validator
from pydantic_settings import (
    BaseSettings,
    PydanticBaseSettingsSource,
    SettingsConfigDict,
)

from agenthub_ai import __version__

PROJECT_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_CONFIG_FILE = PROJECT_ROOT / "config" / "application.yaml"


def _drop_prompt_env_collision() -> None:
    """Windows 的 cmd.exe 会把提示符变量 PROMPT=$P$G 带入子进程。

    它和配置项 prompt 同名，pydantic-settings 会把它当成 JSON 去解析并直接启动失败。
    这里只清理非 JSON 的 PROMPT，PROMPT__ENABLED 这类嵌套配置不受影响。
    """

    raw = os.environ.get("PROMPT")
    if raw is not None and not raw.lstrip().startswith("{"):
        os.environ.pop("PROMPT", None)


_drop_prompt_env_collision()


class ProbeTarget(BaseModel):
    """健康检查中的单个依赖目标。"""

    enabled: bool = True
    host: str = "127.0.0.1"
    port: int = Field(default=0, ge=0, le=65535)
    critical: bool = False


def _default_components() -> dict[str, ProbeTarget]:
    """YAML 缺失时的兜底组件清单，与 docs/05 §13.10 对齐。"""

    return {
        "mysql": ProbeTarget(host="127.0.0.1", port=13306, critical=True),
        "redis": ProbeTarget(host="127.0.0.1", port=6379),
        "qdrant": ProbeTarget(enabled=False, host="127.0.0.1", port=6333, critical=True),
        "embedding": ProbeTarget(enabled=False),
        "rerank": ProbeTarget(enabled=False),
        "llm": ProbeTarget(enabled=False, critical=True),
        "mcp": ProbeTarget(enabled=False),
    }


class HealthSettings(BaseModel):
    probe_timeout_ms: int = Field(default=500, ge=50, le=5000)
    components: dict[str, ProbeTarget] = Field(default_factory=_default_components)


class MockSettings(BaseModel):
    """本地占位生成参数；未配置模型密钥或深度路径未接入时使用。"""

    chunk_chars: int = Field(default=6, ge=1, le=512)
    chunk_interval_ms: int = Field(default=30, ge=0, le=1000)
    answer_prefix: str = "【P0 占位】"


class LLMSettings(BaseModel):
    """DeepSeek OpenAI 兼容接口配置（docs/04 §3.4、§5.2）。"""

    base_url: str = "https://api.deepseek.com"
    api_key: str = Field(default="", description="也可通过 DEEPSEEK_API_KEY 环境变量提供")
    timeout_s: float = Field(default=60.0, gt=0, le=300)
    connect_timeout_s: float = Field(default=10.0, gt=0, le=60)
    max_retries: int = Field(default=1, ge=0, le=3)
    temperature: float = Field(default=0.3, ge=0, le=2)
    max_tokens: int = Field(default=1024, ge=1, le=8192)
    system_prompt: str = (
        "你是 AgentHub 的中文智能助手。回答要准确、简洁，"
        "不确定时直接说明，不要编造事实。"
    )


class ModelProfileSettings(BaseModel):
    """单个模型档位的生成参数（docs/04 §3.10）。"""

    max_tokens: int = Field(default=1024, ge=1, le=8192)
    temperature: float = Field(default=0.3, ge=0, le=2)
    # 推理类模型（如 deepseek-reasoner）不接受 temperature，置 false 时不下发该字段
    supports_temperature: bool = True


class ModelRoutingSettings(BaseModel):
    """模型路由的 Python 侧校验与参数覆盖（docs/04 §3.10）。"""

    enabled: bool = False
    # 为空表示不限制；非空时请求的 model 不在清单内回退 default_model
    allowed_models: list[str] = Field(default_factory=list)
    profiles: dict[str, ModelProfileSettings] = Field(default_factory=dict)


class RoutingSettings(BaseModel):
    """意图分类参数（docs/04 §4.4、docs/05 §13.1）。"""

    classifier_timeout_s: float = Field(default=2.0, gt=0, le=10)
    classifier_max_tokens: int = Field(default=80, ge=16, le=512)
    confidence_threshold: float = Field(default=0.7, ge=0, le=1)
    cache_ttl_s: float = Field(default=60.0, gt=0, le=3600)
    cache_max_entries: int = Field(default=1000, ge=1, le=100000)
    cache_redis_ttl_s: float = Field(default=600.0, gt=0, le=86400)


class RedisSettings(BaseModel):
    """路由结果二级缓存使用的 Redis（docs/04 §4.6）。"""

    enabled: bool = True
    host: str = "127.0.0.1"
    port: int = Field(default=6379, ge=1, le=65535)
    db: int = Field(default=0, ge=0, le=15)
    password: str = ""
    timeout_s: float = Field(default=0.2, gt=0, le=5)
    retry_interval_s: float = Field(default=30.0, ge=0, le=600)


class PromptSettings(BaseModel):
    """Prompt 启用版本本地缓存（docs/04 §5.1、docs/05 §13.9）。"""

    enabled: bool = True
    cache_ttl_s: float = Field(default=300.0, gt=0, le=3600)


class DatabaseSettings(BaseModel):
    """共享 MySQL：记忆与评测按 docs/05 §13.0 只读/写入边界访问。"""

    enabled: bool = True
    host: str = "127.0.0.1"
    port: int = Field(default=13306, ge=1, le=65535)
    user: str = "root"
    password: str = "123456"
    name: str = "agenthub"
    charset: str = "utf8mb4"
    connect_timeout_s: float = Field(default=3.0, gt=0, le=30)
    read_timeout_s: float = Field(default=10.0, gt=0, le=60)
    write_timeout_s: float = Field(default=10.0, gt=0, le=60)


class MemorySettings(BaseModel):
    """长期记忆与摘要参数（docs/04 §8）。"""

    extract_min_confidence: float = Field(default=0.7, ge=0, le=1)
    max_items: int = Field(default=200, ge=1, le=5000)
    key_max_chars: int = Field(default=20, ge=1, le=64)
    value_max_chars: int = Field(default=120, ge=1, le=256)
    inject_limit: int = Field(default=5, ge=1, le=10)
    inject_token_budget: int = Field(default=400, ge=50, le=2000)
    inject_item_max_chars: int = Field(default=120, ge=10, le=256)
    summary_max_tokens: int = Field(default=500, ge=50, le=2000)
    extract_max_tokens: int = Field(default=600, ge=100, le=2000)
    extract_timeout_s: float = Field(default=30.0, gt=0, le=120)
    summary_timeout_s: float = Field(default=30.0, gt=0, le=120)


class EmbeddingSettings(BaseModel):
    """SiliconFlow 嵌入与重排配置（docs/04 §6.6、§7.6）。"""

    enabled: bool = True
    base_url: str = "https://api.siliconflow.cn/v1"
    api_key: str = Field(default="", description="通过 EMBEDDING_API_KEY 或 EMBEDDING__API_KEY 提供")
    model: str = "BAAI/bge-m3"
    dimensions: int = Field(default=1024, ge=1, le=4096)
    batch_size: int = Field(default=32, ge=1, le=128)
    concurrency: int = Field(default=4, ge=1, le=16)
    timeout_s: float = Field(default=30.0, gt=0, le=120)
    max_retries: int = Field(default=3, ge=0, le=5)
    rerank_enabled: bool = True
    rerank_model: str = "BAAI/bge-reranker-v2-m3"
    rerank_timeout_s: float = Field(default=5.0, gt=0, le=60)

    @property
    def ready(self) -> bool:
        return self.enabled and bool(self.api_key.strip())


class QdrantSettings(BaseModel):
    """Qdrant 连接配置（docs/05 §8.1）。"""

    enabled: bool = True
    url: str = Field(default_factory=lambda: os.getenv("QDRANT_URL", "http://127.0.0.1:6333"))
    api_key: str = Field(default_factory=lambda: os.getenv("QDRANT_API_KEY", ""))
    timeout_s: float = Field(default=5.0, gt=0, le=60)
    distance: str = "Cosine"
    upsert_batch: int = Field(default=128, ge=1, le=1024)


class OcrSettings(BaseModel):
    """扫描件 PDF 文本提取（RapidOCR，docs/04 §7.20、docs/05 §13.3）。"""

    # 关闭后 Java 侧的强制 OCR 请求会失败，但文本层抽取不受影响
    enabled: bool = True
    # 渲染分辨率：200 dpi 在识别率与耗时之间较均衡
    dpi: int = Field(default=200, ge=72, le=600)
    # 单文档最多 OCR 页数，超出部分截断并返回 truncated
    max_pages: int = Field(default=200, ge=1, le=2000)
    # 文本层有效字符低于该值的页面视为扫描页
    min_text_chars: int = Field(default=20, ge=0, le=500)
    # 单次请求 PDF 大小上限
    max_bytes: int = Field(default=104857600, ge=1048576, le=524288000)


class RetrievalSettings(BaseModel):
    """双路召回、查询分解与融合参数（docs/04 §7.3~§7.6、§7.13）。"""

    dense_top_k: int = Field(default=20, ge=1, le=100)
    sparse_top_k: int = Field(default=20, ge=1, le=100)
    # 送入重排的候选数；契约性能预算 250ms，过多候选会线性放大重排耗时（docs/03 §12.4）
    rerank_candidates: int = Field(default=12, ge=1, le=100)
    rerank_top_k: int = Field(default=5, ge=1, le=50)
    rrf_k: int = Field(default=60, ge=1, le=200)
    dense_weight: float = Field(default=1.0, ge=0, le=10)
    sparse_weight: float = Field(default=1.0, ge=0, le=10)
    rerank_min_score: float = Field(default=0.2, ge=0, le=1)
    # 多路融合后的候选池上限，先裁剪再送重排（docs/04 §7.13）
    candidate_pool: int = Field(default=20, ge=1, le=100)
    # 查询分解：复杂问题多路召回；LLM 默认关闭，关闭或失败时走规则（docs/04 §7.13）
    decompose_enabled: bool = True
    decompose_max_queries: int = Field(default=3, ge=2, le=5)
    decompose_min_chars: int = Field(default=12, ge=2, le=200)
    decompose_min_sub_chars: int = Field(default=4, ge=2, le=50)
    decompose_llm_enabled: bool = False
    decompose_timeout_s: float = Field(default=3.0, gt=0, le=10)
    # 实体图谱：入库构建，检索时实体直达 + 一跳扩展（docs/04 §7.14）
    graph_enabled: bool = True
    graph_top_k: int = Field(default=20, ge=1, le=100)
    graph_weight: float = Field(default=0.8, ge=0, le=10)
    graph_expand_enabled: bool = True
    graph_expand_seeds: int = Field(default=3, ge=1, le=10)
    graph_expand_limit: int = Field(default=10, ge=1, le=100)
    graph_expand_decay: float = Field(default=0.5, ge=0, le=1)
    graph_max_entities: int = Field(default=12, ge=2, le=50)
    # 图谱增强深化：默认值与 M24 行为一致（docs/04 §7.16）
    graph_expand_hops: int = Field(default=1, ge=1, le=2)
    graph_entity_aliases: dict[str, str] = Field(default_factory=dict)
    graph_min_weight: float = Field(default=0.0, ge=0, le=1)
    graph_bonus: float = Field(default=0.0, ge=0, le=1)
    # 融合质量增强：两个开关同时关闭即整体回退到 M24 的融合行为（docs/04 §7.15）
    fusion_adaptive_enabled: bool = True
    fusion_dedupe_enabled: bool = True
    fusion_doc_quota: int = Field(default=3, ge=1, le=20)
    fusion_simhash_distance: int = Field(default=3, ge=0, le=32)
    # 分层检索：父块层聚合 + 兄弟切片补齐；默认关闭即等价 M26（docs/04 §7.17）
    layer_enabled: bool = False
    layer_parent_top_k: int = Field(default=5, ge=1, le=50)
    layer_sibling_limit: int = Field(default=1, ge=0, le=10)
    layer_sibling_weight: float = Field(default=0.4, ge=0, le=1)
    # 查询改写与同义词扩展：默认关闭即等价 M27（docs/04 §7.2、§7.18）
    rewrite_enabled: bool = False
    rewrite_llm_enabled: bool = False
    rewrite_timeout_s: float = Field(default=3.0, gt=0, le=10)
    rewrite_min_chars: int = Field(default=12, ge=2, le=200)
    rewrite_max_multiplier: float = Field(default=2.0, ge=1, le=5)
    rewrite_history_turns: int = Field(default=2, ge=0, le=10)
    rewrite_cache_ttl_s: float = Field(default=600.0, ge=0, le=86400)
    synonym_enabled: bool = True
    synonym_map: dict[str, list[str]] = Field(default_factory=dict)
    synonym_max_expansions: int = Field(default=5, ge=0, le=20)
    synonym_weight: float = Field(default=0.6, ge=0, le=1)
    # 多向量晚期交互近似：默认关闭即等价 M28（docs/04 §7.19）
    multivec_enabled: bool = False
    multivec_max_queries: int = Field(default=4, ge=1, le=8)
    multivec_doc_top_k: int = Field(default=20, ge=1, le=100)
    multivec_weight: float = Field(default=0.8, ge=0, le=10)
    multivec_min_score: float = Field(default=0.0, ge=0, le=1)
    bm25_root: str = "data/bm25"
    query_max_chars: int = Field(default=500, ge=1, le=2000)


class MCPSettings(BaseModel):
    """MCP Host 参数（docs/04 §9.6、§13.6）。"""

    enabled: bool = True
    call_timeout_ms: int = Field(default=10000, ge=1000, le=60000)
    sync_timeout_s: float = Field(default=15.0, gt=0, le=60)
    # 单轮工具调用与推理轮次上限：仅用于兜底防止死循环，正常任务允许持续多步直到完成
    max_calls_per_turn: int = Field(default=200, ge=0, le=1000)
    max_steps: int = Field(default=100, ge=1, le=1000)
    result_max_bytes: int = Field(default=4096, ge=256, le=65536)
    api_result_max_bytes: int = Field(default=32768, ge=1024, le=65536)
    args_max_bytes: int = Field(default=8192, ge=256, le=65536)
    tools_cache_ttl_s: float = Field(default=60.0, gt=0, le=3600)
    protocol_version: str = "2024-11-05"
    tool_description_max_chars: int = Field(default=512, ge=32, le=2048)
    tool_schema_max_depth: int = Field(default=5, ge=1, le=10)
    tool_schema_max_props: int = Field(default=30, ge=1, le=100)
    tool_schema_max_enum: int = Field(default=20, ge=1, le=100)
    session_idle_s: float = Field(default=300.0, gt=0, le=3600)
    allow_loopback: bool = True


class EvalSettings(BaseModel):
    """评测运行器与 judge 参数（docs/04 §10）。"""

    case_timeout_s: float = Field(default=120.0, gt=0, le=600)
    max_concurrency: int = Field(default=10, ge=1, le=10)
    top_k: int = Field(default=5, ge=1, le=50)
    answer_max_tokens: int = Field(default=1024, ge=64, le=8192)
    judge_max_tokens: int = Field(default=600, ge=64, le=2048)
    judge_timeout_s: float = Field(default=60.0, gt=0, le=180)
    judge_cache_ttl_s: int = Field(default=604800, ge=60, le=2592000)
    default_seed: int = 42
    # 成本估算用单价（元/token），仅用于运行报告展示
    cost_per_token: float = Field(default=0.000002, ge=0)


class WorkflowSettings(BaseModel):
    """工作流执行约束（docs/04 §11.4、§11.6）。"""

    max_nodes: int = Field(default=20, ge=1, le=100)
    max_fanout: int = Field(default=3, ge=1, le=10)
    node_timeout_s: float = Field(default=60.0, gt=0, le=300)
    tool_timeout_s: float = Field(default=10.0, gt=0, le=60)
    retriever_timeout_s: float = Field(default=10.0, gt=0, le=60)
    total_timeout_s: float = Field(default=300.0, gt=0, le=600)
    snapshot_ttl_s: int = Field(default=86400, ge=60, le=604800)
    max_rerun_attempts: int = Field(default=4, ge=2, le=10)
    retriever_top_k: int = Field(default=5, ge=1, le=20)
    default_temperature: float = Field(default=0.3, ge=0, le=2)
    default_max_tokens: int = Field(default=1024, ge=1, le=8192)
    default_prompt: str = "请完成「{{nodeName}}」节点任务。\n输入：{{input}}\n上游：{{context}}"


class MultiAgentSettings(BaseModel):
    """多智能体协作：规划者 → 并行执行者 → 聚合者（docs/04 §3.11）。"""

    # 默认关闭：不编译团队图，行为与单 agent 完全一致
    enabled: bool = False
    max_subtasks: int = Field(default=3, ge=1, le=5)
    planner_timeout_s: float = Field(default=8.0, gt=0, le=60)
    planner_max_tokens: int = Field(default=512, ge=64, le=2048)
    executor_timeout_s: float = Field(default=30.0, gt=0, le=120)
    executor_max_tokens: int = Field(default=512, ge=64, le=2048)
    # 仅聚合节点流式输出，保证 SSE token 契约不变
    aggregate_max_tokens: int = Field(default=2048, ge=128, le=8192)


class ClarifySettings(BaseModel):
    """对话式检索：歧义澄清与多轮查询合并（docs/04 §3.12）。"""

    # 默认关闭：关闭时引擎不调用澄清逻辑，链路与 M30 完全一致
    enabled: bool = False
    # 过短且无实体的问句视为歧义；含指代但历史无法补全时同样追问
    min_chars: int = Field(default=6, ge=2, le=50)
    # 同一问题最多追问次数，避免陷入反复澄清
    max_rounds: int = Field(default=1, ge=0, le=3)
    # 可选 LLM 判定与追问句生成；关闭或失败时回退规则
    llm_enabled: bool = False
    timeout_s: float = Field(default=3.0, gt=0, le=10)
    max_tokens: int = Field(default=200, ge=32, le=512)
    max_options: int = Field(default=3, ge=1, le=5)
    history_turns: int = Field(default=2, ge=1, le=10)


class MultimodalSettings(BaseModel):
    """多模态能力：表格理解、图片理解与语音输入输出（docs/04 §7.20、§3.15）。"""

    # 图片/语音总开关，默认关闭：关闭时三个内部接口统一返回 61001
    enabled: bool = False
    # 视觉理解：复用 OpenAI 兼容 /chat/completions 的多段 content
    vision_enabled: bool = True
    vision_model: str = ""
    vision_timeout_s: float = Field(default=30.0, gt=0, le=120)
    vision_max_tokens: int = Field(default=512, ge=64, le=2048)
    vision_max_images: int = Field(default=3, ge=1, le=9)
    vision_prompt: str = "请用中文描述图片中的关键信息，并回答用户的问题。"
    # 语音识别：OpenAI 兼容 /audio/transcriptions
    asr_enabled: bool = True
    asr_model: str = "whisper-1"
    asr_timeout_s: float = Field(default=60.0, gt=0, le=180)
    asr_max_bytes: int = Field(default=10485760, ge=1024, le=26214400)
    # 语音合成：OpenAI 兼容 /audio/speech
    tts_enabled: bool = True
    tts_model: str = "tts-1"
    tts_voice: str = "alloy"
    tts_format: str = "mp3"
    tts_timeout_s: float = Field(default=60.0, gt=0, le=180)
    tts_max_chars: int = Field(default=1000, ge=1, le=4000)
    # 表格理解：入库时为 Markdown 表格生成结构化文本参与 BM25，检索时补充表格视图
    table_enabled: bool = False
    table_min_rows: int = Field(default=2, ge=1, le=10)
    table_max_rows: int = Field(default=20, ge=1, le=100)
    table_cell_max_chars: int = Field(default=60, ge=8, le=200)
    table_max_chars: int = Field(default=1200, ge=128, le=4000)


class ReactSettings(BaseModel):
    """ReAct 深度化：观察驱动再规划与循环/失败保护（docs/04 §3.14）。"""

    # 默认关闭：关闭时不注入观察摘要、不做循环检测，行为与 M32 完全一致
    enabled: bool = False
    # 推理轮次上限（含首轮），开启时覆盖 mcp.max_steps
    max_steps: int = Field(default=100, ge=1, le=1000)
    # 同一工具+参数的重复调用次数上限，超过即判定循环并停止继续调用
    max_duplicate_calls: int = Field(default=1, ge=0, le=5)
    # 连续工具失败达到阈值后关闭工具，强制基于已有观察作答
    max_consecutive_failures: int = Field(default=2, ge=1, le=5)
    # 单次工具失败后的内部重试次数，不产生额外事件
    retry_failed_tools: int = Field(default=1, ge=0, le=2)
    # 每轮工具执行后注入模型的观察摘要长度上限
    observation_max_chars: int = Field(default=800, ge=128, le=2000)
    # 是否注入「观察 → 再规划」提示；关闭时仅保留循环与失败保护
    replan_hint: bool = True


class RegressionSettings(BaseModel):
    """检索质量自动回归：定时执行检索口径评测并对比基线（docs/04 §10.10）。"""

    # 默认关闭：关闭时不创建定时任务，评测链路与 M31 完全一致
    enabled: bool = False
    # 首次延迟与执行间隔；间隔过长时可用环境变量 REGRESSION__INTERVAL_S 覆盖
    interval_s: int = Field(default=86400, ge=300, le=604800)
    initial_delay_s: int = Field(default=60, ge=0, le=3600)
    # 定时回归使用的数据集与知识库范围；datasetId 为空时不启动调度
    dataset_id: str = ""
    kb_ids: list[str] = Field(default_factory=list, max_length=20)
    top_k: int = Field(default=5, ge=1, le=20)
    max_cases: int = Field(default=200, ge=1, le=1000)
    concurrency: int = Field(default=4, ge=1, le=10)
    # 显式基线运行；为空时自动选择同数据集的上一次回归运行
    baseline_run_id: str = ""
    # 门禁阈值：相对基线下降超过 regression_delta 或低于绝对目标即失败
    regression_delta: float = Field(default=0.03, ge=0, le=1)
    target_recall: float = Field(default=0.85, ge=0, le=1)
    target_mrr: float = Field(default=0.75, ge=0, le=1)
    max_p95_ms: int = Field(default=800, ge=1, le=60000)
    # 趋势查询与保留的历史运行数量
    keep_runs: int = Field(default=30, ge=1, le=365)


class _YamlSource(PydanticBaseSettingsSource):
    """把 YAML 作为低于环境变量的配置源。"""

    def __init__(self, settings_cls: type[BaseSettings], path: Path | None) -> None:
        super().__init__(settings_cls)
        self._path = path
        self._data = self._load()

    def _load(self) -> dict[str, Any]:
        if self._path is None or not self._path.exists():
            return {}
        try:
            raw = yaml.safe_load(self._path.read_text(encoding="utf-8")) or {}
        except yaml.YAMLError as exc:
            raise ValueError(f"配置文件解析失败: {self._path}: {exc}") from exc
        if not isinstance(raw, dict):
            raise ValueError(f"配置文件顶层必须是对象: {self._path}")
        return raw

    def get_field_value(self, field: Any, field_name: str) -> tuple[Any, str, bool]:
        return self._data.get(field_name), field_name, False

    def __call__(self) -> dict[str, Any]:
        return self._data


def _config_path() -> Path | None:
    configured = os.getenv("AGENTHUB_CONFIG")
    if configured:
        path = Path(configured)
        return path if path.is_absolute() else PROJECT_ROOT / path
    return DEFAULT_CONFIG_FILE


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=PROJECT_ROOT / ".env",
        env_file_encoding="utf-8",
        env_nested_delimiter="__",
        extra="ignore",
        case_sensitive=False,
    )

    app_name: str = "agenthub-ai"
    version: str = __version__
    env: str = "local"
    host: str = "127.0.0.1"
    port: int = Field(default=8000, ge=1, le=65535)
    internal_token: str = "local-dev-internal-token"
    # 控制面地址：工作空间文件工具通过该地址回调 Java 内部接口
    java_base_url: str = "http://127.0.0.1:8080"
    trace_header: str = "X-Trace-Id"
    event_version: str = "v1"
    heartbeat_interval_s: float = Field(default=15.0, gt=0)
    # 0 表示不限制单轮时长：任务只受 token 配额约束，不能被固定时长截断
    stream_timeout_s: float = Field(default=0.0, ge=0)
    default_model: str = "deepseek-chat"
    log_level: str = "INFO"
    log_format: str = "json"

    health: HealthSettings = Field(default_factory=HealthSettings)
    mock: MockSettings = Field(default_factory=MockSettings)
    llm: LLMSettings = Field(default_factory=LLMSettings)
    model_routing: ModelRoutingSettings = Field(default_factory=ModelRoutingSettings)
    routing: RoutingSettings = Field(default_factory=RoutingSettings)
    redis: RedisSettings = Field(default_factory=RedisSettings)
    database: DatabaseSettings = Field(default_factory=DatabaseSettings)
    prompt: PromptSettings = Field(default_factory=PromptSettings)
    memory: MemorySettings = Field(default_factory=MemorySettings)
    eval: EvalSettings = Field(default_factory=EvalSettings)
    mcp: MCPSettings = Field(default_factory=MCPSettings)
    embedding: EmbeddingSettings = Field(default_factory=EmbeddingSettings)
    qdrant: QdrantSettings = Field(default_factory=QdrantSettings)
    ocr: OcrSettings = Field(default_factory=OcrSettings)
    retrieval: RetrievalSettings = Field(default_factory=RetrievalSettings)
    workflow: WorkflowSettings = Field(default_factory=WorkflowSettings)
    multi_agent: MultiAgentSettings = Field(default_factory=MultiAgentSettings)
    clarify: ClarifySettings = Field(default_factory=ClarifySettings)
    multimodal: MultimodalSettings = Field(default_factory=MultimodalSettings)
    react: ReactSettings = Field(default_factory=ReactSettings)
    regression: RegressionSettings = Field(default_factory=RegressionSettings)

    # 扁平环境变量兼容：EMBEDDING_API_KEY / DEEPSEEK_API_KEY 在 .env 与 shell 中均可直接使用
    embedding_api_key: str = Field(default="", exclude=True, validation_alias="EMBEDDING_API_KEY")
    deepseek_api_key: str = Field(default="", exclude=True, validation_alias="DEEPSEEK_API_KEY")

    @model_validator(mode="after")
    def _apply_flat_api_keys(self) -> Settings:
        if self.embedding_api_key and not self.embedding.api_key:
            self.embedding.api_key = self.embedding_api_key
        if self.deepseek_api_key:
            self.llm.api_key = self.deepseek_api_key
        return self

    @field_validator("internal_token")
    @classmethod
    def _token_required(cls, value: str) -> str:
        if not value or not value.strip():
            raise ValueError("INTERNAL_TOKEN 不能为空")
        return value

    @classmethod
    def settings_customise_sources(
        cls,
        settings_cls: type[BaseSettings],
        init_settings: PydanticBaseSettingsSource,
        env_settings: PydanticBaseSettingsSource,
        dotenv_settings: PydanticBaseSettingsSource,
        file_secret_settings: PydanticBaseSettingsSource,
    ) -> tuple[PydanticBaseSettingsSource, ...]:
        return (
            init_settings,
            env_settings,
            dotenv_settings,
            _YamlSource(settings_cls, _config_path()),
            file_secret_settings,
        )


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings()
