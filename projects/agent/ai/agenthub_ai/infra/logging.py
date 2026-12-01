"""结构化日志：traceId 贯穿全部日志（docs/03 §8.3）。"""

from __future__ import annotations

import json
import logging
import sys
from contextvars import ContextVar
from datetime import datetime
from typing import Any

trace_id_var: ContextVar[str] = ContextVar("trace_id", default="")
request_id_var: ContextVar[str] = ContextVar("request_id", default="")

_EXTRA_FIELDS = (
    "event",
    "component",
    "method",
    "path",
    "status",
    "durationMs",
    "userId",
    "conversationId",
    "requestId",
    # 流式链路排查字段
    "eventId",
    "eventType",
    "queueSize",
    "queueMaxSize",
    "deltaLength",
    "deltaTotal",
    "emittedEvents",
    "streamCompleted",
    "producerCancelled",
    "heartbeatIntervalS",
    "mode",
    "model",
    "kbCount",
    "attachmentCount",
    "allowedToolCount",
    "contentLength",
    "deadlineAt",
    "finishReason",
    "code",
    "reason",
    # 运行时与模型链路字段
    "route",
    "useLlm",
    "nodeName",
    "messageCount",
    "maxTokens",
    "retryAttempt",
    "statusCode",
    "apiKeyConfigured",
    "inputTokens",
    "outputTokens",
    "answerLength",
    "questionLength",
    "historyCount",
    "label",
    "confidence",
    "intent",
    "route",
    "cacheHit",
    "latencyMs",
    # 记忆链路字段
    "memoryId",
    "memoryCount",
    "createdCount",
    "mergedCount",
    "skippedCount",
    "source",
    "deleted",
    # 评测链路字段
    "runId",
    "newRunId",
    "datasetId",
    "caseId",
    "caseKey",
    "caseCount",
    "total",
    "succeeded",
    "failed",
    "progress",
    "judgeFailed",
    "judgeCacheHit",
    "retrievedCount",
    "candidateCount",
    "recall",
    "mrr",
    "faithfulness",
    "relevancy",
    "contextPrecision",
    "firstTokenMs",
    "tokensIn",
    "tokensOut",
    "emptyRate",
    "citationCoverage",
    "totalCost",
    "concurrency",
    "existing",
)


class JsonFormatter(logging.Formatter):
    """输出单行 JSON，便于本地检索与后续采集。"""

    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, Any] = {
            "ts": datetime.now().astimezone().isoformat(timespec="milliseconds"),
            "level": record.levelname,
            "logger": record.name,
            "message": record.getMessage(),
            "traceId": trace_id_var.get() or None,
        }
        request_id = request_id_var.get()
        if request_id:
            payload["requestId"] = request_id
        for key in _EXTRA_FIELDS:
            value = getattr(record, key, None)
            if value is not None:
                payload[key] = value
        if record.exc_info:
            payload["exception"] = self.formatException(record.exc_info)
        return json.dumps(payload, ensure_ascii=False)


def configure_logging(level: str = "INFO", fmt: str = "json") -> None:
    handler = logging.StreamHandler(sys.stdout)
    if fmt == "json":
        handler.setFormatter(JsonFormatter())
    else:
        handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s %(message)s"))
    root = logging.getLogger()
    root.handlers.clear()
    root.addHandler(handler)
    root.setLevel(level.upper())
    # 访问日志由 TraceMiddleware 统一记录，避免重复
    logging.getLogger("uvicorn.access").disabled = True
