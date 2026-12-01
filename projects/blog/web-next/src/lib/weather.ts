import { call } from './auth';

/** 单日预报 */
export interface WeatherDaily {
  date: string;
  label: string;
  maxC: number;
  minC: number;
  description: string;
  icon: string;
}

/** 当前天气（后端按坐标换算最近城市） */
export interface WeatherView {
  city: string;
  region: string;
  latitude: number;
  longitude: number;
  temperature: number;
  feelsLike: number;
  humidity: number;
  windSpeed: number;
  windDir: string;
  description: string;
  icon: string;
  observedAt: string;
  daily: WeatherDaily[];
}

export interface Coords {
  lat: number;
  lon: number;
}

const COORDS_KEY = 'blog_weather_coords';

/** 读取上次定位结果，避免每次进站都请求定位权限 */
export function cachedCoords(): Coords | null {
  try {
    const raw = localStorage.getItem(COORDS_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Coords;
    if (typeof parsed.lat === 'number' && typeof parsed.lon === 'number') return parsed;
  } catch {
    // 存储损坏按未定位处理
  }
  return null;
}

export function rememberCoords(coords: Coords) {
  try {
    localStorage.setItem(COORDS_KEY, JSON.stringify(coords));
  } catch {
    // 隐私模式下忽略
  }
}

/**
 * 浏览器定位：带超时，任何失败（拒绝授权 / 不支持 / 超时）都返回 null，
 * 由调用方回退到默认城市，绝不阻塞顶栏渲染。
 */
export function locate(timeout = 4000): Promise<Coords | null> {
  return new Promise((resolve) => {
    if (typeof navigator === 'undefined' || !navigator.geolocation) {
      resolve(null);
      return;
    }
    let settled = false;
    const finish = (value: Coords | null) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      resolve(value);
    };
    const timer = window.setTimeout(() => finish(null), timeout + 200);
    navigator.geolocation.getCurrentPosition(
      (pos) =>
        finish({
          lat: Number(pos.coords.latitude.toFixed(4)),
          lon: Number(pos.coords.longitude.toFixed(4))
        }),
      () => finish(null),
      { timeout, maximumAge: 10 * 60_000, enableHighAccuracy: false }
    );
  });
}

/** 拉取天气：传坐标走定位，不传则由后端按默认城市返回 */
export function fetchWeather(coords?: Coords | null): Promise<WeatherView> {
  const query = coords ? `?lat=${coords.lat}&lon=${coords.lon}` : '';
  return call<WeatherView>(`/blog/v1/weather${query}`);
}
