/**
 * 地图提供方统一封装：高德（AMap）优先，腾讯（TMap）兜底，都没配 key 则不加载底图。
 *
 * - 高德：VITE_AMAP_KEY（JS API key）；2021-12 之后申请的 key 需要安全密钥，
 *   配 VITE_AMAP_SECURITY_CODE 后自动注入 _AMapSecurityConfig。
 * - 腾讯：VITE_TMAP_KEY（Web端 JS API key）。
 * - 两家坐标系都是 GCJ-02，与库中存储的坐标一致，无需换算。
 * 合规白名单：腾讯/高德/百度/天地图（本项目只用这两家）。
 */

export type MapKind = 'amap' | 'tmap' | 'none';

export interface ProviderInfo {
  kind: MapKind;
  key: string;
  securityCode: string;
}

const AMAP_KEY = ((import.meta.env.VITE_AMAP_KEY as string | undefined) ?? '').trim();
const AMAP_SECURITY = ((import.meta.env.VITE_AMAP_SECURITY_CODE as string | undefined) ?? '').trim();
const TMAP_KEY = ((import.meta.env.VITE_TMAP_KEY as string | undefined) ?? '').trim();

export function resolveProvider(): ProviderInfo {
  if (AMAP_KEY) return { kind: 'amap', key: AMAP_KEY, securityCode: AMAP_SECURITY };
  if (TMAP_KEY) return { kind: 'tmap', key: TMAP_KEY, securityCode: '' };
  return { kind: 'none', key: '', securityCode: '' };
}

export function providerBadge(): string {
  const info = resolveProvider();
  if (info.kind === 'amap') return '高德地图 · GCJ-02';
  if (info.kind === 'tmap') return '腾讯地图 · GCJ-02';
  return '';
}

/* ---------- SDK 加载 ---------- */

let amapPromise: Promise<any> | null = null;
let tmapPromise: Promise<any> | null = null;

export function loadAmap(key: string, securityCode: string): Promise<any> {
  const existing = (window as any).AMap;
  if (existing) return Promise.resolve(existing);
  if (amapPromise) return amapPromise;
  amapPromise = new Promise((resolve, reject) => {
    if (securityCode) {
      (window as any)._AMapSecurityConfig = { securityJsCode: securityCode };
    }
    const script = document.createElement('script');
    script.src = `https://webapi.amap.com/maps?v=2.0&key=${encodeURIComponent(key)}`;
    script.async = true;
    script.onload = () => {
      const sdk = (window as any).AMap;
      if (sdk) resolve(sdk);
      else reject(new Error('高德地图初始化失败'));
    };
    script.onerror = () => reject(new Error('高德地图脚本加载失败，请检查 Key、安全密钥与域名白名单'));
    document.head.appendChild(script);
  });
  return amapPromise;
}

export function loadTmap(key: string): Promise<any> {
  const existing = (window as any).TMap;
  if (existing) return Promise.resolve(existing);
  if (tmapPromise) return tmapPromise;
  tmapPromise = new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = `https://map.qq.com/api/gljs?v=1.exp&key=${encodeURIComponent(key)}`;
    script.async = true;
    script.onload = () => ((window as any).TMap ? resolve((window as any).TMap) : reject(new Error('腾讯地图初始化失败')));
    script.onerror = () => reject(new Error('腾讯地图脚本加载失败，请检查 Key 与域名白名单'));
    document.head.appendChild(script);
  });
  return tmapPromise;
}

/* ---------- 统一地图接口：屏蔽两家 SDK 差异 ---------- */

export interface MarkerItem {
  id: string;
  lat: number;
  lng: number;
}

export interface UniformMap {
  kind: 'amap' | 'tmap';
  setCenter(lat: number, lng: number): void;
  setZoom(zoom: number): void;
  getZoom(): number;
  /** 多点标记（星图/选点共用）：整体替换 */
  setMarkers(items: MarkerItem[]): void;
  /** 单点标记（选点器用） */
  setMarker(lat: number | null, lng: number | null): void;
  onMapClick(handler: (lat: number, lng: number) => void): void;
  onMarkerClick(handler: (id: string) => void): void;
  destroy(): void;
}

export interface CreateMapOptions {
  center: { lat: number; lng: number };
  zoom: number;
}

const PIN_SVG =
  'data:image/svg+xml,' +
  encodeURIComponent(
    '<svg xmlns="http://www.w3.org/2000/svg" width="26" height="34" viewBox="0 0 26 34">' +
      '<path d="M13 33S2 21.2 2 12.8A11 11 0 0 1 24 12.8C24 21.2 13 33 13 33z" fill="#c05c36" stroke="#ffffff" stroke-width="1.6"/>' +
      '<circle cx="13" cy="12.4" r="3.6" fill="#fff"/></svg>'
  );

