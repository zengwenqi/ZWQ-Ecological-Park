package com.agenthub.blog.dto;

import java.util.List;

/**
 * 天气概览：当前实况 + 未来三天预报，供顶栏天气胶囊使用。
 *
 * @param city        地区中文名（按坐标匹配最近的常用城市）
 * @param region      省份 / 区域
 * @param latitude    纬度
 * @param longitude   经度
 * @param temperature 当前温度（摄氏度）
 * @param feelsLike   体感温度
 * @param humidity    相对湿度（百分比）
 * @param windSpeed   风速（km/h）
 * @param windDir     风向
 * @param description 中文天气描述
 * @param icon        图标分组：clear / partly / cloudy / rain / snow / thunder / fog
 * @param observedAt  更新时间（HH:mm）
 * @param daily       未来几天预报
 */
public record WeatherView(
        String city,
        String region,
        double latitude,
        double longitude,
        int temperature,
        int feelsLike,
        int humidity,
        int windSpeed,
        String windDir,
        String description,
        String icon,
        String observedAt,
        List<Daily> daily) {

    /**
     * 单日预报。
     *
     * @param date        日期 yyyy-MM-dd
     * @param label       今天 / 明天 / 后天 / 星期几
     * @param maxC        最高温
     * @param minC        最低温
     * @param description 中文天气描述
     * @param icon        图标分组
     */
    public record Daily(String date, String label, int maxC, int minC, String description, String icon) {
    }
}
