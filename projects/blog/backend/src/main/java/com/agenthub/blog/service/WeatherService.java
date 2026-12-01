package com.agenthub.blog.service;

import com.agenthub.blog.common.error.ServiceUnavailableException;
import com.agenthub.blog.dto.WeatherView;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 天气代理：把浏览器定位得到的坐标换算成最近的常用城市，
 * 再向 wttr.in 拉取实况与三日预报（免 key），结果按坐标缓存。
 *
 * <p>外部服务抖动时优先返回上一份缓存，彻底没有数据才抛出
 * {@link ServiceUnavailableException}，避免拖垮顶栏渲染。</p>
 */
@Service
public class WeatherService {

    private static final Logger log = LoggerFactory.getLogger(WeatherService.class);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    /** 常用城市坐标：用来把经纬度翻译成中文地区名（wttr 返回的站点名多为英文小地名） */
    private record City(String name, String region, double lat, double lon) {
    }

    private static final List<City> CITIES = List.of(
            new City("深圳", "广东", 22.5431, 114.0579),
            new City("广州", "广东", 23.1291, 113.2644),
            new City("北京", "北京", 39.9042, 116.4074),
            new City("上海", "上海", 31.2304, 121.4737),
            new City("天津", "天津", 39.3434, 117.3616),
            new City("重庆", "重庆", 29.4316, 106.9123),
            new City("杭州", "浙江", 30.2741, 120.1551),
            new City("宁波", "浙江", 29.8683, 121.5440),
            new City("温州", "浙江", 27.9938, 120.6994),
            new City("南京", "江苏", 32.0603, 118.7969),
            new City("苏州", "江苏", 31.2989, 120.5853),
            new City("无锡", "江苏", 31.4912, 120.3119),
            new City("合肥", "安徽", 31.8206, 117.2272),
            new City("福州", "福建", 26.0745, 119.2965),
            new City("厦门", "福建", 24.4798, 118.0894),
            new City("南昌", "江西", 28.6820, 115.8579),
            new City("济南", "山东", 36.6512, 117.1201),
            new City("青岛", "山东", 36.0671, 120.3826),
            new City("郑州", "河南", 34.7466, 113.6254),
            new City("武汉", "湖北", 30.5928, 114.3055),
            new City("长沙", "湖南", 28.2282, 112.9388),
            new City("东莞", "广东", 23.0207, 113.7518),
            new City("佛山", "广东", 23.0215, 113.1214),
            new City("珠海", "广东", 22.2707, 113.5767),
            new City("惠州", "广东", 23.1115, 114.4162),
            new City("中山", "广东", 22.5170, 113.3928),
            new City("汕头", "广东", 23.3541, 116.6819),
            new City("南宁", "广西", 22.8170, 108.3665),
            new City("桂林", "广西", 25.2736, 110.2900),
            new City("海口", "海南", 20.0440, 110.1999),
            new City("三亚", "海南", 18.2528, 109.5119),
            new City("成都", "四川", 30.5728, 104.0668),
            new City("绵阳", "四川", 31.4675, 104.6796),
            new City("贵阳", "贵州", 26.6470, 106.6302),
            new City("昆明", "云南", 25.0389, 102.7183),
            new City("丽江", "云南", 26.8721, 100.2299),
            new City("大理", "云南", 25.6065, 100.2676),
            new City("西安", "陕西", 34.3416, 108.9398),
            new City("兰州", "甘肃", 36.0611, 103.8343),
            new City("西宁", "青海", 36.6171, 101.7782),
            new City("银川", "宁夏", 38.4872, 106.2309),
            new City("乌鲁木齐", "新疆", 43.8256, 87.6168),
            new City("拉萨", "西藏", 29.6520, 91.1721),
            new City("呼和浩特", "内蒙古", 40.8426, 111.7492),
            new City("太原", "山西", 37.8706, 112.5489),
            new City("石家庄", "河北", 38.0428, 114.5149),
            new City("沈阳", "辽宁", 41.8057, 123.4315),
            new City("大连", "辽宁", 38.9140, 121.6147),
            new City("长春", "吉林", 43.8171, 125.3235),
            new City("哈尔滨", "黑龙江", 45.8038, 126.5350),
            new City("香港", "香港", 22.3193, 114.1694),
            new City("澳门", "澳门", 22.1987, 113.5439),
            new City("台北", "台湾", 25.0330, 121.5654)
    );

