"""对话式检索：歧义澄清与多轮查询合并（docs/04 §3.12）。

默认关闭；关闭时引擎不调用本模块，单轮链路与 M30 完全一致。
命中歧义时本轮不检索、不产生引用，直接把澄清问句作为回答流式输出；
下一轮用户补充后，依据历史中的固定模板识别「待澄清回答」，把上一轮原问题
与补充内容合并为有效查询再检索。同一问题最多追问 max_rounds 次，避免循环追问。
"""

from __future__ import annotations

import asyncio
import json
import logging
import re
from dataclasses import dataclass, field
from typing import Any, Sequence

from agenthub_ai.llm.deepseek import LLMError
from agenthub_ai.rag.graph import extract_entities
from agenthub_ai.settings import ClarifySettings, Settings

logger = logging.getLogger(__name__)

# 澄清问句固定模板前缀：下一轮据此识别「待澄清回答」并提取原问题
CLARIFY_MARKER = "请确认您想问的是"

# 指代词：命中且历史无法补全时视为歧义
_PRONOUNS = (
    "这个",
    "那个",
    "它",
    "该",
    "上述",
    "上面",
    "前面",
    "这些",
    "那些",
    "这块",
    "那方面",
)
_DEFAULT_OPTIONS = ("具体标准或额度", "办理流程与步骤", "适用范围与条件")
_QUOTED = re.compile(r"「([^」]{1,200})」")
_FULL_QUESTION = re.compile(r"[？?。]$")
_QUESTION_HINTS = ("吗", "如何", "怎么", "是否", "多少", "哪些", "什么", "为什么", "能否")

_LLM_PROMPT = """你是知识库检索的澄清助手。判断用户问题是否需要在检索前追问澄清。
只输出一个 JSON 对象，不要输出解释，格式：
{{"ambiguous":true,"question":"一句简短的追问","options":["澄清方向1","澄清方向2"]}}
规则：
1. 问题已足够明确时只输出 {{"ambiguous":false}}；
2. options 为 1~{max_options} 个澄清方向，每个不超过 12 字；
3. question 不超过 30 字，不要复述用户问题。
用户问题：{question}""".strip()


def _empty_usage() -> dict[str, int]:
    return {"inputTokens": 0, "outputTokens": 0, "cost": 0}


@dataclass(slots=True)
class ClarifyDecision:
    """单轮澄清判定结果；question 为最终用于检索的有效查询。"""

    needs_clarification: bool
    question: str
    reason: str = ""
    # none / rule / llm / merge
    method: str = "none"
    answer: str = ""
    options: list[str] = field(default_factory=list)
    rounds: int = 0
    usage: dict[str, int] = field(default_factory=_empty_usage)


def _norm(text: str | None) -> str:
    return (text or "").strip()


def _has_pronoun(text: str) -> bool:
    return any(word in text for word in _PRONOUNS)


def _user_history(history: Sequence[dict[str, str]], turns: int) -> list[dict[str, str]]:
    if turns <= 0:
        return []
    users = [
        item
        for item in history
        if str(item.get("role") or "") == "user" and _norm(str(item.get("content") or ""))
    ]
    return users[-turns:]


def is_clarify_text(text: str | None) -> bool:
    """判断文本是否为上一轮的澄清问句（固定模板前缀）。"""

    return CLARIFY_MARKER in (text or "")


def _quoted_question(text: str) -> str:
    match = _QUOTED.search(text)
    return _norm(match.group(1)) if match else ""


def extract_pending(
    history: Sequence[dict[str, str]],
    *,
    turns: int,
) -> tuple[str, int]:
    """识别未完成的澄清：返回（上一轮原问题，已追问轮次）。

    仅当历史尾部是「澄清问句 + 一条或多条用户回复」时视为待澄清；
    中间出现正常助手回答则视为澄清已结束。
    """

    if not history or turns <= 0:
        return "", 0
    tail = [
        {"role": str(item.get("role") or ""), "content": str(item.get("content") or "")}
        for item in history[-(turns * 2) :]
    ]
    index = len(tail) - 1
    while index >= 0 and tail[index]["role"] == "user":
        index -= 1
    if index < 0:
        return "", 0
    message = tail[index]
    if message["role"] != "assistant" or not is_clarify_text(message["content"]):
        return "", 0
    question = _quoted_question(message["content"])
    if not question:
        return "", 0
    rounds = sum(
        1
        for item in tail[: index + 1]
        if item["role"] == "assistant" and is_clarify_text(item["content"])
    )
    return question, max(1, rounds)


def merge_query(previous: str, reply: str) -> str:
    """把上一轮原问题与用户补充合并为有效查询，供检索与生成使用。"""

    prev = _norm(previous)
    cur = _norm(reply)
    if not prev:
        return cur
    if not cur:
        return prev
    if prev in cur:
        return cur
    if cur in prev:
        return prev
    # 补充内容本身已是完整问句时直接使用，避免拼接出冗余长句
    if len(cur) >= 8 and (_FULL_QUESTION.search(cur) or any(hint in cur for hint in _QUESTION_HINTS)):
        return cur
    return f"{prev} {cur}"


def build_clarify_answer(question: str, options: Sequence[str], *, hint: str = "") -> str:
    """按固定模板拼装澄清问句，保证下一轮可被 extract_pending 解析。"""

    lines = [f"{CLARIFY_MARKER}「{_norm(question)}」："]
    for index, option in enumerate(options, start=1):
        lines.append(f"{index}. {option}")
    if hint:
        lines.append(hint)
    lines.append("请补充一句更完整的问句，我再为您检索。")
    return "\n".join(lines)


