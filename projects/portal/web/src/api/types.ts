export interface Cta {
  label: string;
  href: string;
}

/** 解析后的图片尺寸候选，服务端按资产变体生成 */
export interface MediaSrc {
  url: string;
  width: number;
  format: string | null;
}

export interface MediaFocal {
  x: number;
  y: number;
}

/**
 * 内容中的媒体引用：asset 为资产 ID，url 为服务端解析后的地址。
 * 后台保存时只写 asset 与展示语义，公开接口会补全 srcset / 宽高 / 主色。
 */
export interface MediaRef {
  asset?: string | null;
  url?: string | null;
  alt?: string | null;
  caption?: string | null;
  credit?: string | null;
  focal?: MediaFocal | null;
  ratio?: string | null;
  decorative?: boolean | null;
  kind?: 'image' | 'video' | null;
  srcset?: MediaSrc[] | null;
  width?: number | null;
  height?: number | null;
  dominant?: string | null;
  blurhash?: string | null;
}

export type StoryBlockType =
  | 'text'
  | 'image'
  | 'imageText'
  | 'gallery'
  | 'video'
  | 'quote'
  | 'stats'
  | 'cta'
  | 'divider';

export interface StoryStat {
  value: string;
  label: string;
}

export interface StoryBlock {
  id?: string | null;
  type: StoryBlockType;
  title?: string | null;
  text?: string | null;
  media?: MediaRef | null;
  items?: MediaRef[];
  layout?: 'contained' | 'full' | 'left' | 'right' | 'grid' | 'carousel' | null;
  tone?: 'normal' | 'muted' | 'accent' | null;
  stats?: StoryStat[];
  url?: string | null;
  source?: string | null;
}

export interface SiteInfo {
  name: string;
  owner: string;
  title: string;
  description: string;
  logo?: MediaRef | null;
  ogImage?: MediaRef | null;
  favicon?: MediaRef | null;
}

export interface Hero {
  eyebrow: string;
  title: string;
  subtitle: string;
  primaryCta: Cta | null;
  secondaryCta: Cta | null;
  image?: MediaRef | null;
  portrait?: MediaRef | null;
  imageLayout?: 'split' | 'backdrop' | 'none' | null;
}

export interface Now {
  status: string;
  main: string;
  recent: string;
  next: string;
  updatedAt: string;
  image?: MediaRef | null;
}

export interface StackGroup {
  group: string;
  items: string[];
}

export interface TimelineItem {
  date: string;
  title: string;
  description: string | null;
  type: string | null;
}

export interface ContactItem {
  label: string;
  value: string;
  href: string;
}

export interface SiteData {
  site: SiteInfo;
  hero: Hero;
  now: Now | null;
  stack: StackGroup[];
  timeline: TimelineItem[];
  contact: ContactItem[];
  aboutMarkdown: string;
  story: StoryBlock[];
}

export interface ProjectLink {
  label: string;
  url: string;
}

export type ProjectStatus = 'active' | 'wip' | 'archived' | 'planned';

export interface GalleryItem {
  media: MediaRef | null;
  caption?: string | null;
  credit?: string | null;
  layout?: string | null;
}

export interface Project {
  id: string;
  name: string;
  tagline: string;
  description: string | null;
  kind: 'work' | 'infra';
  status: ProjectStatus;
  url: string;
  repo: string | null;
  docs: string | null;
  year: number;
  stack: string[];
  accent: string;
  cover: MediaRef | null;
  featured: boolean;
  order: number;
  sso: boolean;
  links: ProjectLink[];
  gallery: GalleryItem[];
  story: StoryBlock[];
}

/** 后台读写用的原始清单，字段可空 */
export interface ProjectManifest {
  id: string;
  name: string;
  tagline: string;
  description: string | null;
  kind: 'work' | 'infra' | null;
  status: ProjectStatus | null;
  url: string;
  repo: string | null;
  docs: string | null;
  year: number | null;
  stack: string[] | null;
  accent: string;
  cover: MediaRef | null;
  featured: boolean | null;
  order: number | null;
  sso: boolean | null;
  hidden: boolean | null;
  links: ProjectLink[] | null;
  gallery: GalleryItem[] | null;
  story: StoryBlock[] | null;
}

export interface MediaOriginal {
  key: string;
  filename: string;
  contentType: string;
  bytes: number;
  width: number | null;
  height: number | null;
  sha256: string | null;
  uploadedAt: string;
  uploadedBy: string | null;
  source: string | null;
}

export interface MediaMeta {
  title: string;
  alt: string;
  caption: string | null;
  credit: string | null;
  license: string | null;
  tags: string[];
  collectionId: string | null;
  focal: MediaFocal | null;
  dominant: string | null;
  blurhash: string | null;
}

export interface MediaVariant {
  preset: string;
  key: string;
  width: number;
  height: number;
  format: string;
  bytes: number;
}

export interface MediaAsset {
  id: string;
  status: 'active' | 'trashed' | 'processing' | string;
  kind: 'image' | 'video' | string;
  original: MediaOriginal;
  meta: MediaMeta;
  variants: MediaVariant[];
  video?: { durationMs: number | null; posterAssetId: string | null; hasAudio: boolean | null } | null;
  warnings: string[];
  trashedAt?: string | null;
}

export interface MediaCollection {
  id: string;
  name: string;
  order: number;
  createdAt: string;
}

export interface MediaUsage {
  scope: 'site' | 'project';
  targetId: string;
  label: string;
  path: string;
}

export interface MediaPage {
  total: number;
  page: number;
  size: number;
  items: MediaAsset[];
}

export interface AdminUser {
  authenticated: boolean;
  username: string | null;
  nickname: string | null;
  avatar: string | null;
  role: string | null;
  source: 'local' | 'sso' | null;
}

export interface AdminOverview {
  storage: string;
  dataDir: string;
  siteFile: string;
  projectsDir: string;
  projectCount: number;
  hiddenCount: number;
  galleryCount: number;
  warnings: string[];
}

export interface ProjectsPage {
  total: number;
  items: Project[];
}

export interface WritingItem {
  id: string;
  slug: string;
  title: string;
  description: string | null;
  tags: string[];
  publishedAt: string | null;
  viewCount: number;
  url: string;
}

export interface WritingPage {
  total: number;
  page: number;
  size: number;
  items: WritingItem[];
  source: 'live' | 'cache' | 'stale' | 'snapshot';
  stale: boolean;
  fetchedAt: string | null;
}

export interface AuthUser {
  sub: string;
  username: string;
  nickname: string;
  avatar: string | null;
  role: string;
}

export interface AuthMe {
  authenticated: boolean;
  user: AuthUser | null;
}
