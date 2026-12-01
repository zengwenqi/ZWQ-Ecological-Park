"""长期记忆抽取（docs/04 §8.3、docs/05 §13.5 I-09）。

优先调用模型输出结构化 JSON；未配置密钥或解析失败时降级为规则兜底，
两条路径共用同一套校验规则，保证入库口径一致。
"""

from __future__ import annotations

import json
import logging
import re
from dataclasses import dataclass, field
from typing import Any, Sequence

from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.memory.rules import Candidate, rule_candidates, validate_candidate
from agenthub_ai.memory.store import MessageRow
from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

_FENCE = re.compile(r"^```[a-zA-Z]*\s*|\s*```$")
_MAX_MESSAGES = 20
_MAX_DIALOGUE_CHARS = 4000

_EXTRACT_PROMPT = (
    "你是长期记忆抽取器。请从对话中抽取值得跨会话记住的稳定信息，供之后的对话复用。\n"
    "【要抽】\n"
    "1. 用户偏好：回答风格、格式、语言、篇幅、工具偏好。\n"
    "2. 用户事实：姓名/职业/公司/城市/技术栈/正在做的项目或长期目标。\n"
    "3. 用户约束：长期有效的禁止项或必须遵守的规则，包括用户明确说“以后/每次/始终/这个项目约定”的要求。\n"
    "【不要抽】\n"
    "4. 一次性任务指令，例如“帮我改这段代码”“解释一下这个报错”。\n"
    "5. 临时状态，例如“今天/这次/刚刚/现在正在做什么”。\n"
    "6. 手机号、身份证、银行卡、密码、密钥、token 等敏感信息。\n"
    "【输出要求】\n"
    "7. type 只能是 preference/fact/constraint。\n"
    "8. key 必须具体（2~10 字），例如「回答风格」「技术栈」「所在城市」「项目约定」；"
    "禁止使用“个人偏好/个人信息/交流约束”这类空泛 key。\n"
    "9. value 不超过 120 字，写成第三人称陈述句，例如“用户偏好先给结论再给依据”。\n"
    "10. confidence 取 0~1；evidence_message_id 必须来自给定消息。\n"
    "11. 没有可抽取内容时返回 {\"items\":[]}。\n"
    "【示例】\n"
    "- 用户：“以后回答简洁点，先给结论” → preference / 回答风格 / 用户偏好回答简洁、先给结论\n"
    "- 用户：“我在用 Vue 3 + Spring Boot 开发 AgentHub” → fact / 技术栈 / "
    "用户在开发 AgentHub，技术栈为 Vue 3 + Spring Boot\n"
    "- 用户：“这个项目不要用 Mock，始终走真实链路” → constraint / 项目约定 / "
    "项目约定不使用 Mock，始终走真实链路\n"
    "- 用户：“帮我把这个函数改成 async” → 不抽取\n"
    '只输出 JSON：{"items":[{"type":"preference","key":"回答风格",'
    '"value":"用户偏好先给结论再给依据","confidence":0.86,"evidence_message_id":"01J..."}]}'
)


@dataclass(slots=True)
class ExtractionOutcome:
    candidates: list[Candidate] = field(default_factory=list)
    skipped: int = 0
    source: str = "rule"


def parse_items(raw: str) -> list[dict[str, Any]]:
    """容忍代码围栏与前后缀说明，只取第一个 JSON 对象中的 items。"""

    text = _FENCE.sub("", raw.strip())
    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        raise ValueError("模型输出不是 JSON 对象")
    payload = json.loads(text[start : end + 1])
    items = payload.get("items")
    if not isinstance(items, list):
        raise ValueError("模型输出缺少 items 数组")
    return [item for item in items if isinstance(item, dict)]


def _dialogue(messages: Sequence[MessageRow]) -> str:
    lines: list[str] = []
    used = 0
    for message in messages[-_MAX_MESSAGES:]:
        line = f"[{message.role}] {message.id}: {message.content.strip()}"
        if used + len(line) > _MAX_DIALOGUE_CHARS:
            break
        lines.append(line)
        used += len(line)
    return "\n".join(lines)


def _validate_all(
    raw_items: Sequence[dict[str, Any]],
    *,
    settings: Settings,
    min_confidence: float,
    allowed_evidence: set[str],
) -> ExtractionOutcome:
    outcome = ExtractionOutcome()
    for raw in raw_items:
        result = validate_candidate(
            raw,
            min_confidence=min_confidence,
            key_max_chars=settings.memory.key_max_chars,
            value_max_chars=settings.memory.value_max_chars,
            allowed_evidence=allowed_evidence,
        )
        if result.candidate is None:
            outcome.skipped += 1
            continue
        outcome.candidates.append(result.candidate)
    return outcome


def _rule_outcome(
    messages: Sequence[MessageRow],
    *,
    settings: Settings,
    min_confidence: float,
    allowed_evidence: set[str],
) -> ExtractionOutcome:
    raw_items: list[dict[str, Any]] = []
    for message in messages:
        if message.role != "user":
            continue
        raw_items.extend(
            rule_candidates(message.content, message_id=message.id, limit=3)
        )
    outcome = _validate_all(
        raw_items,
        settings=settings,
        min_confidence=min_confidence,
        allowed_evidence=allowed_evidence,
    )
    outcome.source = "rule"
    return outcome


async def extract_candidates(
    messages: Sequence[MessageRow],
    *,
    client: DeepSeekClient,
    settings: Settings,
    min_confidence: float,
) -> ExtractionOutcome:
    """返回校验后的候选；模型失败自动降级为规则抽取。"""

    if not messages:
        return ExtractionOutcome(source="rule")

    allowed_evidence = {message.id for message in messages}
    if client.available:
        prompt = _dialogue(messages)
        try:
            completion = await client.complete_chat(
                [
                    {"role": "system", "content": _EXTRACT_PROMPT},
                    {"role": "user", "content": f"<dialogue>\n{prompt}\n</dialogue>"},
                ],
                max_tokens=settings.memory.extract_max_tokens,
                temperature=0.0,
                timeout_s=settings.memory.extract_timeout_s,
            )
            raw_items = parse_items(completion.text)
            outcome = _validate_all(
                raw_items,
                settings=settings,
                min_confidence=min_confidence,
                allowed_evidence=allowed_evidence,
            )
            outcome.source = "llm"
            return outcome
        except (LLMError, ValueError, json.JSONDecodeError) as exc:
            logger.warning(
                "memory_extract_fallback: %s",
                exc,
                extra={"event": "memory_extract_fallback"},
            )

    return _rule_outcome(
        messages,
        settings=settings,
        min_confidence=min_confidence,
        allowed_evidence=allowed_evidence,
    )