    private record Place(String name, String region, double lat, double lon) {
    }

    private record Cached(WeatherView view, long expiresAt) {
    }

    private final RestClient client;
    private final ObjectMapper mapper;
    private final String endpoint;
    private final String defaultCity;
    private final long ttlMillis;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public WeatherService(RestClient.Builder builder,
                          ObjectMapper mapper,
                          @Value("${blog.weather.endpoint:https://wttr.in}") String endpoint,
                          @Value("${blog.weather.default-city:深圳}") String defaultCity,
                          @Value("${blog.weather.cache-minutes:10}") long cacheMinutes) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(4));
        factory.setReadTimeout(Duration.ofSeconds(6));
        this.client = builder.requestFactory(factory).build();
        this.mapper = mapper;
        this.endpoint = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
        this.defaultCity = defaultCity;
        this.ttlMillis = Math.max(1, cacheMinutes) * 60_000L;
    }

    /**
     * 查询当前天气：优先按经纬度定位，其次按城市名，都没有则用站点默认城市。
     */
    public WeatherView current(Double lat, Double lon, String city) {
        Place place = resolve(lat, lon, city);
        String key = String.format(Locale.ROOT, "%.2f,%.2f", place.lat(), place.lon());
        Cached hit = cache.get(key);
        long now = System.currentTimeMillis();
        if (hit != null && hit.expiresAt() > now) {
            return hit.view();
        }
        try {
            WeatherView view = fetch(place);
            evictIfNeeded(now);
            cache.put(key, new Cached(view, now + ttlMillis));
            return view;
        } catch (RestClientException | IllegalStateException ex) {
            log.warn("天气拉取失败 place={} err={}", place.name(), ex.getMessage());
            // 外站抖动时先给上一份数据，宁可旧一点也别让顶栏空着
            if (hit != null) {
                return hit.view();
            }
            throw new ServiceUnavailableException("天气服务暂时不可用，请稍后再试");
        }
    }

    private void evictIfNeeded(long now) {
        if (cache.size() < 200) {
            return;
        }
        cache.entrySet().removeIf(entry -> entry.getValue().expiresAt() < now);
    }

    /** 坐标 → 最近常用城市；无坐标时按城市名或默认城市兜底 */
    private Place resolve(Double lat, Double lon, String city) {
        if (lat != null && lon != null && lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) {
            City nearest = nearest(lat, lon);
            return new Place(nearest.name(), nearest.region(), lat, lon);
        }
        String wanted = city == null ? "" : city.trim();
        if (!wanted.isEmpty()) {
            for (City item : CITIES) {
                if (item.name().equals(wanted) || wanted.contains(item.name())) {
                    return new Place(item.name(), item.region(), item.lat(), item.lon());
                }
            }
        }
        return fallbackPlace();
    }

    private Place fallbackPlace() {
        for (City item : CITIES) {
            if (item.name().equals(defaultCity)) {
                return new Place(item.name(), item.region(), item.lat(), item.lon());
            }
        }
        return new Place(defaultCity, "", 22.5431, 114.0579);
    }

    private City nearest(double lat, double lon) {
        City best = CITIES.get(0);
        double bestDistance = Double.MAX_VALUE;
        for (City item : CITIES) {
            double dLat = item.lat() - lat;
            // 经度随纬度收缩，避免高纬地区误判
            double dLon = (item.lon() - lon) * Math.cos(Math.toRadians(lat));
            double distance = dLat * dLat + dLon * dLon;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = item;
            }
        }
        return best;
    }

    private WeatherView fetch(Place place) throws RestClientException {
        URI uri = URI.create(String.format(Locale.ROOT, "%s/%.4f,%.4f?format=j1&lang=zh",
                endpoint, place.lat(), place.lon()));
        String body = client.get()
                .uri(uri)
                .header(HttpHeaders.USER_AGENT, "agenthub-blog-weather/1.0")
                .retrieve()
                .body(String.class);
        if (body == null || body.isBlank()) {
            throw new IllegalStateException("天气数据为空");
        }
        try {
            return parse(mapper.readTree(body), place);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("天气数据解析失败", ex);
        }
    }

    private WeatherView parse(JsonNode root, Place place) {
        JsonNode current = root.path("current_condition").path(0);
        int code = current.path("weatherCode").asInt(113);
        int temperature = current.path("temp_C").asInt();
        int dailyDays = Math.min(3, root.path("weather").size());
        List<WeatherView.Daily> daily = new ArrayList<>(dailyDays);
        LocalDate today = LocalDate.now();
        for (int i = 0; i < dailyDays; i++) {
            JsonNode day = root.path("weather").get(i);
            LocalDate date = LocalDate.parse(day.path("date").asText(today.toString()));
            // 取正午时段代表全天，比 0 点更贴近日常体感
            JsonNode noon = day.path("hourly").path(4);
            int dayCode = noon.path("weatherCode").asInt(code);
            daily.add(new WeatherView.Daily(
                    date.toString(),
                    dayLabel(today, date),
                    day.path("maxtempC").asInt(),
                    day.path("mintempC").asInt(),
                    describe(dayCode),
                    iconOf(dayCode)));
        }
        return new WeatherView(
                place.name(),
                place.region(),
                place.lat(),
                place.lon(),
                temperature,
                current.path("FeelsLikeC").asInt(temperature),
                current.path("humidity").asInt(),
                current.path("windspeedKmph").asInt(),
                current.path("winddir16Point").asText(""),
                describe(code),
                iconOf(code),
                LocalTime.now().format(CLOCK),
                daily);
    }

    private String dayLabel(LocalDate today, LocalDate date) {
        long diff = ChronoUnit.DAYS.between(today, date);
        if (diff == 0) {
            return "今天";
        }
        if (diff == 1) {
            return "明天";
        }
        if (diff == 2) {
            return "后天";
        }
        return switch (date.getDayOfWeek()) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    /** WWO 天气代码 → 中文描述 */
    private String describe(int code) {
        return switch (code) {
            case 113 -> "晴";
            case 116 -> "多云";
            case 119, 122 -> "阴";
            case 143 -> "薄雾";
            case 176 -> "局部有雨";
            case 179 -> "局部有雪";
            case 182 -> "局部雨夹雪";
            case 185 -> "局部冻雨";
            case 200 -> "可能有雷阵雨";
            case 227 -> "风吹雪";
            case 230 -> "暴风雪";
            case 248, 260 -> "雾";
            case 263 -> "零星毛毛雨";
            case 266 -> "毛毛雨";
            case 281, 284 -> "冻毛毛雨";
            case 293 -> "零星小雨";
            case 296 -> "小雨";
            case 299 -> "间歇中雨";
            case 302 -> "中雨";
            case 305 -> "间歇大雨";
            case 308 -> "大雨";
            case 311, 314 -> "冻雨";
            case 317, 320 -> "雨夹雪";
            case 323 -> "零星小雪";
            case 326 -> "小雪";
            case 329 -> "零星中雪";
            case 332 -> "中雪";
            case 335 -> "零星大雪";
            case 338 -> "大雪";
            case 350 -> "冰粒";
            case 353 -> "小阵雨";
            case 356 -> "强阵雨";
            case 359 -> "暴雨";
            case 362, 365 -> "阵雨夹雪";
            case 368, 371 -> "阵雪";
            case 374, 377 -> "冰粒阵";
            case 386 -> "零星雷阵雨";
            case 389 -> "强雷阵雨";
            case 392, 395 -> "雷阵雪";
            default -> "多云";
        };
    }

    /** WWO 天气代码 → 前端图标分组 */
    private String iconOf(int code) {
        return switch (code) {
            case 113 -> "clear";
            case 116 -> "partly";
            case 119, 122 -> "cloudy";
            case 143, 248, 260 -> "fog";
            case 200, 386, 389, 392, 395 -> "thunder";
            case 179, 227, 230, 317, 320, 323, 326, 329, 332, 335, 338, 350, 362, 365, 368, 371, 374, 377 -> "snow";
            default -> "rain";
        };
    }
}