def rule_reason(question: str, history: Sequence[dict[str, str]], cfg: ClarifySettings) -> str:
    """规则判定：过短且无实体、含指代且历史无法补全时视为歧义。"""

    text = _norm(question)
    if not text:
        return "empty"
    if _has_pronoun(text) and not _user_history(history, cfg.history_turns):
        return "pronoun_no_context"
    if len(text) < cfg.min_chars and not extract_entities(text, max_entities=3):
        return "too_short_no_entity"
    return ""


def _parse_llm(text: str, max_options: int) -> tuple[bool, list[str], str]:
    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        raise ValueError("未找到 JSON 对象")
    payload = json.loads(text[start : end + 1])
    if not isinstance(payload, dict) or not isinstance(payload.get("ambiguous"), bool):
        raise ValueError("缺少 ambiguous 字段")
    if not payload["ambiguous"]:
        return False, [], ""

    options: list[str] = []
    raw_options = payload.get("options")
    if isinstance(raw_options, list):
        for item in raw_options:
            value = _norm(str(item))[:20]
            if value and value not in options:
                options.append(value)
            if len(options) >= max_options:
                break
    hint = _norm(str(payload.get("question") or ""))[:60]
    return True, options, hint


async def _llm_judge(
    question: str,
    client: Any,
    cfg: ClarifySettings,
) -> tuple[bool, list[str], str, dict[str, int]] | None:
    """LLM 判定；超时、异常或非法输出返回 None，由调用方回退规则。"""

    messages = [
        {
            "role": "user",
            "content": _LLM_PROMPT.format(max_options=cfg.max_options, question=question),
        }
    ]
    try:
        async with asyncio.timeout(cfg.timeout_s):
            completion = await client.complete_chat(
                messages,
                max_tokens=cfg.max_tokens,
                temperature=0.0,
                timeout_s=cfg.timeout_s,
            )
        ambiguous, options, hint = _parse_llm(completion.text or "", cfg.max_options)
    except TimeoutError:
        logger.warning(
            "clarify_llm_timeout",
            extra={"event": "clarify_llm_timeout", "timeoutS": cfg.timeout_s},
        )
        return None
    except LLMError as exc:
        logger.warning(
            "clarify_llm_failed",
            extra={"event": "clarify_llm_failed", "code": exc.code, "retryable": exc.retryable},
        )
        return None
    except Exception:
        logger.warning(
            "clarify_llm_invalid",
            extra={"event": "clarify_llm_invalid"},
            exc_info=True,
        )
        return None

    usage = {
        "inputTokens": int(getattr(completion, "input_tokens", 0) or 0),
        "outputTokens": int(getattr(completion, "output_tokens", 0) or 0),
        "cost": 0,
    }
    return ambiguous, options, hint, usage


async def plan_clarification(
    question: str,
    history: Sequence[dict[str, str]] | None,
    settings: Settings,
    client: Any = None,
) -> ClarifyDecision:
    """判定本轮是否需要澄清，并返回合并后的有效查询。"""

    cfg = settings.clarify
    text = _norm(question)
    normalized = [
        {"role": str(item.get("role") or ""), "content": str(item.get("content") or "")}
        for item in (history or [])
    ]
    if not cfg.enabled:
        return ClarifyDecision(False, text, reason="disabled")
    if cfg.max_rounds <= 0:
        return ClarifyDecision(False, text, reason="rounds_disabled")

    pending, rounds = extract_pending(normalized, turns=cfg.history_turns)
    method = "rule"
    if pending:
        text = merge_query(pending, text)
        if rounds >= cfg.max_rounds:
            # 已达追问上限：不再追问，直接用合并后的查询检索
            logger.info(
                "clarify_answered",
                extra={"event": "clarify_answered", "rounds": rounds, "questionChars": len(text)},
            )
            return ClarifyDecision(False, text, reason="clarified", method="merge", rounds=rounds)

    ambiguous = False
    reason = ""
    options: list[str] = []
    hint = ""
    usage = _empty_usage()

    if cfg.llm_enabled and client is not None:
        judged = await _llm_judge(text, client, cfg)
        if judged is not None:
            ambiguous, options, hint, usage = judged
            method = "llm"
            reason = "llm_ambiguous" if ambiguous else "llm_clear"
    if method == "rule":
        reason = rule_reason(text, normalized, cfg)
        ambiguous = bool(reason)

    if not ambiguous:
        return ClarifyDecision(
            False,
            text,
            reason=reason or ("merged_clear" if pending else "clear"),
            method=method,
            rounds=rounds,
            usage=usage,
        )
    if rounds >= cfg.max_rounds:
        return ClarifyDecision(
            False, text, reason="max_rounds", method=method, rounds=rounds, usage=usage
        )

    if not options:
        options = list(_DEFAULT_OPTIONS[: cfg.max_options])
    answer = build_clarify_answer(text, options, hint=hint)
    logger.info(
        "clarify_required",
        extra={
            "event": "clarify_required",
            "reason": reason,
            "method": method,
            "rounds": rounds,
            "optionCount": len(options),
        },
    )
    return ClarifyDecision(
        True,
        text,
        reason=reason or "ambiguous",
        method=method,
        answer=answer,
        options=options,
        rounds=rounds,
        usage=usage,
    )
