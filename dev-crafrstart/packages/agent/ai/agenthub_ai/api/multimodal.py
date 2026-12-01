"""多模态内部接口：图片理解、语音识别与语音合成（docs/05 §13.2、docs/04 §3.15）。

均为 Python 智能面内部能力，仅供 Java 控制面或后续前端接入调用；默认关闭，
`multimodal.enabled=false` 时统一返回 61001。
"""

from __future__ import annotations

import base64
import binascii
import logging
from typing import Any

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.infra.errors import ApiError, build_envelope
from agenthub_ai.multimodal.client import MultimodalClient, MultimodalError
from agenthub_ai.settings import get_settings

router = APIRouter(
    prefix="/internal/v1",
    tags=["internal"],
    dependencies=[Depends(require_internal_token)],
)
logger = logging.getLogger(__name__)

_client: MultimodalClient | None = None


def get_multimodal_client() -> MultimodalClient:
    """复用同一客户端，避免每次请求重建连接池配置。"""

    global _client
    if _client is None:
        _client = MultimodalClient(get_settings())
    return _client


def reset_multimodal_client() -> None:
    global _client
    _client = None


class VisionRequest(BaseModel):
    traceId: str | None = None
    # 支持 https URL 与 data:image/...;base64,... 两种形式
    images: list[str] = Field(min_length=1)
    question: str = ""
    model: str | None = None


class TranscribeRequest(BaseModel):
    traceId: str | None = None
    audioBase64: str = Field(min_length=1)
    filename: str | None = None
    language: str | None = None


class SpeechRequest(BaseModel):
    traceId: str | None = None
    text: str = Field(min_length=1)
    voice: str | None = None
    format: str | None = None


@router.post("/multimodal/vision")
async def vision(payload: VisionRequest) -> dict[str, Any]:
    cfg = get_settings().multimodal
    if not cfg.enabled or not cfg.vision_enabled:
        raise ApiError(61001, "图片理解能力未开启")
    if len(payload.images) > cfg.vision_max_images:
        raise ApiError(61002, f"图片数量不能超过 {cfg.vision_max_images} 张")
    for item in payload.images:
        if not _is_image_source(item):
            raise ApiError(61002, "图片地址必须是 http(s) URL 或 data:image Base64")

    try:
        result = await get_multimodal_client().describe_images(
            payload.images,
            payload.question,
            model=payload.model,
        )
    except MultimodalError as exc:
        _log_failure("vision", exc)
        raise ApiError(exc.code, exc.message) from exc
    return build_envelope(data=result.to_dict())


@router.post("/audio/transcribe")
async def transcribe(payload: TranscribeRequest) -> dict[str, Any]:
    cfg = get_settings().multimodal
    if not cfg.enabled or not cfg.asr_enabled:
        raise ApiError(61001, "语音识别能力未开启")
    audio = _decode_base64(payload.audioBase64)
    if len(audio) > cfg.asr_max_bytes:
        raise ApiError(61002, f"音频大小不能超过 {cfg.asr_max_bytes} 字节")

    try:
        result = await get_multimodal_client().transcribe(
            audio,
            filename=payload.filename or "audio.wav",
            language=(payload.language or "").strip(),
        )
    except MultimodalError as exc:
        _log_failure("asr", exc)
        raise ApiError(exc.code, exc.message) from exc
    return build_envelope(data=result.to_dict())


@router.post("/audio/speech")
async def speech(payload: SpeechRequest) -> dict[str, Any]:
    cfg = get_settings().multimodal
    if not cfg.enabled or not cfg.tts_enabled:
        raise ApiError(61001, "语音合成能力未开启")
    text = (payload.text or "").strip()
    if not text:
        raise ApiError(61002, "合成文本不能为空")
    if len(text) > cfg.tts_max_chars:
        raise ApiError(61002, f"合成文本不能超过 {cfg.tts_max_chars} 字")

    try:
        result = await get_multimodal_client().synthesize(
            text,
            voice=payload.voice,
            audio_format=payload.format,
        )
    except MultimodalError as exc:
        _log_failure("tts", exc)
        raise ApiError(exc.code, exc.message) from exc
    return build_envelope(data=result.to_dict())


def _is_image_source(value: str) -> bool:
    item = (value or "").strip().lower()
    return item.startswith(("http://", "https://", "data:image/"))


def _decode_base64(value: str) -> bytes:
    raw = (value or "").strip()
    # 兼容 data URL 形式：data:audio/wav;base64,xxxx
    if raw.startswith("data:") and "," in raw:
        raw = raw.split(",", 1)[1]
    try:
        audio = base64.b64decode(raw, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise ApiError(61002, "音频内容不是合法的 Base64") from exc
    if not audio:
        raise ApiError(61002, "音频内容为空")
    return audio


def _log_failure(channel: str, exc: MultimodalError) -> None:
    logger.warning(
        "multimodal_failed",
        extra={"event": "multimodal_failed", "channel": channel, "code": exc.code},
    )
