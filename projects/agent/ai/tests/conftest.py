"""测试公共夹具：固定内部令牌，避免依赖本地 .env。"""

from __future__ import annotations

import os

import pytest

os.environ["INTERNAL_TOKEN"] = "test-internal-token"
os.environ["LOG_FORMAT"] = "text"
os.environ["MOCK__CHUNK_INTERVAL_MS"] = "0"
# 单测不触网：强制关闭真实模型，走本地占位路径
os.environ["LLM__API_KEY"] = ""
os.environ["DEEPSEEK_API_KEY"] = ""
# 单测不依赖本地 Redis，L2 用例自行注入假客户端
os.environ["REDIS__ENABLED"] = "false"
# 单测不读本地 prompt_version，缓存用例自行注入假库
os.environ["PROMPT__ENABLED"] = "false"


@pytest.fixture(scope="session")
def client():
    from starlette.testclient import TestClient

    from agenthub_ai.main import app

    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture
def auth_headers() -> dict[str, str]:
    return {"X-Internal-Token": "test-internal-token"}


@pytest.fixture
def chat_payload() -> dict:
    return {
        "requestId": "req-1",
        "traceId": "trace-1",
        "userId": "user-1",
        "conversationId": "conv-1",
        "userMessageId": "msg-user-1",
        "assistantMessageId": "msg-assistant-1",
        "content": "你好，介绍一下差旅报销流程",
        "mode": "auto",
        "kbIds": [],
        "attachmentDocIds": [],
        "memoryEnabled": False,
        "allowedTools": [],
        "budget": {"contextTokens": 8000, "historyTurns": 6, "maxToolCalls": 5},
        "deadlineAt": 1761700000000,
    }
