"""长期记忆候选的校验与清洗（docs/04 §8.3）。

只做纯函数，便于单测；模型输出与规则兜底共用同一套约束。
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Any

ALLOWED_TYPES = ("preference", "fact", "constraint")

# 敏感信息：手机号、身份证、银行卡、密码/密钥赋值
_SENSITIVE = (
    re.compile(r"(?<!\d)1[3-9]\d{9}(?!\d)"),
    re.compile(r"(?<!\d)\d{17}[\dXx](?!\d)"),
    re.compile(r"(?<!\d)\d{16,19}(?!\d)"),
    re.compile(
        r"(密码|口令|密钥|私钥|secret|api[_-]?key|access[_-]?token|refresh[_-]?token)"
        r"\s*(是|为|[:：=])\s*\S+",
        re.IGNORECASE,
    ),
)

# 临时信息：一次性任务与强时态词不进入长期记忆。
# 不使用「现在/目前」这类常见陈述词，避免把「目前在使用 Vue 3」误判为临时信息。
_TEMPORARY = re.compile(
    r"(今天|今晚|明天|昨天|这次|本次|刚刚|刚才|稍后|待会|等会|这周|本周|这月|本月|临时|暂时)"
)

_WHITESPACE = re.compile(r"\s+")
# 规则兜底的候选类型判定，与 Java 侧 MemoryExtractor 保持一致的语义
_FACT = re.compile(r"(我的(名字|昵称|职业|公司|职位|生日|邮箱|城市|时区)(是|为)|我叫)")
_PROJECT = re.compile(r"(我在(用|使用|开发|做)|我的项目|我们(项目|团队|公司)|技术栈)")
_CONSTRAINT = re.compile(
    r"(禁止|(以后|今后|每次|始终|一直|永远).{0,8}(不要|别|必须|一定要)"
    r"|(不要|别).{0,6}(再|用|发|给|提|加|写|输出|出现|包含|带|显示))"
)
_PREFERENCE = re.compile(
    r"(我喜欢|我偏好|我更(喜欢|希望|习惯)|以后(请)?(用|按|都|尽量)"
    r"|以后.{0,8}(回答|回复|输出|写|先给|直接)"
    r"|回答(时)?(请)?(简洁|详细|中文|英文|用中文|用英文)"
    r"|回复(时)?(请)?(简洁|详细|中文|英文)"
    r"|请(以后)?(尽量)?(用中文|用英文|简洁|详细|分点|列表)回答)"
)
_CLAUSE_SPLIT = re.compile(r"[。！？!?；;\n]+")


@dataclass(slots=True, frozen=True)
class Candidate:
    """通过校验的记忆候选。"""

    type: str
    key: str
    value: str
    confidence: float
    evidence_message_id: str | None = None


@dataclass(slots=True, frozen=True)
class Validation:
    candidate: Candidate | None
    reason: str


def is_sensitive(text: str) -> bool:
    return any(pattern.search(text) for pattern in _SENSITIVE)


def is_temporary(text: str) -> bool:
    return bool(_TEMPORARY.search(text))


def normalize_text(text: str) -> str:
    return _WHITESPACE.sub(" ", text).strip().strip("\"'“”‘’")


def default_key(mem_type: str) -> str:
    if mem_type == "fact":
        return "个人信息"
    if mem_type == "constraint":
        return "交流约束"
    return "个人偏好"


def validate_candidate(
    raw: dict[str, Any],
    *,
    min_confidence: float,
    key_max_chars: int,
    value_max_chars: int,
    allowed_evidence: set[str] | None = None,
) -> Validation:
    """校验单条候选；返回清洗后的候选或跳过原因。"""

    mem_type = str(raw.get("type") or "").strip().lower()
    if mem_type not in ALLOWED_TYPES:
        return Validation(None, "invalid_type")

    value = normalize_text(str(raw.get("value") or ""))
    if not value:
        return Validation(None, "empty_value")
    if is_sensitive(value):
        return Validation(None, "sensitive")
    if is_temporary(value):
        return Validation(None, "temporary")

    key = normalize_text(str(raw.get("key") or "")) or default_key(mem_type)
    key = key[:key_max_chars]
    value = value[:value_max_chars]

    try:
        confidence = float(raw.get("confidence", 0))
    except (TypeError, ValueError):
        return Validation(None, "invalid_confidence")
    if confidence < min_confidence:
        return Validation(None, "low_confidence")
    confidence = min(max(confidence, 0.0), 1.0)

    evidence = raw.get("evidence_message_id") or raw.get("evidenceMessageId")
    evidence_id = str(evidence).strip() if evidence else None
    if evidence_id and allowed_evidence is not None and evidence_id not in allowed_evidence:
        return Validation(None, "unknown_evidence")

    return Validation(
        Candidate(
            type=mem_type,
            key=key,
            value=value,
            confidence=round(confidence, 3),
            evidence_message_id=evidence_id,
        ),
        "ok",
    )


def rule_candidates(text: str, *, message_id: str | None = None, limit: int = 3) -> list[dict[str, Any]]:
    """无模型时的规则兜底：按分句匹配事实、约束与偏好。"""

    if not text or not text.strip():
        return []
    results: list[dict[str, Any]] = []
    seen: set[tuple[str, str]] = set()
    for clause in _CLAUSE_SPLIT.split(text):
        cleaned = normalize_text(clause)
        if len(cleaned) < 3:
            continue
        item = _classify(cleaned, message_id)
        if item is None:
            continue
        marker = (item["key"], item["value"])
        if marker in seen:
            continue
        seen.add(marker)
        results.append(item)
        if len(results) >= limit:
            break
    return results


def _classify(value: str, message_id: str | None) -> dict[str, Any] | None:
    if _FACT.search(value):
        return _item("fact", _fact_key(value), value, 0.90, message_id)
    if _PROJECT.search(value):
        return _item("fact", "项目背景", value, 0.85, message_id)
    if _CONSTRAINT.search(value):
        return _item("constraint", "交流约束", value, 0.80, message_id)
    if _PREFERENCE.search(value):
        return _item("preference", _preference_key(value), value, 0.85, message_id)
    return None


def _fact_key(value: str) -> str:
    """事实拆成具体键，避免姓名、城市等信息互相覆盖。"""
    if any(word in value for word in ("名字", "昵称", "我叫")):
        return "姓名"
    if any(word in value for word in ("职业", "职位")):
        return "职业"
    if "公司" in value:
        return "公司"
    if any(word in value for word in ("城市", "时区")):
        return "所在城市"
    if "生日" in value:
        return "生日"
    if "邮箱" in value:
        return "邮箱"
    return "个人信息"


def _preference_key(value: str) -> str:
    if any(word in value for word in ("回答", "回复", "风格", "简洁", "详细")):
        return "回答风格"
    if any(word in value for word in ("格式", "表格", "列表")) or "markdown" in value.lower():
        return "回答格式"
    if any(word in value for word in ("中文", "英文", "语言")):
        return "回答语言"
    return "个人偏好"


def _item(
    mem_type: str,
    key: str,
    value: str,
    confidence: float,
    message_id: str | None,
) -> dict[str, Any]:
    return {
        "type": mem_type,
        "key": key,
        "value": value,
        "confidence": confidence,
        "evidence_message_id": message_id,
    }
