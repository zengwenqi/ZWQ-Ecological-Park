import { computed, ref } from 'vue';
import { API_BASE } from '@/lib/api';

/**
 * 全局播放器单例。
 *
 * 音频元素挂在模块作用域（并以 window 兜底复用），Astro ClientRouter 切换页面时
 * 模块与 <audio> 都不会被销毁，因此音乐可以跨页连续播放。
 */
export interface Track {
  id: string;
  title: string;
  artist: string;
  url: string;
  coverUrl: string;
  /** 栏目分类：chinese/japanese/korean/western/anime/pure/other */
  category?: string;
  /** 上架时间（ISO 字符串），广场「新歌速递」排序用 */
  createdAt?: string;
  /** 播放量/点赞量：广场榜单排序与展示用 */
  playCount?: number;
  likeCount?: number;
}

export interface PlaybackQueue {
  name: string;
  tracks: Track[];
  /** system=公开默认歌单，liked=我喜欢，custom=自建 */
  kind: 'system' | 'liked' | 'custom';
  id?: string;
}

const STORAGE_KEY = 'blog_player_state';
const DEFAULT_NAME = '默认歌单';

export const queueName = ref(DEFAULT_NAME);
export const queueKind = ref<PlaybackQueue['kind']>('system');
export const queueId = ref<string | undefined>(undefined);
export const queue = ref<Track[]>([]);
export const index = ref(0);
export const playing = ref(false);
export const position = ref(0);
export const duration = ref(0);
export const volume = ref(0.8);
export const muted = ref(false);
export const expanded = ref(false);
export const loading = ref(false);
export const failed = ref(false);
/** 随机播放：next 时从队列随机挑一首（避开当前曲） */
export const shuffle = ref(false);
/** 循环模式：all=列表循环（默认），one=单曲循环 */
export const repeatMode = ref<'all' | 'one'>('all');

export const current = computed<Track | null>(() => queue.value[index.value] ?? null);
export const progress = computed(() => (duration.value > 0 ? position.value / duration.value : 0));

let audio: HTMLAudioElement | null = null;
let restored = false;
let lastSave = 0;

/** 已上报播放的曲目：会话内去重，暂停续播不重复计数 */
const reportedPlays = new Set<string>();

/** 播放上报：起播时打点（fire-and-forget，失败静默） */
function reportPlay() {
  const track = current.value;
  if (!track || reportedPlays.has(track.id)) return;
  reportedPlays.add(track.id);
  fetch(`${API_BASE}/blog/v1/music/${encodeURIComponent(track.id)}/play`, { method: 'POST' }).catch(() => {
    /* 打点失败忽略 */
  });
}

declare global {
  interface Window {
    __blogAudio?: HTMLAudioElement;
  }
}

/** 绑定一次媒体事件，保证模块被重建时不会重复监听 */
function ensureAudio(): HTMLAudioElement {
  if (audio) return audio;
  if (typeof window === 'undefined') {
    throw new Error('播放器只能在浏览器中使用');
  }
  const reused = window.__blogAudio;
  audio = reused instanceof HTMLAudioElement ? reused : new Audio();
  window.__blogAudio = audio;
  if (!audio.dataset.blogBound) {
    audio.dataset.blogBound = '1';
    audio.preload = 'metadata';
    audio.volume = volume.value;
    audio.addEventListener('play', () => {
      playing.value = true;
      reportPlay();
    });
    audio.addEventListener('pause', () => {
      playing.value = false;
    });
    audio.addEventListener('timeupdate', () => {
      position.value = audio?.currentTime ?? 0;
      saveThrottled();
    });
    audio.addEventListener('loadedmetadata', () => {
      duration.value = Number.isFinite(audio?.duration) ? (audio?.duration ?? 0) : 0;
      if (pendingSeek != null) {
        audio!.currentTime = pendingSeek;
        pendingSeek = null;
      }
    });
    audio.addEventListener('ended', () => handleTrackEnd());
    audio.addEventListener('error', () => {
      // 切歌途中的短暂 error 不打断队列，交给下一次点击重试
      playing.value = false;
    });
  }
  return audio;
}

let pendingSeek: number | null = null;

function saveThrottled() {
  const now = Date.now();
  if (now - lastSave < 1500) return;
  lastSave = now;
  save();
}

/** 曲目播完后的分发：单曲循环重播当前曲，否则按随机/顺序走下一首 */
function handleTrackEnd() {
  if (repeatMode.value === 'one') {
    const el = ensureAudio();
    el.currentTime = 0;
    position.value = 0;
    void play();
    return;
  }
  next(true);
}

export function save() {
  if (typeof localStorage === 'undefined') return;
  try {
    localStorage.setItem(
      STORAGE_KEY,
      JSON.stringify({
        name: queueName.value,
        kind: queueKind.value,
        id: queueId.value,
        tracks: queue.value,
        index: index.value,
        // 只恢复进度，不自动播放
        position: position.value,
        volume: volume.value,
        shuffle: shuffle.value,
        repeatMode: repeatMode.value
      })
    );
  } catch {
    // 存储配额或隐私模式下静默失败
  }
}

/** 从音频元素同步一次真实状态（模块被重建或页面恢复时使用） */
export function syncFromAudio() {
  const el = ensureAudio();
  playing.value = !el.paused;
  if (!Number.isNaN(el.currentTime)) position.value = el.currentTime;
  if (Number.isFinite(el.duration)) duration.value = el.duration;
  volume.value = el.volume;
  muted.value = el.muted;
}

