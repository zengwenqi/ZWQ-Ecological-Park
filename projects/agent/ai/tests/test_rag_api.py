"""I-07 召回调试与入库索引接口的参数校验与错误码映射。"""

from __future__ import annotations

from dataclasses import dataclass

import pytest

from agenthub_ai.rag.ingest.service import IngestError

DEBUG_URL = "/internal/v1/retrieval/debug"
INGEST_URL = "/internal/v1/ingest/index"


def _payload(**overrides) -> dict:
    payload = {
        "traceId": "trace-rag-1",
        "userId": "user-1",
        "kbIds": ["kb-1"],
        "query": "住宿标准是多少",
        "topK": 5,
    }
    payload.update(overrides)
    return payload


def test_debug_rejects_empty_query(client, auth_headers):
    response = client.post(DEBUG_URL, json=_payload(query="  "), headers=auth_headers)

    assert response.status_code == 200
    assert response.json()["code"] == 30028


def test_debug_rejects_out_of_range_topk(client, auth_headers):
    response = client.post(DEBUG_URL, json=_payload(topK=0), headers=auth_headers)

    assert response.json()["code"] == 30026


def test_debug_rejects_missing_kb_scope(client, auth_headers):
    response = client.post(DEBUG_URL, json=_payload(kbIds=[" "]), headers=auth_headers)

    assert response.json()["code"] == 30028


def test_debug_returns_stage_payload(client, auth_headers, monkeypatch):
    @dataclass
    class FakeResult:
        def to_dict(self) -> dict:
            return {"rewritten": "住宿标准", "dense": [], "sparse": [], "fused": [], "reranked": [],
                    "timings": {}, "degraded": ["bm25_missing"]}

    async def fake_retrieve(*args, **kwargs):
        return FakeResult()

    monkeypatch.setattr("agenthub_ai.api.rag.retrieve", fake_retrieve)

    response = client.post(DEBUG_URL, json=_payload(), headers=auth_headers)

    body = response.json()
    assert body["code"] == 0
    assert body["data"]["degraded"] == ["bm25_missing"]


def test_ingest_maps_business_error(client, auth_headers, monkeypatch):
    async def fake_index(*args, **kwargs):
        raise IngestError(30013, "嵌入服务不可用")

    monkeypatch.setattr("agenthub_ai.api.rag.index_document", fake_index)

    response = client.post(
        INGEST_URL,
        json={"traceId": "t-1", "docId": "doc-1", "kbId": "kb-1", "indexVersion": 3},
        headers=auth_headers,
    )

    assert response.status_code == 200
    assert response.json()["code"] == 30013
    assert response.json()["message"] == "嵌入服务不可用"


def test_ingest_validates_required_fields(client, auth_headers):
    response = client.post(INGEST_URL, json={"docId": "", "kbId": "kb-1", "indexVersion": 3},
                           headers=auth_headers)

    assert response.status_code == 400
    assert response.json()["code"] == 400
