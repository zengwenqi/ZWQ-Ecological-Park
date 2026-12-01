"""评测 judge：忠实度、答案相关性、上下文精度（docs/04 §10.5、§10.6）。

judge 与生成共用 DeepSeek 客户端，temperature=0、max_tokens=600；
解析失败重试一次，仍失败抛出 JudgeError，由运行器标记 judge_failed。
成功结果写入进程内 + Redis 二级缓存（前缀 `agenthub:judge:`）。
"""

from __future__ import annotations

import hashlib
import json
import logging
import time
from dataclasses import dataclass
from typing import Any, Sequence

from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

JUDGE_TTL_S = 604800
_CACHE_PREFIX = "agenthub:judge:"
_CACHE_MAX_ENTRIES = 2000

FAITHFULNESS_PROMPT = """判断回答中的每个原子陈述是否被给定上下文支持。

规则：
1. 把回答拆成独立可验证的陈述，不合并，不推测。
2. 每条陈述判定 supported / unsupported / not_applicable。
3. 上下文没有明确信息时判 unsupported，不依赖常识补全。
4. 数字、日期、专有名词必须完全一致才算支持。

<context>{{context}}</context>
<answer>{{answer}}</answer>

只输出 JSON：
{"claims":[{"text":"...","label":"supported"}],"supported":0,"total":0}"""

RELEVANCY_PROMPT = """按 1 到 5 分评价回答与问题的相关性。

5：直接、完整回答，无冗余
4：回答了主要问题，缺少少量细节
3：部分回答，或包含明显无关内容
2：仅沾边，未解决问题
1：答非所问或空回答

问题：{{question}}
回答：{{answer}}

只输出 JSON：{"score":4,"reason":"不超过30字"}"""

CONTEXT_PRECISION_PROMPT = """判断每条上下文是否与问题相关且有助于回答。

问题：{{question}}
上下文：
{{chunks}}

只输出 JSON：{"labels":[true,false]}"""

_SYSTEM_PROMPT = "你是严格的中文评测员，只输出合法 JSON，不要输出解释或 Markdown。"

_TEMPLATE_HASH = hashlib.sha256(
    (FAITHFULNESS_PROMPT + RELEVANCY_PROMPT + CONTEXT_PRECISION_PROMPT).encode("utf-8")
).hexdigest()[:16]


class JudgeError(Exception):
    """judge 调用或解析失败。"""


@dataclass(slots=True, frozen=True)
class JudgeOutcome:
    faithfulness: float | None
    relevancy: float | None
    context_precision: float | None


def _load_json(text: str) -> dict[str, Any]:
    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        raise ValueError("响应中没有 JSON 对象")
    payload = json.loads(text[start : end + 1])
    if not isinstance(payload, dict):
        raise ValueError("响应不是 JSON 对象")
    return payload


class JudgeCache:
    """进程内 LRU + 可选 Redis；任何缓存故障都不影响 judge 主流程。"""

    def __init__(
        self,
        ttl_s: float = JUDGE_TTL_S,
        max_entries: int = _CACHE_MAX_ENTRIES,
        redis_client: Any | None = None,
        clock=time.monotonic,
    ) -> None:
        self._ttl_s = ttl_s
        self._max_entries = max_entries
        self._redis = redis_client
        self._clock = clock
        self._entries: dict[str, tuple[float, dict[str, Any]]] = {}
        self._redis_disabled_until = 0.0

    def _prune(self) -> None:
        now = self._clock()
        expired = [key for key, (expires_at, _) in self._entries.items() if expires_at <= now]
        for key in expired:
            self._entries.pop(key, None)

    async def get(self, key: str) -> dict[str, Any] | None:
        self._prune()
        entry = self._entries.get(key)
        if entry is not None:
            return entry[1]
        if self._redis is None or self._clock() < self._redis_disabled_until:
            return None
        try:
            raw = await self._redis.get(key)
        except Exception as exc:  # noqa: BLE001 - 缓存故障降级
            self._degrade(exc)
            return None
        if not raw:
            return None
        try:
            payload = json.loads(raw)
        except (TypeError, ValueError):
            return None
        if isinstance(payload, dict):
            self._entries[key] = (self._clock() + self._ttl_s, payload)
            return payload
        return None

    async def set(self, key: str, value: dict[str, Any]) -> None:
        self._prune()
        if len(self._entries) >= self._max_entries:
            self._entries.pop(next(iter(self._entries)), None)
        self._entries[key] = (self._clock() + self._ttl_s, value)
        if self._redis is None or self._clock() < self._redis_disabled_until:
            return
        try:
            await self._redis.set(key, json.dumps(value, ensure_ascii=False), ex=int(self._ttl_s))
        except Exception as exc:  # noqa: BLE001
            self._degrade(exc)

    def _degrade(self, exc: Exception) -> None:
        # 失败后 30s 内不再访问 Redis，避免每个用例都等超时
        self._redis_disabled_until = self._clock() + 30
        logger.warning(
            "judge_cache_redis_failed: %s",
            exc,
            extra={"event": "judge_cache_redis_failed"},
        )


