/**
 * 站内背景（壁纸）公共配置。
 *
 * 背景按「场景」独立生效：global / home / wall / moments / reading / music / about / space。
 * 某场景没有单独配置时，后端自动回退到 global 全站默认；再没有则用本地默认图。
 * 视频只作氛围背景，永远由渲染层强制 muted。
 */
import { computed, ref } from 'vue';
import { API_BASE } from './api';

export const DEFAULT_WALLPAPER = '/images/arctic.jpg';
/** 留言墙默认走彩色樱花湖景，不再使用原来的黑白屋顶图 */
export const WALL_BG = '/images/hero.jpg';

export type WallpaperScene =
  | 'global'
  | 'home'
  | 'wall'
  | 'moments'
  | 'food'
  | 'reading'
  | 'music'
  | 'about'
  | 'space';

export type WallpaperTone = 'color' | 'mono';

export interface SceneOption {
  key: WallpaperScene;
  label: string;
  hint: string;
}

/** 后台与前台共用的场景清单，新增场景要同步后端 WallpaperService.SCENES */
export const SCENES: SceneOption[] = [
  { key: 'global', label: '全站默认', hint: '所有没有单独配置的页面都用它' },
  { key: 'home', label: '首页', hint: '首屏 hero 与最新文章区' },
  { key: 'wall', label: '留言墙', hint: '彩色氛围背景，弹幕飘在图上' },
  { key: 'moments', label: '动态', hint: '说说与打卡动态流' },
  { key: 'food', label: '食记', hint: '好店、踩雷与待打卡清单' },
  { key: 'reading', label: '阅读区', hint: '文章、归档、标签与搜索' },
  { key: 'music', label: '音乐', hint: '音乐页面与曲库入口' },
  { key: 'about', label: '关于', hint: '关于小站的自我介绍' },
  { key: 'space', label: '个人空间', hint: '个人中心、投稿与登录' }
];

const SCENE_KEYS = SCENES.map((item) => item.key);

export function normalizeScene(value?: string | null): WallpaperScene {
  const key = (value || '').trim();
  return SCENE_KEYS.includes(key as WallpaperScene) ? (key as WallpaperScene) : 'global';
}

export function sceneLabel(value?: string | null): string {
  return SCENES.find((item) => item.key === normalizeScene(value))?.label ?? '全站默认';
}

export interface Wallpaper {
  id: string;
  name: string;
  type: 'image' | 'video';
  scene: WallpaperScene;
  tone: WallpaperTone;
  edition: string;
  url: string;
  coverUrl: string;
  active: boolean;
  sizeBytes: number;
  createdAt: string;
}

/** 模块级缓存：每个场景只拉一次；后台改动后由 invalidateWallpaper 清空 */
export const wallpapers = ref<Partial<Record<WallpaperScene, Wallpaper>>>({});
export const wallpaperReady = ref(false);
/** 缓存失效版本号：WallpaperLayer 监听它，后台改配置后当前页面立即重新拉取 */
export const wallpaperVersion = ref(0);
const requested = new Set<WallpaperScene>();

/** 兼容旧调用：默认场景的当前背景 */
export const wallpaper = computed(() => wallpaperFor('global'));

/** 读取指定场景的生效背景，失败静默回退本地默认 */
export async function loadWallpaper(rawScene?: string | null): Promise<void> {
  const scene = normalizeScene(rawScene);
  if (requested.has(scene)) return;
  requested.add(scene);
  try {
    const res = await fetch(
      `${API_BASE}/blog/v1/wallpaper/current?scene=${encodeURIComponent(scene)}`
    );
    if (!res.ok) return;
    const body = await res.json().catch(() => ({}));
    if (body.code === 0 && body.data && body.data.url) {
      wallpapers.value[scene] = body.data as Wallpaper;
    }
  } catch {
    // 后端不可用时保持空，渲染层回退本地壁纸
  } finally {
    wallpaperReady.value = true;
  }
}

export function wallpaperFor(rawScene?: string | null): Wallpaper | null {
  return wallpapers.value[normalizeScene(rawScene)] ?? null;
}

/** 管理端改配置后调用：清空缓存并广播版本号，当前页面与后续路由都会重新拉取 */
export function invalidateWallpaper(): void {
  requested.clear();
  wallpapers.value = {};
  wallpaperReady.value = false;
  wallpaperVersion.value += 1;
}
