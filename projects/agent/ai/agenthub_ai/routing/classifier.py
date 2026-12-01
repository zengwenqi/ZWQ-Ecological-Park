"""意图分类器：单次 JSON 输出，2s 硬超时（docs/04 §4.4、docs/05 §13.1）。"""

from __future__ import annotations

import asyncio
import json
import logging
import re
import time
from dataclasses import dataclass
from typing import Sequence

from agenthub_ai.api.schemas import HistoryMessage, RouteRequest
from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.routing.labels import INTENT_LABELS, IntentLabel
from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

_CLASSIFIER_PROMPT = """你是意图分类器。请判断用户问题属于哪一类，只输出 JSON。

类别定义：
- chitchat：问候、闲聊、情绪表达，无需事实或工具
- general_qa：通识问答、写作、翻译、解释概念
- knowledge_qa：需要依据给定知识库或文档内容回答
- tool_task：需要调用外部工具获取实时或业务数据
- multi_step：需要多次工具调用或检索后再综合
- workflow_task：明确要求运行某个已编排流程

判定规则：
1. 只依据问题本身与最近一轮上下文，不臆测用户意图。
2. 涉及"文档、资料、手册、报告"且需要具体内容时，选 knowledge_qa。
3. 涉及实时数据、业务系统、具体单号时，选 tool_task。
4. 同时需要工具与文档，或需要多步才完成时，选 multi_step。
5. 无法确定时选 general_qa，并把 confidence 设为 0.5。

用户问题：
<question>{question}</question>

最近一轮上下文：
<context>{context}</context>

输出格式：
{{"label":"<类别>","confidence":0.0,"reason":"<20字以内>"}}"""

_LABEL_RE = re.compile(r'"label"\s*:\s*"([^"]+)"')
_CONFIDENCE_RE = re.compile(r'"confidence"\s*:\s*([0-9]*\.?[0-9]+)')
_JSON_OBJECT_RE = re.compile(r"\{[\s\S]*\}")
_FENCE_RE = re.compile(r"^```[a-zA-Z]*\s*|\s*```$")


class ClassificationError(Exception):
    """分类失败，调用方应降级为快路径。"""


@dataclass(slots=True)
class Classification:
    label: IntentLabel
    confidence: float
    reason: str


def format_last_turn(history: Sequence[HistoryMessage]) -> str:
    if not history:
        return "无"
    return "\n".join(f"{item.role}: {item.content}" for item in history[-2:])


def build_prompt(question: str, context: str = "无") -> str:
    return _CLASSIFIER_PROMPT.format(question=question.strip(), context=context.strip() or "无")


def _strip_fence(text: str) -> str:
    cleaned = text.strip()
    if cleaned.startswith("```"):
        cleaned = _FENCE_RE.sub("", cleaned).strip()
    return cleaned


def _load_json(text: str) -> dict | None:
    try:
        payload = json.loads(text)
    except json.JSONDecodeError:
        match = _JSON_OBJECT_RE.search(text)
        if match is None:
            return None
        try:
            payload = json.loads(match.group(0))
        except json.JSONDecodeError:
            return None
    return payload if isinstance(payload, dict) else None


def _regex_extract(text: str) -> dict | None:
    label_match = _LABEL_RE.search(text)
    confidence_match = _CONFIDENCE_RE.search(text)
    if label_match is None or confidence_match is None:
        return None
    return {"label": label_match.group(1), "confidence": confidence_match.group(1)}


def parse_classification(text: str) -> Classification:
    """解析模型输出；任何非法结果都抛 ClassificationError。"""

    cleaned = _strip_fence(text)
    if not cleaned:
        raise ClassificationError("分类结果为空")

    payload = _load_json(cleaned) or _regex_extract(cleaned)
    if payload is None:
        raise ClassificationError("分类结果不是合法 JSON")

    label = str(payload.get("label", "")).strip()
    if label not in INTENT_LABELS:
        raise ClassificationError(f"未知意图标签: {label or '<empty>'}")

    try:
        confidence = float(payload.get("confidence"))
    except (TypeError, ValueError) as exc:
        raise ClassificationError("置信度不是数字") from exc
    if not 0 <= confidence <= 1:
        raise ClassificationError("置信度超出 0~1")

    reason = str(payload.get("reason") or "").strip()[:20]
    return Classification(label=label, confidence=confidence, reason=reason)  # type: ignore[arg-type]


async def classify(request: RouteRequest, *, client: DeepSeekClient, settings: Settings) -> Classification:
    """调用模型完成分类；失败或超时统一抛 ClassificationError。"""

    if not client.available:
        raise ClassificationError("未配置模型密钥")

    cfg = settings.routing
    started = time.perf_counter()
    logger.info(
        "route_classify_start",
        extra={
            "event": "route_classify_start",
            "questionLength": len(request.question),
            "historyCount": len(request.history),
            "allowedToolCount": request.allowedToolCount,
            "model": settings.default_model,
        },
    )

    buffer: list[str] = []
    try:
        async with asyncio.timeout(cfg.classifier_timeout_s):
            async for chunk in client.stream_chat(
                [{"role": "user", "content": build_prompt(request.question, format_last_turn(request.history))}],
                temperature=0.0,
                max_tokens=cfg.classifier_max_tokens,
            ):
                if chunk.delta:
                    buffer.append(chunk.delta)
    except TimeoutError as exc:
        raise ClassificationError("分类超时") from exc
    except LLMError as exc:
        raise ClassificationError(f"分类模型调用失败: {exc.message}") from exc

    classification = parse_classification("".join(buffer))
    logger.info(
        "route_classify_end",
        extra={
            "event": "route_classify_end",
            "label": classification.label,
            "confidence": classification.confidence,
            "durationMs": int((time.perf_counter() - started) * 1000),
        },
    )
    return classification
