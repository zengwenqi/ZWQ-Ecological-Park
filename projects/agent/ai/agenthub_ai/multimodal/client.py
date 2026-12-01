"""OpenAI 兼容多模态客户端：视觉理解、语音识别与语音合成（docs/04 §3.15）。

复用 `llm.base_url` 与 `llm.api_key`，只实现内部接口所需的最小能力：

- `describe_images()` → `POST /chat/completions`（多段 content，含 image_url）
- `transcribe()` → `POST /audio/transcriptions`（multipart）
- `synthesize()` → `POST /audio/speech`（返回音频字节）

所有异常统一映射为 `MultimodalError`，错误码 61001~61003 与 docs/05 §14 对齐。
"""

from __future__ import annotations

import logging
import time
from dataclasses import dataclass
from typing import Any, Sequence

import httpx

from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

CODE_DISABLED = 61001
CODE_INVALID = 61002
CODE_UPSTREAM = 61003


class MultimodalError(Exception):
    """多模态调用失败，由内部接口转换为统一错误响应。"""

    def __init__(self, code: int, message: str) -> None:
        self.code = code
        self.message = message
        super().__init__(message)


@dataclass(slots=True)
class VisionResult:
    text: str
    model: str
    input_tokens: int
    output_tokens: int
    duration_ms: int

    def to_dict(self) -> dict[str, Any]:
        return {
            "text": self.text,
            "model": self.model,
            "inputTokens": self.input_tokens,
            "outputTokens": self.output_tokens,
            "durationMs": self.duration_ms,
        }


@dataclass(slots=True)
class TranscriptionResult:
    text: str
    model: str
    duration_ms: int

    def to_dict(self) -> dict[str, Any]:
        return {"text": self.text, "model": self.model, "durationMs": self.duration_ms}


@dataclass(slots=True)
class SpeechResult:
    audio: bytes
    mime_type: str
    audio_format: str
    duration_ms: int

    def to_dict(self) -> dict[str, Any]:
        import base64

        return {
            "audioBase64": base64.b64encode(self.audio).decode("ascii"),
            "mimeType": self.mime_type,
            "format": self.audio_format,
            "bytes": len(self.audio),
            "durationMs": self.duration_ms,
        }


_MIME_BY_FORMAT = {
    "mp3": "audio/mpeg",
    "opus": "audio/ogg",
    "aac": "audio/aac",
    "flac": "audio/flac",
    "wav": "audio/wav",
    "pcm": "audio/wave",
}