export async function createMap(el: HTMLElement, options: CreateMapOptions): Promise<UniformMap> {
  const info = resolveProvider();
  if (info.kind === 'amap') return createAmapMap(el, options, info);
  return createTmapMap(el, options, info);
}

async function createAmapMap(el: HTMLElement, options: CreateMapOptions, info: ProviderInfo): Promise<UniformMap> {
  const AMap = await loadAmap(info.key, info.securityCode);
  const map = new AMap.Map(el, {
    zoom: options.zoom,
    center: [options.center.lng, options.center.lat],
    viewMode: '2D'
  });
  let markers: any[] = [];
  let markerClick: ((id: string) => void) | null = null;
  let mapClick: ((lat: number, lng: number) => void) | null = null;

  const icon = new AMap.Icon({
    image: PIN_SVG,
    size: new AMap.Size(26, 34),
    imageSize: new AMap.Size(26, 34)
  });

  function rebuild(items: MarkerItem[]) {
    if (markers.length) map.remove(markers);
    markers = items.map((item) => {
      const marker = new AMap.Marker({
        map,
        position: [item.lng, item.lat],
        icon,
        offset: new AMap.Pixel(-13, -33),
        extData: item.id
      });
      marker.on('click', () => markerClick?.(String(item.id)));
      return marker;
    });
  }

  map.on('click', (event: any) => {
    const lnglat = event?.lnglat;
    if (!lnglat || !mapClick) return;
    const lat = typeof lnglat.lat === 'function' ? lnglat.lat() : lnglat.lat;
    const lng = typeof lnglat.lng === 'function' ? lnglat.lng() : lnglat.lng;
    mapClick(lat, lng);
  });

  return {
    kind: 'amap',
    setCenter(lat, lng) {
      map.setCenter([lng, lat]);
    },
    setZoom(zoom) {
      map.setZoom(zoom);
    },
    getZoom() {
      return map.getZoom() ?? 12;
    },
    setMarkers(items) {
      rebuild(items);
    },
    setMarker(lat, lng) {
      if (lat == null || lng == null) {
        if (markers.length) map.remove(markers);
        markers = [];
        return;
      }
      rebuild([{ id: 'pick', lat, lng }]);
    },
    onMapClick(handler) {
      mapClick = handler;
    },
    onMarkerClick(handler) {
      markerClick = handler;
    },
    destroy() {
      map.destroy?.();
    }
  };
}

async function createTmapMap(el: HTMLElement, options: CreateMapOptions, info: ProviderInfo): Promise<UniformMap> {
  const TMap = await loadTmap(info.key);
  const map = new TMap.Map(el, {
    zoom: options.zoom,
    center: new TMap.LatLng(options.center.lat, options.center.lng),
    pitch: 0,
    viewMode: '2D',
    baseMap: { type: 'vector' }
  });
  let markerClick: ((id: string) => void) | null = null;

  const markers = new TMap.MultiMarker({
    map,
    styles: {
      pin: new TMap.MarkerStyle({ width: 26, height: 34, anchor: { x: 13, y: 33 }, src: PIN_SVG })
    },
    geometries: []
  });
  markers.on('click', (event: any) => {
    const id = event?.geometry?.id;
    if (id != null) markerClick?.(String(id));
  });

  return {
    kind: 'tmap',
    setCenter(lat, lng) {
      map.setCenter(new TMap.LatLng(lat, lng));
    },
    setZoom(zoom) {
      map.setZoom(zoom);
    },
    getZoom() {
      return map.getZoom?.() ?? 12;
    },
    setMarkers(items) {
      markers.setGeometries(
        items.map((item) => ({ id: item.id, styleId: 'pin', position: new TMap.LatLng(item.lat, item.lng) }))
      );
    },
    setMarker(lat, lng) {
      markers.setGeometries(
        lat == null || lng == null
          ? []
          : [{ id: 'pick', styleId: 'pin', position: new TMap.LatLng(lat, lng) }]
      );
    },
    onMapClick(handler) {
      map.on('click', (event: any) => {
        const latLng = event?.latLng;
        if (latLng) handler(latLng.lat, latLng.lng);
      });
    },
    onMarkerClick(handler) {
      markerClick = handler;
    },
    destroy() {
      map.destroy?.();
    }
  };
}
