"""记忆候选校验：敏感信息、临时信息、置信度与长度约束。"""

from __future__ import annotations

from agenthub_ai.memory.rules import (
    is_sensitive,
    normalize_text,
    rule_candidates,
    validate_candidate,
)


def _validate(raw: dict, *, min_confidence: float = 0.7, evidence: set[str] | None = None):
    return validate_candidate(
        raw,
        min_confidence=min_confidence,
        key_max_chars=20,
        value_max_chars=120,
        allowed_evidence=evidence,
    )


def test_sensitive_patterns_are_rejected():
    assert is_sensitive("我的手机号是 13812345678")
    assert is_sensitive("身份证 110101199001011234")
    assert is_sensitive("银行卡 6222021234567890123")
    assert is_sensitive("接口密钥是 sk-abc123")
    assert not is_sensitive("我偏好先看结论")


def test_sensitive_candidate_is_skipped():
    result = _validate(
        {"type": "fact", "key": "联系方式", "value": "手机号 13900001111", "confidence": 0.95}
    )

    assert result.candidate is None
    assert result.reason == "sensitive"


def test_temporary_candidate_is_skipped():
    result = _validate(
        {"type": "preference", "key": "回答风格", "value": "今天想先看结论", "confidence": 0.9}
    )

    assert result.candidate is None
    assert result.reason == "temporary"


def test_low_confidence_is_skipped():
    result = _validate(
        {"type": "preference", "key": "回答风格", "value": "偏好先给结论", "confidence": 0.62}
    )

    assert result.candidate is None
    assert result.reason == "low_confidence"


def test_candidate_is_normalized_and_truncated():
    result = _validate(
        {
            "type": "preference",
            "key": "回答风格" * 10,
            "value": "偏好  先给结论，再给依据。" + "补充说明" * 40,
            "confidence": 1.2,
        }
    )

    assert result.candidate is not None
    assert len(result.candidate.key) == 20
    assert len(result.candidate.value) == 120
    assert result.candidate.confidence == 1.0
    assert "  " not in result.candidate.value


def test_unknown_evidence_is_skipped():
    result = _validate(
        {
            "type": "fact",
            "key": "个人信息",
            "value": "我的公司是 AgentHub",
            "confidence": 0.9,
            "evidence_message_id": "msg-x",
        },
        evidence={"msg-1"},
    )

    assert result.candidate is None
    assert result.reason == "unknown_evidence"


def test_rule_candidates_extract_preference_and_fact():
    items = rule_candidates("我叫张三。请用简洁的回答。今天下午开会。", message_id="msg-1")

    assert [item["type"] for item in items] == ["fact", "preference"]
    assert items[0]["evidence_message_id"] == "msg-1"
    assert all(item["value"] for item in items)


def test_normalize_text_collapses_whitespace():
    assert normalize_text("  偏好   先给结论  ") == "偏好 先给结论"
