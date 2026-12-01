import type { InjectionKey } from 'vue';

export type AdminModule =
  | 'overview'
  | 'articles'
  | 'about'
  | 'interaction'
  | 'music'
  | 'playlists'
  | 'food'
  | 'appearance'
  | 'checkins'
  | 'users';

/** 互动管理内的分页签：评论 / 弹幕 / 动态 */
export type InteractionTab = 'comments' | 'barrage' | 'moments';

export interface CommentRow {
  id: string;
  targetType: string;
  targetId: string;
  parentId: string | null;
  nickname: string;
  content: string;
  website: string | null;
  ip: string | null;
  status: number;
  createdAt: string;
}

export interface BarrageRow {
  id: string;
  nickname: string;
  content: string;
  color: string;
  status: number;
  createdAt: string;
}

export interface MomentRow {
  id: string;
  visitorId: string | null;
  content: string;
  images: string[];
  mood: string | null;
  status: number;
  createdAt: string;
}

export interface MusicRow {
  id: string;
  title: string;
  artist: string;
  category: string;
  url: string;
  coverUrl: string;
  sizeBytes: number;
  playCount: number;
  likeCount: number;
  status: number;
  ownerUserId: number | null;
  reviewNote: string;
  createdAt: string;
}

export interface CheckinRow {
  id: string;
  visitorId: string;
  nickname: string;
  checkinDate: string;
  streak: number;
  note: string | null;
  createdAt: string;
}

/** 文章概要：管理端列表与审核使用，不含正文 */
export interface ArticleRow {
  id: string;
  slug: string;
  title: string;
  description: string;
  type: string;
  tags: string[];
  cover: string;
  no: number | null;
  viewCount: number;
  likeCount: number;
  authorUserId: number | null;
  authorName: string;
  status: string;
  rejectReason: string;
  publishedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface ArticleDetail {
  article: ArticleRow;
  contentMd: string;
}

export interface ArticlePage {
  total: number;
  page: number;
  size: number;
  items: ArticleRow[];
}

/** 歌单管理行：含归属人与曲目数 */
export interface PlaylistRow {
  id: string;
  name: string;
  kind: string;
  description: string;
  visibility: number;
  ownerUserId: number;
  ownerName: string;
  trackCount: number;
  createdAt: string;
}

export interface PlaylistView {
  id: string;
  name: string;
  description: string;
  coverUrl: string;
  kind: string;
  visibility: number;
  trackCount: number;
  editable: boolean;
  ownerUserId: number | null;
  createdAt: string;
  updatedAt: string;
}

export interface PlaylistDetail {
  playlist: PlaylistView;
  tracks: MusicRow[];
}

/**
 * 站内背景条目：图片或视频。
 * scene 为使用场景，tone 为画面色调，edition 为期数/栏目，active 为该场景当前生效。
 */
export interface WallpaperRow {
  id: string;
  name: string;
  type: 'image' | 'video';
  scene: string;
  tone: 'color' | 'mono';
  edition: string;
  url: string;
  coverUrl: string;
  active: boolean;
  sizeBytes: number;
  createdAt: string;
}

/** 背景期数概览：一期里各场景的背景数量、生效数与预览图 */
export interface WallpaperEdition {
  name: string;
  total: number;
  activeCount: number;
  scenes: Record<string, number>;
  coverUrl: string;
  createdAt: string;
}

export interface StatsView {
  moments: number;
  comments: number;
  barrages: number;
  likes: number;
  checkins: number;
  musicTracks: number;
  follows: number;
  articles: number;
  playlists: number;
  foodCheckins: number;
  pendingArticles: number;
  pendingMusic: number;
  hiddenMoments: number;
  hiddenComments: number;
  hiddenBarrages: number;
}

/** 食记管理行：公共与私有打卡统一查看 */
export interface FoodRow {
  id: string;
  spotId: string;
  spotName: string;
  city: string;
  verdict: string;
  rating: number | null;
  content: string;
  authorName: string;
  visibility: string;
  likeCount: number;
  viewCount: number;
  createdAt: string;
}

/** 概览可视化数据：近 7 日趋势 + 热门榜单 + 内容构成 */
export interface ChartsView {
  daily: { date: string; articles: number; musicTracks: number; moments: number; foodCheckins: number }[];
  topArticles: { id: string; slug: string; title: string; viewCount: number; likeCount: number }[];
  topMusic: { id: string; title: string; artist: string; playCount: number; likeCount: number }[];
  topFood: { id: string; spotName: string; authorName: string; verdict: string; likeCount: number; viewCount: number }[];
  composition: {
    moments: number;
    comments: number;
    barrages: number;
    articles: number;
    musicTracks: number;
    playlists: number;
    foodCheckins: number;
  };
}

export interface AdminPage<T> {
  total: number;
  page: number;
  size: number;
  items: T[];
}

export type NotifyKind = 'ok' | 'err';

export type NotifyFn = (kind: NotifyKind, text: string) => void;

export const NOTIFY_KEY: InjectionKey<NotifyFn> = Symbol('adminNotify');
