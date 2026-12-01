/**
 * 地理编码：把「店名 / 地址」这类文字直接换成坐标，免去在地图上手动点选。
 * 高德优先（Geocoder 精确地址 + PlaceSearch 口语化 POI 搜索），腾讯兜底。
 * 走的是各家的 JS API 插件，复用现有前端 Key，无需再申请 Web 服务 Key。
 */
import { loadAmap, loadTmap, resolveProvider } from './mapProvider';

export interface GeoCandidate {
  name: string;
  address: string;
  latitude: number;
  longitude: number;
}

export function geocodeEnabled(): boolean {
  return resolveProvider().kind !== 'none';
}

/* ---------- 高德 ---------- */

async function amapSdk(): Promise<any> {
  const info = resolveProvider();
  const AMap = await loadAmap(info.key, info.securityCode);
  await new Promise<void>((resolve, reject) => {
    try {
      AMap.plugin(['AMap.Geocoder', 'AMap.PlaceSearch'], () => resolve());
    } catch (e) {
      reject(e instanceof Error ? e : new Error('地图插件加载失败'));
    }
  });
  return AMap;
}

function amapCandidate(poi: any, fallbackName: string): GeoCandidate {
  return {
    name: poi?.name || fallbackName,
    address: poi?.address || '',
    latitude: Number(poi?.location?.lat),
    longitude: Number(poi?.location?.lng)
  };
}

async function amapSearch(keyword: string, city: string): Promise<GeoCandidate[]> {
  const AMap = await amapSdk();
  return new Promise((resolve, reject) => {
    const search = new AMap.PlaceSearch({
      city: city || '',
      citylimit: Boolean(city),
      pageSize: 10,
      extensions: 'base'
    });
    search.search(keyword, (status: string, result: any) => {
      if (status === 'no_data') {
        resolve([]);
        return;
      }
      if (status !== 'complete') {
        reject(new Error(result?.info && result.info !== 'OK' ? result.info : '地点搜索失败'));
        return;
      }
      const pois = result?.poiList?.pois ?? [];
      resolve(
        pois
          .map((poi: any) => amapCandidate(poi, keyword))
          .filter((item: GeoCandidate) => Number.isFinite(item.latitude) && Number.isFinite(item.longitude))
      );
    });
  });
}

async function amapGeocode(address: string, city: string): Promise<GeoCandidate | null> {
  const AMap = await amapSdk();
  return new Promise((resolve) => {
    const geocoder = new AMap.Geocoder({ city: city || '' });
    geocoder.getLocation(address, (status: string, result: any) => {
      const geo = status === 'complete' ? result?.geocodes?.[0] : null;
      if (!geo) {
        resolve(null);
        return;
      }
      const latitude = Number(geo.location?.lat);
      const longitude = Number(geo.location?.lng);
      if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) {
        resolve(null);
        return;
      }
      const formatted = geo.formattedAddress || address;
      // 带了城市却解析到外地的同名店：丢弃，交给下面的 POI 搜索按城市再找
      if (city && !formatted.includes(city)) {
        resolve(null);
        return;
      }
      resolve({ name: formatted, address: formatted, latitude, longitude });
    });
  });
}

async function amapReverse(latitude: number, longitude: number): Promise<string> {
  const AMap = await amapSdk();
  return new Promise((resolve) => {
    const geocoder = new AMap.Geocoder();
    geocoder.getAddress([longitude, latitude], (status: string, result: any) => {
      resolve(status === 'complete' ? result?.regeocode?.formattedAddress ?? '' : '');
    });
  });
}

/* ---------- 腾讯兜底 ---------- */

async function tmapSearch(keyword: string, city: string): Promise<GeoCandidate[]> {
  const info = resolveProvider();
  const TMap = await loadTmap(info.key);
  const service = new TMap.service.Search({ pageSize: 10 });
  const result = await service.search({
    keyword,
    boundary: city ? `region(${city},0)` : undefined
  });
  const list = Array.isArray(result?.data) ? result.data : [];
  return list
    .map((item: any) => ({
      name: item?.title || keyword,
      address: item?.address || '',
      latitude: Number(item?.location?.lat),
      longitude: Number(item?.location?.lng)
    }))
    .filter((item: GeoCandidate) => Number.isFinite(item.latitude) && Number.isFinite(item.longitude));
}

async function tmapGeocode(address: string, city: string): Promise<GeoCandidate | null> {
  const info = resolveProvider();
  const TMap = await loadTmap(info.key);
  const service = new TMap.service.Geocoder();
  const result = await service.getLocation({ address, region: city || undefined });
  const location = result?.result?.location;
  if (!location) return null;
  const latitude = Number(location.lat);
  const longitude = Number(location.lng);
  if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) return null;
  const formatted = result?.result?.formatted_addresses?.recommend || address;
  return { name: formatted, address: formatted, latitude, longitude };
}

async function tmapReverse(latitude: number, longitude: number): Promise<string> {
  const info = resolveProvider();
  const TMap = await loadTmap(info.key);
  const service = new TMap.service.Geocoder();
  const result = await service.getAddress({ location: new TMap.LatLng(latitude, longitude) });
  return result?.result?.address ?? '';
}

/* ---------- 统一入口 ---------- */

/** 关键词搜索（店名、商场名、口语化地址都行） */
export async function searchPlaces(keyword: string, city = ''): Promise<GeoCandidate[]> {
  const word = keyword.trim();
  if (!word || !geocodeEnabled()) return [];
  return resolveProvider().kind === 'amap' ? amapSearch(word, city) : tmapSearch(word, city);
}

/** 文字地址 → 坐标：先按标准地址解析，解析不出退回 POI 搜索 */
export async function geocodeAddress(address: string, city = ''): Promise<GeoCandidate | null> {
  const word = address.trim();
  if (!word || !geocodeEnabled()) return null;
  const exact = resolveProvider().kind === 'amap' ? await amapGeocode(word, city) : await tmapGeocode(word, city);
  if (exact) return exact;
  const list = await searchPlaces(word, city);
  return list[0] ?? null;
}

/** 坐标 → 文字地址（点选地图后回填） */
export async function reverseGeocode(latitude: number, longitude: number): Promise<string> {
  if (!geocodeEnabled()) return '';
  try {
    return resolveProvider().kind === 'amap'
      ? await amapReverse(latitude, longitude)
      : await tmapReverse(latitude, longitude);
  } catch {
    return '';
  }
}