_judge_cache: JudgeCache | None = None


def _create_redis_client() -> Any | None:
    from agenthub_ai.settings import get_settings

    cfg = get_settings()
    if not cfg.redis.enabled:
        return None
    import redis.asyncio as redis_async

    return redis_async.Redis(
        host=cfg.redis.host,
        port=cfg.redis.port,
        db=cfg.redis.db,
        password=cfg.redis.password or None,
        socket_connect_timeout=cfg.redis.timeout_s,
        socket_timeout=cfg.redis.timeout_s,
        decode_responses=True,
    )


def get_judge_cache() -> JudgeCache:
    global _judge_cache
    if _judge_cache is None:
        from agenthub_ai.settings import get_settings

        _judge_cache = JudgeCache(
            ttl_s=get_settings().eval.judge_cache_ttl_s,
            redis_client=_create_redis_client(),
        )
    return _judge_cache


def reset_judge_cache() -> None:
    """测试或配置热更新时重建缓存。"""

    global _judge_cache
    _judge_cache = None


def build_cache_key(
    kind: str,
    question: str,
    answer: str,
    context: str,
    judge_model: str,
) -> str:
    raw = "\u0001".join([kind, question, answer, context, _TEMPLATE_HASH, judge_model])
    return _CACHE_PREFIX + hashlib.sha256(raw.encode("utf-8")).hexdigest()


async def _ask_json(
    prompt: str,
    *,
    client: DeepSeekClient,
    model: str,
    settings: Settings,
) -> dict[str, Any]:
    messages = [
        {"role": "system", "content": _SYSTEM_PROMPT},
        {"role": "user", "content": prompt},
    ]
    last_error: Exception | None = None
    for attempt in range(2):
        try:
            completion = await client.complete_chat(
                messages,
                model=model,
                max_tokens=settings.eval.judge_max_tokens,
                temperature=0.0,
                timeout_s=settings.eval.judge_timeout_s,
            )
            return _load_json(completion.text)
        except (LLMError, ValueError, json.JSONDecodeError) as exc:
            last_error = exc
            logger.warning(
                "eval_judge_parse_retry",
                extra={"event": "eval_judge_parse_retry", "retryAttempt": attempt + 1},
            )
            messages = messages + [
                {"role": "user", "content": "上次输出不是合法 JSON，请只输出一个 JSON 对象。"}
            ]
    raise JudgeError(str(last_error or "judge 输出解析失败"))


async def judge_faithfulness(
    question: str,
    answer: str,
    context: str,
    *,
    client: DeepSeekClient,
    model: str,
    settings: Settings,
    cache: JudgeCache,
) -> float | None:
    key = build_cache_key("faithfulness", question, answer, context, model)
    cached = await cache.get(key)
    if cached is not None:
        logger.info("eval_judge_cache_hit", extra={"event": "eval_judge_cache_hit"})
        return _float_or_none(cached.get("value"))

    prompt = FAITHFULNESS_PROMPT.replace("{{context}}", context).replace("{{answer}}", answer)
    payload = await _ask_json(prompt, client=client, model=model, settings=settings)
    total = int(payload.get("total") or 0)
    if total <= 0:
        value = 1.0
    else:
        supported = int(payload.get("supported") or 0)
        value = min(1.0, max(0.0, supported / total))
    await cache.set(key, {"value": value})
    return round(value, 4)