/** 恢复上次队列与进度；不自动播放，符合浏览器自动播放策略 */
export function restore() {
  if (restored || typeof localStorage === 'undefined') return;
  restored = true;
  volume.value = 0.8;
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return;
    const data = JSON.parse(raw) as {
      name?: string;
      kind?: PlaybackQueue['kind'];
      id?: string;
      tracks?: Track[];
      index?: number;
      position?: number;
      volume?: number;
      shuffle?: boolean;
      repeatMode?: 'all' | 'one';
    };
    if (Array.isArray(data.tracks) && data.tracks.length) {
      queue.value = data.tracks.filter((track) => track && track.url);
      queueName.value = data.name || DEFAULT_NAME;
      queueKind.value = data.kind === 'liked' || data.kind === 'custom' ? data.kind : 'system';
      queueId.value = data.id;
      index.value = Math.min(Math.max(0, data.index ?? 0), queue.value.length - 1);
      const el = ensureAudio();
      el.src = queue.value[index.value].url;
      pendingSeek = Math.max(0, data.position ?? 0);
      if (Number.isFinite(data.volume)) {
        volume.value = data.volume as number;
        el.volume = volume.value;
      }
      shuffle.value = data.shuffle === true;
      repeatMode.value = data.repeatMode === 'one' ? 'one' : 'all';
    }
  } catch {
    // 恢复失败时忽略，保持空白播放器
  }
}

/** 拉取公开曲库；默认歌单在首次进入时自动装载 */
export async function loadLibrary(force = false) {
  if (!force && queueKind.value === 'system' && queue.value.length) return;
  loading.value = true;
  failed.value = false;
  try {
    const res = await fetch(`${API_BASE}/blog/v1/music`);
    const body = await res.json().catch(() => ({}));
    if (!res.ok || body.code !== 0) {
      throw new Error(body.message || '曲库加载失败');
    }
    const tracks = ((body.data ?? []) as Track[]).filter((track) => track && track.url);
    setQueue({ name: DEFAULT_NAME, kind: 'system', tracks }, 0, false);
  } catch {
    failed.value = true;
  } finally {
    loading.value = false;
  }
}

/** 替换播放队列；autoplay 决定装载后是否立即播放 */
export function setQueue(next: PlaybackQueue, startIndex = 0, autoplay = true) {
  queue.value = next.tracks.filter((track) => track && track.url);
  queueName.value = next.name;
  queueKind.value = next.kind;
  queueId.value = next.id;
  if (!queue.value.length) {
    index.value = 0;
    pause();
    return;
  }
  index.value = Math.min(Math.max(0, startIndex), queue.value.length - 1);
  const el = ensureAudio();
  el.src = queue.value[index.value].url;
  position.value = 0;
  duration.value = 0;
  save();
  if (autoplay) void play();
}

export function select(index_: number, autoplay = true) {
  if (!queue.value.length) return;
  const target = Math.min(Math.max(0, index_), queue.value.length - 1);
  const el = ensureAudio();
  if (target === index.value) {
    if (autoplay) void play();
    return;
  }
  index.value = target;
  el.src = queue.value[target].url;
  position.value = 0;
  duration.value = 0;
  save();
  if (autoplay) void play();
}

export async function play() {
  if (!queue.value.length) {
    await loadLibrary();
    if (!queue.value.length) return;
  }
  const el = ensureAudio();
  if (!el.src && current.value) {
    el.src = current.value.url;
  }
  try {
    await el.play();
  } catch {
    playing.value = false;
  }
}

export function pause() {
  const el = ensureAudio();
  el.pause();
  playing.value = false;
  save();
}

export function toggle() {
  if (playing.value) pause();
  else void play();
}

export function next(autoplay = true) {
  if (queue.value.length <= 1) {
    const el = ensureAudio();
    el.currentTime = 0;
    position.value = 0;
    if (autoplay) void play();
    return;
  }
  // 随机模式：从其余曲目里随机挑一首，避免连播同一曲
  if (shuffle.value) {
    let target = index.value;
    while (target === index.value) {
      target = Math.floor(Math.random() * queue.value.length);
    }
    select(target, autoplay);
    return;
  }
  select((index.value + 1) % queue.value.length, autoplay);
}

export function prev() {
  if (!queue.value.length) return;
  const el = ensureAudio();
  // 播放超过 3 秒时先回到本曲开头，符合常见播放器习惯
  if (el.currentTime > 3) {
    el.currentTime = 0;
    position.value = 0;
    return;
  }
  select((index.value - 1 + queue.value.length) % queue.value.length, true);
}

export function seek(seconds: number) {
  const el = ensureAudio();
  if (!Number.isFinite(seconds) || seconds < 0) return;
  el.currentTime = seconds;
  position.value = seconds;
}

export function setVolume(value: number) {
  const safe = Math.min(1, Math.max(0, value));
  const el = ensureAudio();
  volume.value = safe;
  el.volume = safe;
  if (safe > 0 && el.muted) {
    el.muted = false;
    muted.value = false;
  }
  save();
}

export function toggleMute() {
  const el = ensureAudio();
  el.muted = !el.muted;
  muted.value = el.muted;
}

/** 切换随机播放 */
export function toggleShuffle() {
  shuffle.value = !shuffle.value;
  save();
}

/** 在列表循环 / 单曲循环间切换 */
export function cycleRepeat() {
  repeatMode.value = repeatMode.value === 'all' ? 'one' : 'all';
  save();
}

/** 当前播放的是否为指定曲目 */
export function isCurrent(trackId: string) {
  return current.value?.id === trackId;
}

export function formatTime(seconds: number) {
  if (!Number.isFinite(seconds) || seconds <= 0) return '0:00';
  const minutes = Math.floor(seconds / 60);
  const rest = Math.floor(seconds % 60);
  return `${minutes}:${String(rest).padStart(2, '0')}`;
}
