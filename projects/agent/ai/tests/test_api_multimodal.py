"""多模态客户端与内部接口：视觉 / 语音识别 / 语音合成（docs/04 §3.15）。"""

from __future__ import annotations

import base64
import json

import httpx
import pytest

from agenthub_ai.multimodal.client import (
    CODE_DISABLED,
    CODE_INVALID,
    CODE_UPSTREAM,
    MultimodalClient,
    MultimodalError,
)
from agenthub_ai.settings import get_settings

VISION_URL = "/internal/v1/multimodal/vision"
ASR_URL = "/internal/v1/audio/transcribe"
TTS_URL = "/internal/v1/audio/speech"


def _settings(*, enabled: bool = True):
    settings = get_settings().model_copy(deep=True)
    settings.multimodal.enabled = enabled
    settings.llm.base_url = "https://upstream.test"
    settings.llm.api_key = "test-key"
    return settings


def _client(handler, *, enabled: bool = True) -> MultimodalClient:
    return MultimodalClient(_settings(enabled=enabled), transport=httpx.MockTransport(handler))


def _enable_api(monkeypatch, *, enabled: bool = True):
    settings = _settings(enabled=enabled)
    monkeypatch.setattr("agenthub_ai.api.multimodal.get_settings", lambda: settings)
    return settings


# ------------------------------------------------------------------ 客户端


@pytest.mark.asyncio
async def test_describe_images_posts_multimodal_content():
    captured: dict = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["path"] = request.url.path
        captured["body"] = json.loads(request.content)
        return httpx.Response(
            200,
            json={
                "model": "vision-model",
                "choices": [{"message": {"content": "图片是一张报销单"}}],
                "usage": {"prompt_tokens": 12, "completion_tokens": 6},
            },
        )

    result = await _client(handler).describe_images(
        ["https://img.test/a.png", "data:image/png;base64,AAAA"],
        "这是什么",
    )

    assert captured["path"] == "/chat/completions"
    parts = captured["body"]["messages"][0]["content"]
    assert parts[0] == {"type": "text", "text": "这是什么"}
    assert parts[1]["type"] == "image_url"
    assert len([item for item in parts if item["type"] == "image_url"]) == 2
    assert result.text == "图片是一张报销单"
    assert result.input_tokens == 12
    assert result.output_tokens == 6
    assert result.model == "vision-model"


@pytest.mark.asyncio
async def test_describe_images_rejects_too_many_images():
    settings = _settings()
    client = MultimodalClient(settings, transport=httpx.MockTransport(lambda _: httpx.Response(200)))

    with pytest.raises(MultimodalError) as exc:
        await client.describe_images(["https://a"] * (settings.multimodal.vision_max_images + 1), "q")

    assert exc.value.code == CODE_INVALID


@pytest.mark.asyncio
async def test_transcribe_uses_multipart_and_returns_text():
    captured: dict = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["path"] = request.url.path
        captured["content_type"] = request.headers.get("content-type", "")
        captured["body"] = request.content
        return httpx.Response(200, json={"text": "你好，请帮我报销"})

    result = await _client(handler).transcribe(b"RIFF0000", filename="a.wav", language="zh")

    assert captured["path"] == "/audio/transcriptions"
    assert captured["content_type"].startswith("multipart/form-data")
    assert b"whisper-1" in captured["body"]
    assert b"RIFF0000" in captured["body"]
    assert result.text == "你好，请帮我报销"


@pytest.mark.asyncio
async def test_synthesize_returns_audio_bytes():
    def handler(request: httpx.Request) -> httpx.Response:
        assert request.url.path == "/audio/speech"
        body = json.loads(request.content)
        assert body["input"] == "你好"
        assert body["response_format"] == "mp3"
        return httpx.Response(200, content=b"ID3-bytes", headers={"content-type": "audio/mpeg"})

    result = await _client(handler).synthesize("你好")

    payload = result.to_dict()
    assert payload["audioBase64"] == base64.b64encode(b"ID3-bytes").decode("ascii")
    assert payload["mimeType"] == "audio/mpeg"
    assert payload["bytes"] == 9


@pytest.mark.asyncio
async def test_synthesize_rejects_unsupported_format():
    client = _client(lambda _: httpx.Response(200, content=b"x"))

    with pytest.raises(MultimodalError) as exc:
        await client.synthesize("你好", audio_format="midi")

    assert exc.value.code == CODE_INVALID


@pytest.mark.asyncio
async def test_client_disabled_short_circuits():
    client = _client(lambda _: httpx.Response(200), enabled=False)

    with pytest.raises(MultimodalError) as exc:
        await client.describe_images(["https://a"], "q")

    assert exc.value.code == CODE_DISABLED


