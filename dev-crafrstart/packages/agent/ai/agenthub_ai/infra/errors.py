"""错误码与统一响应包裹（docs/05 §13.0、§14）。"""

from __future__ import annotations

import time
from typing import Any

from agenthub_ai.infra.logging import trace_id_var

MESSAGES: dict[int, str] = {
    10009: "请求重复或正在处理中",
    20007: "该消息已生成完成版本",
    20011: "智能面执行失败",
    20013: "用户消息不存在",
    20014: "摘要生成失败",
    30018: "知识库未就绪",
    30011: "文档内容为空",
    30013: "向量化失败",
    30014: "写入向量库失败",
    30015: "BM25 索引构建失败",
    30017: "入库任务不存在",
    30023: "检索服务不可用",
    30026: "检索参数非法",
    30028: "检索请求非法",
    40001: "工具调用超时",
    40002: "工具未授权",
    40003: "工具地址不安全",
    40004: "工具参数校验失败",
    40005: "MCP 服务不可用",
    40006: "工具不存在",
    40007: "单轮工具调用次数超出限制",
    40008: "工具执行失败",
    40009: "MCP 配置无效",
    50003: "记忆不存在或不属于当前用户",
    50006: "记忆服务执行失败",
    60001: "评测 judge 失败",
    60002: "评测数据集不存在或为空",
    60004: "评测运行状态不允许该操作",
    60007: "评测配置不合法",
    60010: "评测并发数超过上限",
    61001: "多模态能力未开启",
    61002: "多模态请求不合法",
    61003: "多模态上游调用失败",
    70001: "工作流节点执行失败",
    70002: "DAG 校验失败",
    70003: "工作流不存在或无权访问",
    70004: "节点不存在",
    70005: "节点数量超出限制",
    70006: "工作流运行不存在",
    70007: "节点类型不支持",
    70008: "数据已被修改",
    70009: "重跑快照已过期",
    70010: "工作流正在运行",
    70011: "变量缺失或类型不匹配",
    70012: "工作流运行超时",
    70013: "工作流定义版本不一致",
    90001: "智能面不可用",
    90008: "内部令牌无效",
    90009: "依赖健康检查失败",
}

RETRYABLE: dict[int, bool] = {
    90001: True,
    90008: False,
    90009: True,
    20011: True,
    70001: True,
    70012: True,
}


def http_status_for(code: int) -> int:
    """遵循 docs/05 §14.11：依赖类 90xxx 返回 503，其余业务码返回 200。"""

    if 90001 <= code <= 90999:
        return 503
    return 200


class ApiError(Exception):
    """业务错误，由全局异常处理器转为统一响应。"""

    def __init__(
        self,
        code: int,
        message: str | None = None,
        *,
        http_status: int | None = None,
        data: Any = None,
    ) -> None:
        self.code = code
        self.message = message or MESSAGES.get(code, "请求处理失败")
        self.http_status = http_status if http_status is not None else http_status_for(code)
        self.data = data
        super().__init__(self.message)


def build_envelope(
    code: int = 0,
    message: str = "ok",
    data: Any = None,
    trace_id: str | None = None,
) -> dict[str, Any]:
    return {
        "code": code,
        "message": message,
        "data": data,
        "traceId": trace_id if trace_id is not None else (trace_id_var.get() or None),
        "timestamp": int(time.time() * 1000),
    }
