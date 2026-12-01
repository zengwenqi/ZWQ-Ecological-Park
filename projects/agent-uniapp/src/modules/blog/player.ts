import { reactive } from 'vue'
import { env } from '@/core/env'
import { listMusic, reportPlay, type MusicTrack } from './api'

/**
 * 后端媒体地址默认用 BLOG_MEDIA_PUBLIC_BASE 拼成 http://localhost:8090/...，
 * 手机/模拟器上 localhost 指向设备自身，音频必然加载失败。
 * 这里把本机地址改写为当前博客服务地址（App 为局域网 IP，H5 为代理前缀）。
 */
function mediaSrc(url: string) {
  if (!url) return url
  return url.replace(/^https?:\/\/(?:localhost|127\.0\.0\.1)(?::\d+)?/i, env.blogBase)
}

export type PlayMode = 'order' | 'single' | 'shuffle'

interface PlayerState {
  track: MusicTrack | null
  playing: boolean
  mode: PlayMode
  progress: number
  duration: number
  queue: MusicTrack[]
  /** 页面下滑时播放条收起成小条 */
  collapsed: boolean
}

export const player = reactive<PlayerState>({
  track: null,
  playing: false,
  mode: 'order',
  progress: 0,
  duration: 0,
  queue: [],
  collapsed: false,
})

let lastScrollTop = 0

/** 页面滚动时同步播放条状态：下滑收起、上滑或回顶展开（App / H5 通用） */
export function syncScroll(y: number) {
  if (y < 12) {
    player.collapsed = false
  } else if (y - lastScrollTop > 8) {
    player.collapsed = true
  } else if (lastScrollTop - y > 8) {
    player.collapsed = false
  }
  lastScrollTop = y
}

const audio = uni.createInnerAudioContext()
audio.autoplay = false

audio.onTimeUpdate(() => {
  player.progress = audio.currentTime || 0
  player.duration = audio.duration || 0
})

audio.onPlay(() => {
  player.playing = true
})

audio.onPause(() => {
  player.playing = false
})

audio.onStop(() => {
  player.playing = false
})

audio.onError(() => {
  player.playing = false
})

audio.onEnded(() => {
  if (player.mode === 'single' && player.track) {
    audio.seek(0)
    audio.play()
    return
  }
  next()
})

export function playTrack(track: MusicTrack, queue?: MusicTrack[]) {
  if (queue && queue.length) player.queue = queue
  if (!player.queue.some((item) => item.id === track.id)) player.queue = [track, ...player.queue]
  player.track = track
  player.progress = 0
  player.duration = 0
  audio.stop()
  audio.src = mediaSrc(track.url)
  audio.play()
  reportPlay(track.id).catch(() => undefined)
}

export function togglePlay() {
  if (!player.track) {
    if (player.queue.length) playTrack(player.queue[0])
    return
  }
  if (player.playing) {
    audio.pause()
  } else {
    if (!audio.src) audio.src = mediaSrc(player.track.url)
    audio.play()
  }
}

/** 首页全局播放条：没有在播歌曲时预置一首，保证播放条始终可见（不自动播放） */
let booting = false

export function ensureDefaultTrack() {
  if (player.track || booting) return
  booting = true
  listMusic()
    .then((list) => {
      const tracks = (list || []).filter((item) => item.url)
      if (!tracks.length || player.track) return
      player.queue = tracks
      player.track = tracks[0]
      player.progress = 0
      player.duration = 0
      audio.src = mediaSrc(tracks[0].url)
    })
    .catch(() => undefined)
    .finally(() => {
      booting = false
    })
}

export function next() {
  const list = player.queue
  if (!player.track || !list.length) return
  if (player.mode === 'shuffle' && list.length > 1) {
    const rest = list.filter((item) => item.id !== player.track?.id)
    playTrack(rest[Math.floor(Math.random() * rest.length)])
    return
  }
  const index = list.findIndex((item) => item.id === player.track?.id)
  playTrack(list[(index + 1) % list.length])
}

export function prev() {
  const list = player.queue
  if (!player.track || !list.length) return
  const index = list.findIndex((item) => item.id === player.track?.id)
  playTrack(list[(index - 1 + list.length) % list.length])
}

export function cycleMode() {
  player.mode = player.mode === 'order' ? 'single' : player.mode === 'single' ? 'shuffle' : 'order'
  return player.mode
}

export function seek(seconds: number) {
  audio.seek(seconds)
}

export function modeText(mode: PlayMode) {
  if (mode === 'single') return '单曲'
  if (mode === 'shuffle') return '随机'
  return '顺序'
}

export function timeText(seconds: number) {
  const value = Math.max(0, Math.floor(seconds || 0))
  const m = Math.floor(value / 60)
  const s = value % 60
  return `${m}:${s < 10 ? '0' : ''}${s}`
}
