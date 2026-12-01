package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.dto.WeatherView;
import com.agenthub.blog.service.WeatherService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 天气：公开接口，顶栏天气胶囊直接调用。
 *
 * <p>浏览器定位成功时传 lat/lon，后端换算最近的常用城市；
 * 定位被拒或不可用时可以不传参数，按站点默认城市返回。</p>
 */
@RestController
@RequestMapping("/blog/v1/weather")
public class WeatherController {

    private final WeatherService weatherService;

    public WeatherController(WeatherService weatherService) {
        this.weatherService = weatherService;
    }

    @GetMapping
    public Result<WeatherView> current(@RequestParam(required = false) Double lat,
                                       @RequestParam(required = false) Double lon,
                                       @RequestParam(required = false) String city) {
        return Result.ok(weatherService.current(lat, lon, city));
    }
}
