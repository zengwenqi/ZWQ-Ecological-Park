import { call } from './auth';

/** 味觉记录：好店 / 踩雷 / 待打卡 */
export type FoodVerdict = 'good' | 'bad';
export type FoodVisibility = 'public' | 'private';
export type FoodMediaType = 'image' | 'video';

export interface FoodMedia {
  type: FoodMediaType;
  url: string;
}

export interface FoodSpot {
  id: string;
  name: string;
  address: string;
  city: string;
  latitude: number | null;
  longitude: number | null;
  category: string;
  pricePerPerson: number | null;
}

export interface FoodCheckin {
  id: string;
  spot: FoodSpot;
  verdict: FoodVerdict;
  rating: number | null;
  content: string;
  media: FoodMedia[];
  visibility: FoodVisibility;
  likeCount: number;
  wantCount: number;
  viewCount?: number;
  liked: boolean;
  wanted: boolean;
  mine: boolean;
  authorName: string;
  authorAvatar: string;
  createdAt: string;
  /** 这条记录是否把「待打卡」里的同一家店转正（仅发布接口返回） */
  fromWant?: boolean;
}

export interface FoodPage {
  total: number;
  page: number;
  size: number;
  items: FoodCheckin[];
}

export interface FoodWant {
  id: string;
  spot: FoodSpot;
  sourceCheckinId: string | null;
  sourceAuthor: string;
  note: string;
  createdAt: string;
}

export interface FoodStats {
  spotCount: number;
  goodCount: number;
  badCount: number;
  wantCount: number;
  mineGood: number;
  mineBad: number;
  mineWant: number;
}

/** 城市聚合：广场顶部的城市筛选 */
export interface FoodCity {
  city: string;
  count: number;
  spotCount: number;
}

/** 店铺总览：同一家店的公开打卡聚合，地图与店铺榜共用 */
export interface FoodSpotSummary {
  id: string;
  name: string;
  address: string;
  city: string;
  latitude: number | null;
  longitude: number | null;
  category: string;
  pricePerPerson: number | null;
  goodCount: number;
  badCount: number;
  checkinCount: number;
  avgRating: number | null;
  coverUrl: string;
  coverType: string;
  lastVerdict: string;
  lastAt: string | null;
}

/** 相册条目：一张图或一段视频 */
export interface FoodAlbumItem {
  checkinId: string;
  type: FoodMediaType;
  url: string;
  spotId: string;
  spotName: string;
  city: string;
  category: string;
  verdict: FoodVerdict;
  visibility: FoodVisibility;
  createdAt: string;
}

export interface FoodAlbumPage {
  total: number;
  page: number;
  size: number;
  items: FoodAlbumItem[];
}

export interface FoodSpotInput {
  id?: string;
  name: string;
  address?: string;
  city?: string;
  latitude?: number | null;
  longitude?: number | null;
  category?: string;
  pricePerPerson?: number | null;
}

export interface FoodCheckinPayload {
  spot: FoodSpotInput;
  verdict: FoodVerdict;
  rating: number | null;
  content: string;
  media: FoodMedia[];
  visibility: FoodVisibility;
}

export const FOOD_CATEGORIES = ['火锅', '烧烤', '日料', '咖啡', '甜品', '面馆', '小吃', '家常菜'];

export function verdictLabel(verdict: FoodVerdict): string {
  return verdict === 'good' ? '值得再来' : '踩雷了';
}

export function priceText(value: number | null): string {
  return value && value > 0 ? `人均 ¥${value}` : '';
}

export function timeAgo(value: string): string {
  const time = new Date(value).getTime();
  if (Number.isNaN(time)) return '';
  const diff = Date.now() - time;
  const minute = 60_000;
  if (diff < minute) return '刚刚';
  if (diff < 60 * minute) return `${Math.floor(diff / minute)} 分钟前`;
  if (diff < 24 * 60 * minute) return `${Math.floor(diff / (60 * minute))} 小时前`;
  if (diff < 30 * 24 * 60 * minute) return `${Math.floor(diff / (24 * 60 * minute))} 天前`;
  return new Date(time).toLocaleDateString('zh-CN');
}

