"""示例天气 MCP 服务：通过免费的 Open-Meteo 接口查询实时天气，无需 API Key。"""

from __future__ import annotations

import json
import re
import urllib.parse
import urllib.request

from mcp.server.fastmcp import FastMCP

mcp = FastMCP("agenthub-weather")

_GEOCODING_URL = "https://geocoding-api.open-meteo.com/v1/search"
_FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
_TIMEOUT_SECONDS = 15
# 常见行政区后缀：Open-Meteo 地理编码对「重庆市沙坪坝区」这类带后缀的全称经常查不到，
# 但剥掉后缀后的核心词（重庆 / 沙坪坝）大多可以命中，因此按候选序列逐级回退。
# 注意不能包含「州」：杭州、广州、苏州等城市名本身以「州」结尾，切掉会破坏核心词。
_ADMIN_CHARS = "市区县镇旗盟"
_ADMIN_SPLIT = re.compile(f"[{_ADMIN_CHARS}]+")

_WEATHER_TEXT = {
    0: "晴",
    1: "大部晴朗",
    2: "多云",
    3: "阴",
    45: "雾",
    48: "雾凇",
    51: "小毛毛雨",
    53: "毛毛雨",
    55: "强毛毛雨",
    61: "小雨",
    63: "中雨",
    65: "大雨",
    71: "小雪",
    73: "中雪",
    75: "大雪",
    80: "小阵雨",
    81: "阵雨",
    82: "强阵雨",
    85: "小阵雪",
    86: "强阵雪",
    95: "雷暴",
    96: "雷暴伴小冰雹",
    99: "雷暴伴大冰雹",
}


def _get_json(url: str, params: dict[str, object]) -> dict:
    query = urllib.parse.urlencode(params)
    request = urllib.request.Request(
        f"{url}?{query}",
        headers={"User-Agent": "agenthub-weather-mcp/1.0"},
    )
    with urllib.request.urlopen(request, timeout=_TIMEOUT_SECONDS) as response:
        return json.loads(response.read().decode("utf-8"))


def _city_candidates(city: str) -> list[str]:
    """生成地理编码候选名，按可靠性排序。

    顺序：原名 → 逐级剥离末尾行政区后缀 → 去掉全部后缀字符 → 市/区核心词。
    市级核心词排在区县级之前：市级重名概率低，区县级核心词可能命中同名异地。
    """
    candidates: list[str] = []

    def add(name: str) -> None:
        if name and name not in candidates:
            candidates.append(name)

    add(city)
    stripped = city
    while len(stripped) > 1:
        new = stripped.rstrip(_ADMIN_CHARS)
        if new == stripped or not new:
            break
        stripped = new
        add(stripped)
    add(_ADMIN_SPLIT.sub("", city))
    tokens = [token for token in _ADMIN_SPLIT.split(city) if token]
    if len(tokens) >= 2:
        add(tokens[0])
        add(tokens[-1])
    return candidates


def _get_weather_impl(city: str) -> str:
    city = city.strip()
    if not city:
        return "请提供城市名称。"

    try:
        place: dict | None = None
        used = ""
        tried: list[str] = []
        for candidate in _city_candidates(city):
            tried.append(candidate)
            geo = _get_json(
                _GEOCODING_URL,
                {"name": candidate, "count": 1, "language": "zh", "format": "json"},
            )
            places = geo.get("results") or []
            if places:
                place = places[0]
                used = candidate
                break
        if place is None:
            return (
                f"未找到城市「{city}」，已尝试：{'、'.join(tried)}。"
                "请改用更简短的名称重试，例如市级名称（如「重庆」「杭州」），"
                "或使用英文地名（如「Beijing」）。"
            )

        forecast = _get_json(
            _FORECAST_URL,
            {
                "latitude": place["latitude"],
                "longitude": place["longitude"],
                "current": "temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m",
                "timezone": "auto",
            },
        )
        current = forecast.get("current") or {}
        code = current.get("weather_code")
        payload: dict[str, object] = {
            "city": place.get("name"),
            "province": place.get("admin1"),
            "country": place.get("country"),
            "temperatureC": current.get("temperature_2m"),
            "humidityPercent": current.get("relative_humidity_2m"),
            "windSpeedKmh": current.get("wind_speed_10m"),
            "weather": _WEATHER_TEXT.get(code, f"天气代码 {code}"),
            "observedAt": current.get("time"),
        }
        matched = str(place.get("name") or "")
        if used != city:
            province = str(place.get("admin1") or "").strip()
            location = f"{matched}（{province}）" if province and province != matched else matched
            payload["note"] = f"原输入「{city}」未直接命中，已按「{location}」查询"
        return json.dumps(payload, ensure_ascii=False)
    except Exception as exc:  # noqa: BLE001 - 工具应返回可读错误而不是崩溃
        return f"天气查询失败：{exc}"


@mcp.tool()
def get_weather(city: str) -> str:
    """查询指定城市的当前天气。

    Args:
        city: 城市名称，例如「杭州」「Beijing」，也支持「重庆市沙坪坝区」这类全称（查不到时会自动回退到市级名称重试）。
    """
    return _get_weather_impl(city)


def main() -> None:
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
