import type { InjectionKey } from 'vue';

export type AdminModule =
  | 'overview'
  | 'articles'
  | 'interaction'
  | 'music'
  | 'playlists'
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
  url: string;
  coverUrl: string;
  sizeBytes: number;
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
  pendingArticles: number;
  pendingMusic: number;
  hiddenMoments: number;
  hiddenComments: number;
  hiddenBarrages: number;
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