async def judge_relevancy(
    question: str,
    answer: str,
    *,
    client: DeepSeekClient,
    model: str,
    settings: Settings,
    cache: JudgeCache,
) -> float | None:
    key = build_cache_key("relevancy", question, answer, "", model)
    cached = await cache.get(key)
    if cached is not None:
        logger.info("eval_judge_cache_hit", extra={"event": "eval_judge_cache_hit"})
        return _float_or_none(cached.get("value"))

    prompt = RELEVANCY_PROMPT.replace("{{question}}", question).replace("{{answer}}", answer)
    payload = await _ask_json(prompt, client=client, model=model, settings=settings)
    try:
        score = int(payload.get("score"))
    except (TypeError, ValueError) as exc:
        raise JudgeError("相关性评分缺失") from exc
    value = min(1.0, max(0.0, (score - 1) / 4))
    await cache.set(key, {"value": value})
    return round(value, 4)


async def judge_context_precision(
    question: str,
    chunks: Sequence[str],
    *,
    client: DeepSeekClient,
    model: str,
    settings: Settings,
    cache: JudgeCache,
) -> float | None:
    if not chunks:
        return 0.0
    context = "\n".join(f"[{index}] {text}" for index, text in enumerate(chunks, start=1))
    key = build_cache_key("context_precision", question, "", context, model)
    cached = await cache.get(key)
    if cached is not None:
        logger.info("eval_judge_cache_hit", extra={"event": "eval_judge_cache_hit"})
        return _float_or_none(cached.get("value"))

    prompt = CONTEXT_PRECISION_PROMPT.replace("{{question}}", question).replace("{{chunks}}", context)
    payload = await _ask_json(prompt, client=client, model=model, settings=settings)
    labels = payload.get("labels")
    if not isinstance(labels, list) or not labels:
        raise JudgeError("上下文精度标签缺失")
    relevant = sum(1 for item in labels if item is True)
    value = relevant / len(labels)
    await cache.set(key, {"value": round(value, 4)})
    return round(value, 4)


async def judge_case(
    question: str,
    answer: str,
    context: str,
    chunks: Sequence[str],
    *,
    client: DeepSeekClient,
    model: str,
    settings: Settings,
    cache: JudgeCache,
) -> JudgeOutcome:
    """串联三项 judge；任一失败向上抛出，由运行器标记 judge_failed。"""

    if not context:
        # 无上下文时不需要调用模型：回答明确说明未找到即视为忠实
        lowered = answer or ""
        not_found = ("未找到", "没有找到", "无相关", "无法回答", "不包含")
        faithfulness = 1.0 if any(token in lowered for token in not_found) else 0.0
        relevancy = await judge_relevancy(
            question,
            answer,
            client=client,
            model=model,
            settings=settings,
            cache=cache,
        )
        return JudgeOutcome(faithfulness=faithfulness, relevancy=relevancy, context_precision=0.0)

    faithfulness = await judge_faithfulness(
        question,
        answer,
        context,
        client=client,
        model=model,
        settings=settings,
        cache=cache,
    )
    relevancy = await judge_relevancy(
        question,
        answer,
        client=client,
        model=model,
        settings=settings,
        cache=cache,
    )
    context_precision = await judge_context_precision(
        question,
        chunks,
        client=client,
        model=model,
        settings=settings,
        cache=cache,
    )
    return JudgeOutcome(
        faithfulness=faithfulness,
        relevancy=relevancy,
        context_precision=context_precision,
    )


def _float_or_none(value: Any) -> float | None:
    if value is None:
        return None
    try:
        return round(float(value), 4)
    except (TypeError, ValueError):
        return None


__all__ = [
    "JudgeCache",
    "JudgeError",
    "JudgeOutcome",
    "build_cache_key",
    "get_judge_cache",
    "judge_case",
    "judge_context_precision",
    "judge_faithfulness",
    "judge_relevancy",
    "reset_judge_cache",
]
