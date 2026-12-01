"""DeepSeek OpenAI 兼容流式客户端（docs/04 §3.4 fast_llm、§3.9 并发隔离）。"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from dataclasses import dataclass, field
from typing import Any, AsyncIterator, Sequence

import httpx

from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

# 全局限流：与 docs/04 §3.9「模型调用 全局信号量 20」一致
_MODEL_SEMAPHORE = asyncio.Semaphore(20)


@dataclass(slots=True)
class StreamChunk:
    """单条流式增量；末尾 chunk 携带 finish_reason 与用量。"""

    delta: str = ""
    # 推理类模型在正式回答前输出的思考内容，不进入最终回答正文
    reasoning: str = ""
    finish_reason: str | None = None
    input_tokens: int | None = None
    output_tokens: int | None = None
    # 工具调用增量：{index, id?, function:{name?, arguments?}}
    tool_calls: list[dict[str, Any]] = field(default_factory=list)


@dataclass(slots=True)
class Completion:
    """非流式调用结果，供摘要、记忆抽取与 judge 使用。"""

    text: str
    input_tokens: int = 0
    output_tokens: int = 0
    model: str = ""


class LLMError(Exception):
    """模型调用失败，code 与 retryable 直接映射到 error 事件。"""

    def __init__(
        self,
        message: str,
        *,
        code: int = 20011,
        retryable: bool = True,
        status: int | None = None,
    ) -> None:
        self.message = message
        self.code = code
        self.retryable = retryable
        self.status = status
        super().__init__(message)


def parse_stream_line(line: str) -> StreamChunk | None:
    """解析一行 SSE，非 data 行或不含增量时返回 None。"""

    line = line.strip()
    if not line.startswith("data:"):
        return None
    raw = line[5:].strip()
    if not raw or raw == "[DONE]":
        return None
    try:
        payload: dict[str, Any] = json.loads(raw)
    except json.JSONDecodeError:
        logger.warning("llm_stream_bad_json", extra={"event": "llm_stream_bad_json"})
        return None

    delta = ""
    reasoning = ""
    finish_reason = None
    tool_calls: list[dict[str, Any]] = []
    choices = payload.get("choices") or []
    if choices:
        choice = choices[0] or {}
        delta_body = choice.get("delta") or {}
        delta = delta_body.get("content") or ""
        # 兼容 DeepSeek/通义等推理模型：reasoning_content 或 reasoning
        reasoning = delta_body.get("reasoning_content") or delta_body.get("reasoning") or ""
        if not isinstance(reasoning, str):
            reasoning = ""
        finish_reason = choice.get("finish_reason")
        raw_calls = delta_body.get("tool_calls") or []
        if isinstance(raw_calls, list):
            tool_calls = [item for item in raw_calls if isinstance(item, dict)]

    usage = payload.get("usage") or {}
    chunk = StreamChunk(
        delta=delta,
        reasoning=reasoning,
        finish_reason=finish_reason,
        input_tokens=usage.get("prompt_tokens"),
        output_tokens=usage.get("completion_tokens"),
        tool_calls=tool_calls,
    )
    if (
        not delta
        and not reasoning
        and finish_reason is None
        and chunk.input_tokens is None
        and chunk.output_tokens is None
        and not tool_calls
    ):
        return None
    return chunk


def _error_for_status(status: int, body: str) -> LLMError:
    logger.warning(
        "llm_http_error",
        extra={"event": "llm_http_error", "statusCode": status},
    )
    if status in (401, 403):
        return LLMError("模型鉴权失败，请检查 API Key", code=90001, retryable=False, status=status)
    if status == 429:
        return LLMError("模型服务限流，请稍后重试", code=90001, retryable=True, status=status)
    if status >= 500:
        return LLMError("模型服务暂时不可用", code=90001, retryable=True, status=status)
    snippet = body.strip()[:120]
    return LLMError(f"模型请求被拒绝{('：' + snippet) if snippet else ''}", status=status)


def _normalize_base_url(raw: str) -> str:
    """兼容管理员直接填写完整对话端点的情况，统一裁掉 /chat/completions 后缀。"""
    base = (raw or "").strip().rstrip("/")
    suffix = "/chat/completions"
    if base.endswith(suffix):
        base = base[: -len(suffix)].rstrip("/")
    return base


class DeepSeekClient:
    """流式对话客户端；未配置密钥时 `available` 为 False，由调用方降级。"""

    def __init__(
        self,
        settings: Settings,
        transport: httpx.AsyncBaseTransport | None = None,
        *,
        base_url: str | None = None,
        api_key: str | None = None,
        model: str | None = None,
    ) -> None:
        self._cfg = settings.llm
        self._default_model = (model or "").strip() or settings.default_model
        self._transport = transport
        # 请求级覆盖优先，缺省回退全局配置，保持既有行为不变
        self._base_url = _normalize_base_url((base_url or "").strip() or self._cfg.base_url)
        override_key = (api_key or "").strip()
        self._api_key = override_key or (self._cfg.api_key or os.getenv("DEEPSEEK_API_KEY", "")).strip()

    @property
    def available(self) -> bool:
        return bool(self._api_key)

    async def stream_chat(
        self,
        messages: Sequence[dict[str, Any]],
        *,
        model: str | None = None,
        max_tokens: int | None = None,
        temperature: float | None = None,
        supports_temperature: bool = True,
        tools: Sequence[dict[str, Any]] | None = None,
        tool_choice: str | None = None,
    ) -> AsyncIterator[StreamChunk]:
        if not self.available:
            raise LLMError("未配置 DEEPSEEK_API_KEY", code=90001, retryable=False)

        payload: dict[str, Any] = {
            "model": model or self._default_model,
            "messages": list(messages),
            "stream": True,
            "stream_options": {"include_usage": True},
            "max_tokens": self._cfg.max_tokens if max_tokens is None else max_tokens,
        }
        # 推理类模型不接受 temperature，按档位配置决定是否下发（docs/04 §3.10）
        if supports_temperature:
            payload["temperature"] = self._cfg.temperature if temperature is None else temperature
        if tools:
            payload["tools"] = list(tools)
            payload["tool_choice"] = tool_choice or "auto"
        url = f"{self._base_url.rstrip('/')}/chat/completions"

        attempt = 0
        while True:
            emitted = False
            try:
                async for chunk in self._stream_once(url, payload):
                    emitted = True
                    yield chunk
                return
            except LLMError as exc:
                if exc.retryable and not emitted and attempt < self._cfg.max_retries:
                    attempt += 1
                    logger.info(
                        "llm_retry",
                        extra={"event": "llm_retry", "retryAttempt": attempt, "statusCode": exc.status},
                    )
                    await asyncio.sleep(0.5 * attempt)
                    continue
                raise
            except (httpx.TimeoutException, httpx.TransportError) as exc:
                if not emitted and attempt < self._cfg.max_retries:
                    attempt += 1
                    logger.info(
                        "llm_retry",
                        extra={"event": "llm_retry", "retryAttempt": attempt},
                    )
                    await asyncio.sleep(0.5 * attempt)
                    continue
                raise LLMError("模型服务连接失败", code=90001, retryable=True) from exc

    async def complete_chat(
        self,
        messages: Sequence[dict[str, str]],
        *,
        model: str | None = None,
        max_tokens: int | None = None,
        temperature: float | None = None,
        timeout_s: float | None = None,
    ) -> Completion:
        """一次性返回完整文本；失败按配置重试，超时统一映射为 90001。"""

        if not self.available:
            raise LLMError("未配置 DEEPSEEK_API_KEY", code=90001, retryable=False)

        payload = {
            "model": model or self._default_model,
            "messages": list(messages),
            "stream": False,
            "temperature": 0.0 if temperature is None else temperature,
            "max_tokens": self._cfg.max_tokens if max_tokens is None else max_tokens,
        }
        url = f"{self._base_url.rstrip('/')}/chat/completions"
        timeout = httpx.Timeout(
            read=timeout_s or self._cfg.timeout_s,
            write=timeout_s or self._cfg.timeout_s,
            connect=self._cfg.connect_timeout_s,
            pool=self._cfg.connect_timeout_s,
        )

        attempt = 0
        while True:
            try:
                async with _MODEL_SEMAPHORE:
                    async with httpx.AsyncClient(timeout=timeout, transport=self._transport) as client:
                        response = await client.post(
                            url,
                            headers={
                                "Authorization": f"Bearer {self._api_key}",
                                "Content-Type": "application/json",
                            },
                            json=payload,
                        )
                if response.status_code >= 400:
                    raise _error_for_status(response.status_code, response.text)
                body = response.json()
                choice = (body.get("choices") or [{}])[0] or {}
                text = (choice.get("message") or {}).get("content") or ""
                usage = body.get("usage") or {}
                return Completion(
                    text=text,
                    input_tokens=int(usage.get("prompt_tokens") or 0),
                    output_tokens=int(usage.get("completion_tokens") or 0),
                    model=body.get("model") or payload["model"],
                )
            except LLMError as exc:
                if exc.retryable and attempt < self._cfg.max_retries:
                    attempt += 1
                    logger.info(
                        "llm_complete_retry",
                        extra={"event": "llm_retry", "retryAttempt": attempt, "statusCode": exc.status},
                    )
                    await asyncio.sleep(0.5 * attempt)
                    continue
                raise
            except (httpx.TimeoutException, httpx.TransportError) as exc:
                if attempt < self._cfg.max_retries:
                    attempt += 1
                    logger.info(
                        "llm_complete_retry",
                        extra={"event": "llm_retry", "retryAttempt": attempt},
                    )
                    await asyncio.sleep(0.5 * attempt)
                    continue
                raise LLMError("模型服务连接失败", code=90001, retryable=True) from exc

    async def _stream_once(self, url: str, payload: dict[str, Any]) -> AsyncIterator[StreamChunk]:
        timeout = httpx.Timeout(
            read=self._cfg.timeout_s,
            write=self._cfg.timeout_s,
            connect=self._cfg.connect_timeout_s,
            pool=self._cfg.connect_timeout_s,
        )
        started = time.perf_counter()
        delta_total = 0
        finish_reason: str | None = None
        input_tokens: int | None = None
        output_tokens: int | None = None

        logger.info(
            "llm_stream_start",
            extra={
                "event": "llm_stream_start",
                "model": payload["model"],
                "messageCount": len(payload["messages"]),
                "maxTokens": payload["max_tokens"],
                "apiKeyConfigured": True,
            },
        )

        async with _MODEL_SEMAPHORE:
            async with httpx.AsyncClient(timeout=timeout, transport=self._transport) as client:
                async with client.stream(
                    "POST",
                    url,
                    headers={
                        "Authorization": f"Bearer {self._api_key}",
                        "Content-Type": "application/json",
                        "Accept": "text/event-stream",
                    },
                    json=payload,
                ) as response:
                    if response.status_code >= 400:
                        body = (await response.aread()).decode("utf-8", "ignore")
                        raise _error_for_status(response.status_code, body)

                    async for line in response.aiter_lines():
                        chunk = parse_stream_line(line)
                        if chunk is None:
                            continue
                        if chunk.finish_reason:
                            finish_reason = chunk.finish_reason
                        if chunk.input_tokens is not None:
                            input_tokens = chunk.input_tokens
                        if chunk.output_tokens is not None:
                            output_tokens = chunk.output_tokens
                        if chunk.delta:
                            delta_total += len(chunk.delta)
                        yield chunk

        logger.info(
            "llm_stream_end",
            extra={
                "event": "llm_stream_end",
                "model": payload["model"],
                "finishReason": finish_reason,
                "inputTokens": input_tokens,
                "outputTokens": output_tokens,
                "deltaTotal": delta_total,
                "durationMs": int((time.perf_counter() - started) * 1000),
            },
        )