@pytest.mark.asyncio
async def test_upstream_error_maps_to_61003():
    client = _client(lambda _: httpx.Response(500, json={"error": "boom"}))

    with pytest.raises(MultimodalError) as exc:
        await client.transcribe(b"RIFF0000")

    assert exc.value.code == CODE_UPSTREAM


# ------------------------------------------------------------------ 内部接口


def test_vision_disabled_by_default(client, auth_headers):
    response = client.post(
        VISION_URL,
        json={"images": ["https://img.test/a.png"], "question": "这是什么"},
        headers=auth_headers,
    )

    assert response.json()["code"] == 61001


def test_asr_disabled_by_default(client, auth_headers):
    response = client.post(ASR_URL, json={"audioBase64": "UklGRg=="}, headers=auth_headers)

    assert response.json()["code"] == 61001


def test_tts_disabled_by_default(client, auth_headers):
    response = client.post(TTS_URL, json={"text": "你好"}, headers=auth_headers)

    assert response.json()["code"] == 61001


def test_vision_rejects_invalid_image_source(client, auth_headers, monkeypatch):
    _enable_api(monkeypatch)

    response = client.post(
        VISION_URL,
        json={"images": ["file:///etc/passwd"], "question": "这是什么"},
        headers=auth_headers,
    )

    assert response.json()["code"] == 61002


def test_asr_rejects_invalid_base64(client, auth_headers, monkeypatch):
    _enable_api(monkeypatch)

    response = client.post(ASR_URL, json={"audioBase64": "not-base64!!"}, headers=auth_headers)

    assert response.json()["code"] == 61002


def test_tts_rejects_too_long_text(client, auth_headers, monkeypatch):
    settings = _enable_api(monkeypatch)

    response = client.post(
        TTS_URL,
        json={"text": "长" * (settings.multimodal.tts_max_chars + 1)},
        headers=auth_headers,
    )

    assert response.json()["code"] == 61002


def test_vision_returns_envelope(client, auth_headers, monkeypatch):
    _enable_api(monkeypatch)

    class FakeClient:
        async def describe_images(self, images, question, *, model=None):
            from agenthub_ai.multimodal.client import VisionResult

            return VisionResult(
                text="一张报销单",
                model="vision-model",
                input_tokens=10,
                output_tokens=4,
                duration_ms=12,
            )

    monkeypatch.setattr("agenthub_ai.api.multimodal.get_multimodal_client", lambda: FakeClient())

    response = client.post(
        VISION_URL,
        json={"images": ["https://img.test/a.png"], "question": "这是什么"},
        headers=auth_headers,
    )

    body = response.json()
    assert body["code"] == 0
    assert body["data"]["text"] == "一张报销单"
    assert body["data"]["model"] == "vision-model"


def test_asr_returns_envelope_with_data_url(client, auth_headers, monkeypatch):
    _enable_api(monkeypatch)
    captured: dict = {}

    class FakeClient:
        async def transcribe(self, audio, *, filename="audio.wav", language=""):
            from agenthub_ai.multimodal.client import TranscriptionResult

            captured.update({"audio": audio, "filename": filename, "language": language})
            return TranscriptionResult(text="你好", model="whisper-1", duration_ms=8)

    monkeypatch.setattr("agenthub_ai.api.multimodal.get_multimodal_client", lambda: FakeClient())
    audio = base64.b64encode(b"RIFF0001").decode("ascii")

    response = client.post(
        ASR_URL,
        json={"audioBase64": f"data:audio/wav;base64,{audio}", "filename": "v.wav", "language": "zh"},
        headers=auth_headers,
    )

    body = response.json()
    assert body["code"] == 0
    assert body["data"]["text"] == "你好"
    assert captured["audio"] == b"RIFF0001"
    assert captured["filename"] == "v.wav"
    assert captured["language"] == "zh"


def test_tts_maps_upstream_failure(client, auth_headers, monkeypatch):
    _enable_api(monkeypatch)

    class FakeClient:
        async def synthesize(self, text, *, voice=None, audio_format=None):
            raise MultimodalError(CODE_UPSTREAM, "多模态上游返回 500")

    monkeypatch.setattr("agenthub_ai.api.multimodal.get_multimodal_client", lambda: FakeClient())

    response = client.post(TTS_URL, json={"text": "你好"}, headers=auth_headers)

    body = response.json()
    assert body["code"] == 61003
    assert "上游" in body["message"]