export function fetchFoodFeed(
  verdict: FoodVerdict | 'all',
  page = 1,
  size = 12,
  city = '',
  sort: 'latest' | 'hot' = 'latest'
): Promise<FoodPage> {
  const query = new URLSearchParams({ page: String(page), size: String(size) });
  if (verdict !== 'all') query.set('verdict', verdict);
  if (city) query.set('city', city);
  if (sort === 'hot') query.set('sort', 'hot');
  return call<FoodPage>(`/blog/v1/food/feed?${query.toString()}`);
}

export function fetchFoodCities(): Promise<FoodCity[]> {
  return call<FoodCity[]>('/blog/v1/food/cities');
}

/** 打卡详情：后端顺带把阅读量 +1，返回最新计数与点赞态 */
export function fetchCheckinDetail(id: string): Promise<FoodCheckin> {
  return call<FoodCheckin>(`/blog/v1/food/checkins/${encodeURIComponent(id)}`);
}

export function fetchSpotOverview(city = '', keyword = ''): Promise<FoodSpotSummary[]> {
  const query = new URLSearchParams();
  if (city) query.set('city', city);
  if (keyword) query.set('keyword', keyword);
  const suffix = query.toString();
  return call<FoodSpotSummary[]>(`/blog/v1/food/spots${suffix ? `?${suffix}` : ''}`);
}

export function fetchSpotCheckins(spotId: string): Promise<FoodCheckin[]> {
  return call<FoodCheckin[]>(`/blog/v1/food/spots/${encodeURIComponent(spotId)}/checkins`);
}

export function fetchFoodAlbum(type: FoodMediaType | 'all', page = 1, size = 60): Promise<FoodAlbumPage> {
  const query = new URLSearchParams({ page: String(page), size: String(size) });
  if (type !== 'all') query.set('type', type);
  return call<FoodAlbumPage>(`/blog/v1/me/food/album?${query.toString()}`);
}

export function fetchFoodStats(): Promise<FoodStats> {
  return call<FoodStats>('/blog/v1/food/stats');
}

export function fetchMyCheckins(verdict: FoodVerdict | 'all', page = 1, size = 30): Promise<FoodPage> {
  const query = new URLSearchParams({ page: String(page), size: String(size) });
  if (verdict !== 'all') query.set('verdict', verdict);
  return call<FoodPage>(`/blog/v1/me/food/checkins?${query.toString()}`);
}

export function fetchWants(): Promise<FoodWant[]> {
  return call<FoodWant[]>('/blog/v1/me/food/wants');
}

export function createCheckin(payload: FoodCheckinPayload): Promise<FoodCheckin> {
  return call<FoodCheckin>('/blog/v1/food/checkins', { method: 'POST', body: JSON.stringify(payload) });
}

export function updateCheckin(id: string, payload: FoodCheckinPayload): Promise<FoodCheckin> {
  return call<FoodCheckin>(`/blog/v1/food/checkins/${id}`, { method: 'PATCH', body: JSON.stringify(payload) });
}

export function deleteCheckin(id: string): Promise<void> {
  return call<void>(`/blog/v1/food/checkins/${id}`, { method: 'DELETE' });
}

export function likeCheckin(id: string): Promise<{ likeCount: number; liked: boolean }> {
  return call(`/blog/v1/food/checkins/${id}/like`, { method: 'POST' });
}

export function unlikeCheckin(id: string): Promise<{ likeCount: number; liked: boolean }> {
  return call(`/blog/v1/food/checkins/${id}/like`, { method: 'DELETE' });
}

export function addWant(payload: { checkinId?: string; spotId?: string; note?: string }): Promise<FoodWant> {
  return call<FoodWant>('/blog/v1/me/food/wants', { method: 'POST', body: JSON.stringify(payload) });
}

export function removeWant(id: string): Promise<void> {
  return call<void>(`/blog/v1/me/food/wants/${id}`, { method: 'DELETE' });
}

/** 上传图片或视频，返回可直接引用的地址 */
export async function uploadFoodMedia(file: File): Promise<FoodMedia> {
  const body = new FormData();
  body.append('file', file);
  const result = await call<{ url: string }>('/blog/v1/food/media', { method: 'POST', body });
  return { type: file.type.startsWith('video') ? 'video' : 'image', url: result.url };
}
