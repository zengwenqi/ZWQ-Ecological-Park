"""示例联网检索 MCP 服务：抓取 Bing 结果页（DuckDuckGo 兜底），无需 API Key。"""

from __future__ import annotations

import base64
import html
import json
import re
import urllib.parse
import urllib.request

from mcp.server.fastmcp import FastMCP

mcp = FastMCP("agenthub-search")

_BING_URL = "https://www.bing.com/search"
_DDG_URL = "https://html.duckduckgo.com/html/"
_TIMEOUT_SECONDS = 15
_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
)
_BING_BLOCK = re.compile(r'<li class="b_algo".*?</li>', re.DOTALL)
_BING_LINK = re.compile(r'<h2[^>]*>\s*<a[^>]+href="([^"]+)"[^>]*>(.*?)</a>', re.DOTALL)
_BING_SNIPPET = re.compile(r"<p[^>]*>(.*?)</p>", re.DOTALL)
_RESULT_BLOCK = re.compile(
    r'<a\b[^>]*class="[^"]*result__a[^"]*"[^>]*>.*?</a>', re.DOTALL
)
_SNIPPET_BLOCK = re.compile(
    r'<a\b[^>]*class="[^"]*result__snippet[^"]*"[^>]*>.*?</a>', re.DOTALL
)
_HREF = re.compile(r'href="([^"]+)"', re.IGNORECASE)
_TAGS = re.compile(r"<[^>]+>")
_SPACES = re.compile(r"\s+")


def _fetch(url: str, params: dict[str, str]) -> str:
    query = urllib.parse.urlencode(params)
    request = urllib.request.Request(
        f"{url}?{query}",
        headers={"User-Agent": _USER_AGENT, "Accept-Language": "zh-CN,zh;q=0.9"},
    )
    with urllib.request.urlopen(request, timeout=_TIMEOUT_SECONDS) as response:
        return response.read().decode("utf-8", "replace")


def _clean(value: str) -> str:
    return _SPACES.sub(" ", html.unescape(_TAGS.sub("", value))).strip()


def _decode_link(link: str) -> str:
    if link.startswith("//"):
        link = "https:" + link
    parsed = urllib.parse.urlparse(link)
    query = urllib.parse.parse_qs(parsed.query)
    # Bing 的部分结果会包一层 ck/a 跳转，u=a1<base64url>
    if "bing.com/ck/a" in link and query.get("u"):
        encoded = query["u"][0]
        if encoded.startswith("a1"):
            payload = encoded[2:]
            payload += "=" * (-len(payload) % 4)
            try:
                return base64.urlsafe_b64decode(payload).decode("utf-8", "replace")
            except Exception:  # noqa: BLE001 - 解析失败时回退原始链接
                return link
    target = query.get("uddg")
    return target[0] if target else link


def _parse_bing(page: str, max_results: int) -> list[dict[str, str]]:
    results: list[dict[str, str]] = []
    for block in _BING_BLOCK.findall(page):
        link = _BING_LINK.search(block)
        if not link:
            continue
        snippet = _BING_SNIPPET.search(block)
        results.append(
            {
                "title": _clean(link.group(2)),
                "url": _decode_link(link.group(1)),
                "snippet": _clean(snippet.group(1)) if snippet else "",
            }
        )
        if len(results) >= max_results:
            break
    return results


def _parse_blocks(page: str, max_results: int) -> list[dict[str, str]]:
    results: list[dict[str, str]] = []
    snippets = [_clean(item) for item in _SNIPPET_BLOCK.findall(page)]
    for index, block in enumerate(_RESULT_BLOCK.findall(page)):
        href = _HREF.search(block)
        if not href:
            continue
        results.append(
            {
                "title": _clean(block),
                "url": _decode_link(href.group(1)),
                "snippet": snippets[index] if index < len(snippets) else "",
            }
        )
        if len(results) >= max_results:
            break
    return results


@mcp.tool()
def search_web(query: str, max_results: int = 5) -> str:
    """使用 Bing 检索网页，返回标题、链接和摘要。

    Args:
        query: 检索关键词。
        max_results: 返回结果数量，1-10，默认 5。
    """

    query = query.strip()
    if not query:
        return "请提供检索关键词。"
    limit = max(1, min(int(max_results), 10))

    try:
        results = _parse_bing(_fetch(_BING_URL, {"q": query, "setlang": "zh-CN"}), limit)
        if not results:
            # Bing 不可用时回退 DuckDuckGo（部分网络环境可能无法访问）
            results = _parse_blocks(_fetch(_DDG_URL, {"q": query}), limit)
        if not results:
            return f"未找到与「{query}」相关的结果，可能是搜索服务临时限流，请稍后重试。"
        return json.dumps(results, ensure_ascii=False)
    except Exception as exc:  # noqa: BLE001 - 工具应返回可读错误而不是崩溃
        return f"联网检索失败：{exc}"


def main() -> None:
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