class MultimodalClient:
    """无状态客户端；transport 仅用于测试注入。"""

    def __init__(self, settings: Settings, transport: httpx.AsyncBaseTransport | None = None) -> None:
        self._settings = settings
        self._cfg = settings.multimodal
        self._llm = settings.llm
        self._transport = transport

    # ------------------------------------------------------------------ 视觉

    async def describe_images(
        self,
        images: Sequence[str],
        question: str,
        *,
        model: str | None = None,
    ) -> VisionResult:
        if not self._cfg.enabled or not self._cfg.vision_enabled:
            raise MultimodalError(CODE_DISABLED, "图片理解能力未开启")
        if not images:
            raise MultimodalError(CODE_INVALID, "至少需要提供一张图片")
        if len(images) > self._cfg.vision_max_images:
            raise MultimodalError(CODE_INVALID, f"图片数量不能超过 {self._cfg.vision_max_images} 张")

        parts: list[dict[str, Any]] = [
            {"type": "text", "text": (question or "").strip() or self._cfg.vision_prompt}
        ]
        parts.extend({"type": "image_url", "image_url": {"url": url}} for url in images)
        payload = {
            "model": model or self._cfg.vision_model or self._settings.default_model,
            "messages": [{"role": "user", "content": parts}],
            "stream": False,
            "max_tokens": self._cfg.vision_max_tokens,
        }
        started = time.perf_counter()
        body = await self._post_json(
            "/chat/completions",
            payload,
            timeout_s=self._cfg.vision_timeout_s,
        )
        choice = (body.get("choices") or [{}])[0] or {}
        text = (choice.get("message") or {}).get("content") or ""
        usage = body.get("usage") or {}
        result = VisionResult(
            text=text,
            model=str(body.get("model") or payload["model"]),
            input_tokens=int(usage.get("prompt_tokens") or 0),
            output_tokens=int(usage.get("completion_tokens") or 0),
            duration_ms=int((time.perf_counter() - started) * 1000),
        )
        logger.info(
            "multimodal_vision_end",
            extra={
                "event": "multimodal_vision",
                "model": result.model,
                "imageCount": len(images),
                "textLength": len(text),
                "durationMs": result.duration_ms,
            },
        )
        return result

    # ------------------------------------------------------------------ 语音识别

    async def transcribe(
        self,
        audio: bytes,
        *,
        filename: str = "audio.wav",
        language: str = "",
    ) -> TranscriptionResult:
        if not self._cfg.enabled or not self._cfg.asr_enabled:
            raise MultimodalError(CODE_DISABLED, "语音识别能力未开启")
        if not audio:
            raise MultimodalError(CODE_INVALID, "音频内容为空")
        if len(audio) > self._cfg.asr_max_bytes:
            raise MultimodalError(CODE_INVALID, f"音频大小不能超过 {self._cfg.asr_max_bytes} 字节")

        data = {"model": self._cfg.asr_model, "response_format": "json"}
        if language:
            data["language"] = language
        started = time.perf_counter()
        body = await self._post_multipart(
            "/audio/transcriptions",
            data=data,
            files={"file": (filename or "audio.wav", audio, "application/octet-stream")},
            timeout_s=self._cfg.asr_timeout_s,
        )
        text = str(body.get("text") or "")
        result = TranscriptionResult(
            text=text,
            model=self._cfg.asr_model,
            duration_ms=int((time.perf_counter() - started) * 1000),
        )
        logger.info(
            "multimodal_asr_end",
            extra={
                "event": "multimodal_asr",
                "model": result.model,
                "audioBytes": len(audio),
                "textLength": len(text),
                "durationMs": result.duration_ms,
            },
        )
        return result

    # ------------------------------------------------------------------ 语音合成

    async def synthesize(
        self,
        text: str,
        *,
        voice: str | None = None,
        audio_format: str | None = None,
    ) -> SpeechResult:
        if not self._cfg.enabled or not self._cfg.tts_enabled:
            raise MultimodalError(CODE_DISABLED, "语音合成能力未开启")
        content = (text or "").strip()
        if not content:
            raise MultimodalError(CODE_INVALID, "合成文本不能为空")
        if len(content) > self._cfg.tts_max_chars:
            raise MultimodalError(CODE_INVALID, f"合成文本不能超过 {self._cfg.tts_max_chars} 字")
        fmt = (audio_format or self._cfg.tts_format).lower()
        if fmt not in _MIME_BY_FORMAT:
            raise MultimodalError(CODE_INVALID, f"不支持的音频格式: {fmt}")

        payload = {
            "model": self._cfg.tts_model,
            "input": content,
            "voice": voice or self._cfg.tts_voice,
            "response_format": fmt,
        }
        started = time.perf_counter()
        audio = await self._post_bytes(
            "/audio/speech",
            payload,
            timeout_s=self._cfg.tts_timeout_s,
        )
        result = SpeechResult(
            audio=audio,
            mime_type=_MIME_BY_FORMAT[fmt],
            audio_format=fmt,
            duration_ms=int((time.perf_counter() - started) * 1000),
        )
        logger.info(
            "multimodal_tts_end",
            extra={
                "event": "multimodal_tts",
                "model": self._cfg.tts_model,
                "format": fmt,
                "textLength": len(content),
                "audioBytes": len(audio),
                "durationMs": result.duration_ms,
            },
        )
        return result

    # ------------------------------------------------------------------ 内部请求

    def _url(self, path: str) -> str:
        return f"{self._llm.base_url.rstrip('/')}{path}"

    def _headers(self) -> dict[str, str]:
        api_key = (self._llm.api_key or "").strip()
        return {"Authorization": f"Bearer {api_key}"} if api_key else {}

    def _timeout(self, timeout_s: float) -> httpx.Timeout:
        return httpx.Timeout(
            read=timeout_s,
            write=timeout_s,
            connect=self._llm.connect_timeout_s,
            pool=self._llm.connect_timeout_s,
        )

    async def _post_json(
        self,
        path: str,
        payload: dict[str, Any],
        *,
        timeout_s: float,
    ) -> dict[str, Any]:
        try:
            async with httpx.AsyncClient(timeout=self._timeout(timeout_s), transport=self._transport) as client:
                response = await client.post(self._url(path), headers=self._headers(), json=payload)
        except (httpx.TimeoutException, httpx.TransportError) as exc:
            raise MultimodalError(CODE_UPSTREAM, "多模态上游连接失败") from exc
        return self._parse_json(response)

    async def _post_multipart(
        self,
        path: str,
        *,
        data: dict[str, str],
        files: dict[str, tuple[str, bytes, str]],
        timeout_s: float,
    ) -> dict[str, Any]:
        try:
            async with httpx.AsyncClient(timeout=self._timeout(timeout_s), transport=self._transport) as client:
                response = await client.post(
                    self._url(path),
                    headers=self._headers(),
                    data=data,
                    files=files,
                )
        except (httpx.TimeoutException, httpx.TransportError) as exc:
            raise MultimodalError(CODE_UPSTREAM, "多模态上游连接失败") from exc
        return self._parse_json(response)

    async def _post_bytes(
        self,
        path: str,
        payload: dict[str, Any],
        *,
        timeout_s: float,
    ) -> bytes:
        try:
            async with httpx.AsyncClient(timeout=self._timeout(timeout_s), transport=self._transport) as client:
                response = await client.post(self._url(path), headers=self._headers(), json=payload)
        except (httpx.TimeoutException, httpx.TransportError) as exc:
            raise MultimodalError(CODE_UPSTREAM, "多模态上游连接失败") from exc
        if response.status_code >= 400:
            self._log_status(response.status_code)
            raise MultimodalError(CODE_UPSTREAM, f"多模态上游返回 {response.status_code}")
        if not response.content:
            raise MultimodalError(CODE_UPSTREAM, "多模态上游返回空音频")
        return response.content

    def _parse_json(self, response: httpx.Response) -> dict[str, Any]:
        if response.status_code >= 400:
            self._log_status(response.status_code)
            raise MultimodalError(CODE_UPSTREAM, f"多模态上游返回 {response.status_code}")
        try:
            body = response.json()
        except ValueError as exc:
            raise MultimodalError(CODE_UPSTREAM, "多模态上游返回非 JSON 响应") from exc
        if not isinstance(body, dict):
            raise MultimodalError(CODE_UPSTREAM, "多模态上游响应格式非法")
        return body

    @staticmethod
    def _log_status(status: int) -> None:
        logger.warning(
            "multimodal_upstream_error",
            extra={"event": "multimodal_upstream_error", "statusCode": status},
        )
