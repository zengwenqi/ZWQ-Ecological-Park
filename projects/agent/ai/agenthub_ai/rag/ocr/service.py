"""扫描件 PDF 文本提取：优先复用文本层，文本层过稀时逐页渲染并 OCR。

Java 控制面在 PDFBox 抽取文本层过少（或用户显式勾选强制 OCR）时调用本服务，
拿回的纯文本仍由 Java 完成切片与向量化，不改变既有入库流水线。
"""

from __future__ import annotations

import logging
import statistics
import threading
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from agenthub_ai.settings import OcrSettings

logger = logging.getLogger(__name__)

_engine: Any = None
_engine_lock = threading.Lock()


class OcrError(Exception):
    """OCR 处理失败，message 直接返回给调用方。"""

    def __init__(self, message: str) -> None:
        self.message = message
        super().__init__(message)


class OcrUnavailableError(OcrError):
    """依赖缺失或引擎初始化失败。"""


@dataclass(slots=True)
class OcrResult:
    page_count: int
    processed_pages: int
    ocr_pages: int
    text_chars: int
    text: str
    truncated: bool

    def to_dict(self) -> dict[str, Any]:
        return {
            "pageCount": self.page_count,
            "processedPages": self.processed_pages,
            "ocrPages": self.ocr_pages,
            "textChars": self.text_chars,
            "truncated": self.truncated,
            "text": self.text,
        }


def _get_engine() -> Any:
    """延迟初始化 RapidOCR，避免未使用 OCR 时拖慢服务启动。"""

    global _engine
    if _engine is None:
        with _engine_lock:
            if _engine is None:
                try:
                    from rapidocr_onnxruntime import RapidOCR
                except ImportError as exc:  # pragma: no cover - 依赖缺失时提示
                    raise OcrUnavailableError(
                        "未安装 rapidocr-onnxruntime，请执行 pip install -r requirements 后重启智能面"
                    ) from exc
                try:
                    _engine = RapidOCR()
                except Exception as exc:  # pragma: no cover - 模型加载失败
                    raise OcrUnavailableError(f"OCR 引擎初始化失败: {exc}") from exc
    return _engine


def _effective_chars(text: str) -> int:
    return sum(1 for char in text if not char.isspace())


def _assemble(items: Any) -> str:
    """按坐标从上到下、从左到右拼接 OCR 行，尽量还原阅读顺序。"""

    rows: list[tuple[float, float, str, float]] = []
    for item in items or []:
        try:
            box, text = item[0], item[1]
        except (IndexError, TypeError):
            continue
        content = (text or "").strip()
        if not content:
            continue
        try:
            ys = [float(point[1]) for point in box]
            xs = [float(point[0]) for point in box]
        except (IndexError, TypeError, ValueError):
            rows.append((0.0, 0.0, content, 0.0))
            continue
        rows.append((min(ys), min(xs), content, max(ys) - min(ys)))
    # 同一行的坐标存在轻微抖动：按行高中位数的一半做分桶，兼容不同 dpi
    heights = [row[3] for row in rows if row[3] > 0]
    bucket = max(8.0, statistics.median(heights) * 0.5) if heights else 10.0
    rows.sort(key=lambda row: (round(row[0] / bucket), row[1]))
    return "\n".join(row[2] for row in rows)


def extract_pdf_text(
    content: bytes,
    cfg: OcrSettings,
    *,
    dpi: int | None = None,
    max_pages: int | None = None,
    on_progress: Callable[[int, int, int], None] | None = None,
) -> OcrResult:
    """抽取 PDF 文本；文本层不足 min_text_chars 的页面走 OCR。

    ``on_progress(processed, limit, total)`` 每处理完一页回调一次，供调用方做页级进度上报。
    """

    if not cfg.enabled:
        raise OcrError("OCR 能力未开启")
    if not content:
        raise OcrError("PDF 内容为空")
    try:
        import pymupdf as fitz
    except ImportError:  # 兼容旧版本仅暴露 fitz 的情况
        try:
            import fitz
        except ImportError as exc:  # pragma: no cover - 依赖缺失时提示
            raise OcrUnavailableError(
                "未安装 PyMuPDF，请执行 pip install pymupdf 后重启智能面"
            ) from exc

    render_dpi = dpi if dpi and dpi > 0 else cfg.dpi
    limit = max_pages if max_pages and max_pages > 0 else cfg.max_pages

    try:
        document = fitz.open(stream=content, filetype="pdf")
    except Exception as exc:
        raise OcrError(f"PDF 解析失败: {exc}") from exc

    try:
        total = document.page_count
        if total <= 0:
            raise OcrError("PDF 不包含任何页面")
        limit_pages = min(total, limit)
        engine: Any = None
        ocr_pages = 0
        parts: list[str] = []
        for index in range(limit_pages):
            page = document.load_page(index)
            layer_text = (page.get_text("text") or "").strip()
            if _effective_chars(layer_text) >= cfg.min_text_chars:
                parts.append(layer_text)
            else:
                if engine is None:
                    engine = _get_engine()
                try:
                    pixmap = page.get_pixmap(dpi=render_dpi, alpha=False)
                    image = pixmap.tobytes("png")
                    items, _ = engine(image)
                except Exception as exc:
                    raise OcrError(f"第 {index + 1} 页 OCR 失败: {exc}") from exc
                page_text = _assemble(items)
                if page_text:
                    parts.append(page_text)
                ocr_pages += 1
            if on_progress is not None:
                on_progress(index + 1, limit_pages, total)
        text = "\n\n".join(part for part in parts if part).strip()
        return OcrResult(
            page_count=total,
            processed_pages=limit_pages,
            ocr_pages=ocr_pages,
            text_chars=len(text),
            text=text,
            truncated=total > limit_pages,
        )
    finally:
        document.close()
