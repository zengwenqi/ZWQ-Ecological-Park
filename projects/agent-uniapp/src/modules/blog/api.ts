import { createClient, ApiError } from '@/core/http/client'
import { env } from '@/core/env'
import { createStorage } from '@/core/storage'
import { sessionOf } from '@/core/session'
import { visitorId } from '@/core/visitor'

/* ---------- 类型 ---------- */

export interface ArticleSummary {
  id: string
  slug: string
  title: string
  description: string
  type: string
  tags: string[]
  cover: string | null
  no: number | null
  viewCount?: number
  likeCount?: number
  authorUserId?: number | null
  authorName: string
  publishedAt: string | null
  createdAt: string | null
  updatedAt: string | null
}

export interface ArticleDetail {
  article: ArticleSummary
  contentMd: string
}

export interface ArticlePage {
  total: number
  page: number
  size: number
  items: ArticleSummary[]
}

export interface Comment {
  id: string
  nickname: string
  website: string
  content: string
  createdAt: string
  likeCount: number
  owner: boolean
  replyTo: string | null
  replies: Comment[]
}

export interface CommentPage {
  total: number
  page: number
  size: number
  items: Comment[]
}

export interface LikeState {
  count: number
  liked: boolean
}

export interface Moment {
  id: string
  content: string
  images: string[]
  mood: string | null
  likeCount: number
  commentCount: number
  createdAt: string
  mine: boolean
}

export interface MomentPage {
  total: number
  page: number
  size: number
  items: Moment[]
}

export interface Barrage {
  id: string
  nickname: string
  content: string
  color: string
  createdAt: string
}

export interface CheckinState {
  checkedToday: boolean
  todayCount: number
  totalCount: number
  streak: number
}

export interface MusicTrack {
  id: string
  title: string
  artist: string
  category: string
  url: string
  coverUrl: string
  sizeBytes: number
  playCount: number
  likeCount: number
  status: number
  ownerUserId: number | null
  reviewNote: string
  createdAt: string
}

export interface Playlist {
  id: string
  name: string
  description: string
  coverUrl: string
  kind: string
  visibility: number
  trackCount: number
  editable: boolean
  ownerUserId: number | null
  createdAt: string
  updatedAt: string
}

export interface PlaylistDetail {
  playlist: Playlist
  tracks: MusicTrack[]
}

export interface ProfileStats {
  articles: number
  moments: number
  checkins: number
  spots: number
  tracks: number
  followers: number
}

export interface Profile {
  id: number
  username: string
  nickname: string
  avatarUrl: string
  role: string
  admin: boolean
  email: string
  ssoBound: boolean
  joinedAt: string | null
  lastLoginAt: string | null
  stats: ProfileStats
}

export interface PublicProfile {
  id: number
  username: string
  nickname: string
  avatarUrl: string
  role: string
  admin: boolean
  joinedAt: string | null
  self: boolean
  stats: ProfileStats
}

export interface AuthorArticle {
  id: string
  slug: string
  title: string
  description: string
  cover: string | null
  publishedAt: string | null
}

export interface WeatherDaily {
  date: string
  label: string
  maxC: number
  minC: number
  description: string
  icon: string
}

export interface WeatherView {
  city: string
  region: string
  latitude: number
  longitude: number
  temperature: number
  feelsLike: number
  humidity: number
  windSpeed: number
  windDir: string
  description: string
  icon: string
  observedAt: string
  daily: WeatherDaily[]
}

export interface WallpaperView {
  id: string
  name: string
  type: string
  scene: string
  tone: string
  edition: string
  url: string
  coverUrl: string
  active: boolean
  sizeBytes: number
  createdAt: string
}

export interface SitePage {
  key: string
  contentMd: string | null
}

export interface BlogUser {
  id: number
  username: string
  nickname: string
  avatarUrl: string
  role: string
  admin: boolean
}

export interface AuthTokens {
  accessToken: string | null
  refreshToken: string | null
  expiresIn: number
  user: BlogUser | null
}

export interface FollowState {
  followed: boolean
  followers: number
}

/* ---------- 食记 ---------- */

export type FoodVerdict = 'good' | 'bad'
export type FoodVisibility = 'public' | 'private'
export type FoodMediaType = 'image' | 'video'

export interface FoodMedia {
  type: FoodMediaType
  url: string
}

export interface FoodSpot {
  id: string
  name: string
  address: string
  city: string
  latitude: number | null
  longitude: number | null
  category: string
  pricePerPerson: number | null
}

export interface FoodCheckin {
  id: string
  spot: FoodSpot
  verdict: FoodVerdict
  rating: number | null
  content: string
  media: FoodMedia[]
  visibility: FoodVisibility
  likeCount: number
  wantCount: number
  viewCount: number
  liked: boolean
  wanted: boolean
  mine: boolean
  authorName: string
  authorAvatar: string
  createdAt: string
  fromWant: boolean
}

export interface FoodPage {
  total: number
  page: number
  size: number
  items: FoodCheckin[]
}

export interface FoodCity {
  city: string
  count: number
  spotCount: number
}

export interface FoodSpotSummary {
  id: string
  name: string
  address: string
  city: string
  latitude: number | null
  longitude: number | null
  category: string
  pricePerPerson: number | null
  goodCount: number
  badCount: number
  checkinCount: number
  avgRating: number | null
  coverUrl: string
  coverType: string
  lastVerdict: string
  lastAt: string | null
}

export interface FoodStats {
  spotCount: number
  goodCount: number
  badCount: number
  wantCount: number
  mineGood: number
  mineBad: number
  mineWant: number
}

export interface FoodWant {
  id: string
  spot: FoodSpot
  sourceCheckinId: string | null
  sourceAuthor: string
  note: string
  createdAt: string
}

export interface FoodAlbumItem {
  checkinId: string
  type: FoodMediaType
  url: string
  spotId: string
  spotName: string
  city: string
  category: string
  verdict: FoodVerdict
  visibility: FoodVisibility
  createdAt: string
}

export interface FoodAlbumPage {
  total: number
  page: number
  size: number
  items: FoodAlbumItem[]
}

export interface FoodSpotInput {
  id?: string
  name: string
  address?: string
  city?: string
  latitude?: number | null
  longitude?: number | null
  category?: string
  pricePerPerson?: number | null
}

export interface FoodCheckinPayload {
  spot: FoodSpotInput
  verdict: FoodVerdict
  rating: number | null
  content: string
  media: FoodMedia[]
  visibility: FoodVisibility
}

/* ---------- 会话 ---------- */

const storage = createStorage('blog')
const SESSION_KEY = 'session'

interface StoredSession {
  accessToken: string
  refreshToken: string
  user: BlogUser | null
}

function readSession(): StoredSession | null {
  return storage.get<StoredSession>(SESSION_KEY)
}

function writeSession(session: StoredSession | null) {
  if (!session) {
    storage.remove(SESSION_KEY)
    return
  }
  storage.set(SESSION_KEY, session)
}

export function currentUser() {
  return readSession()?.user || null
}

export function accessToken() {
  return readSession()?.accessToken || ''
}

export function refreshToken() {
  return readSession()?.refreshToken || ''
}

export function clearSession() {
  writeSession(null)
}

export function saveSession(result: AuthTokens) {
  if (!result.accessToken || !result.refreshToken) return
  writeSession({ accessToken: result.accessToken, refreshToken: result.refreshToken, user: result.user })
}

/* ---------- HTTP ---------- */

const publicHttp = createClient({
  baseURL: env.blogBase,
  unwrap: 'result',
  headers: () => ({ 'X-Visitor-Id': visitorId() }),
})

const http = createClient({
  baseURL: env.blogBase,
  unwrap: 'result',
  headers: () => {
    const header: Record<string, string> = { 'X-Visitor-Id': visitorId() }
    const token = accessToken()
    if (token) header.Authorization = `Bearer ${token}`
    return header
  },
})

let refreshing: Promise<void> | null = null

async function refreshOnce() {
  if (refreshing) return refreshing
  const token = refreshToken()
  if (!token) throw new ApiError('登录已过期，请重新登录', 401, 401)

  refreshing = (async () => {
    const result = await publicHttp.post<AuthTokens>('/blog/v1/auth/refresh', { refreshToken: token })
    writeSession({
      accessToken: result.accessToken || '',
      refreshToken: result.refreshToken || '',
      user: result.user || currentUser(),
    })
  })()

  try {
    await refreshing
  } finally {
    refreshing = null
  }
}

/**
 * 单点登录换票：把统一身份会话换成博客令牌。
 * 原生端自己保存 Cookie，放在请求体里带给后端；H5 预览经同源代理时浏览器会自动带上 Cookie。
 */
export async function exchangeSsoSession() {
  const cookie = sessionOf('sso')?.token() || ''
  const result = await publicHttp.post<AuthTokens>(
    '/blog/v1/auth/oidc/session',
    {},
    cookie ? { header: { Cookie: cookie } } : undefined,
  )
  saveSession(result)
  return result
}

/** 401 时先单飞续期；续期失败再用统一身份会话换票，最后重试一次 */
async function authed<T>(run: () => Promise<T>): Promise<T> {
  try {
    return await run()
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) throw error

    if (refreshToken()) {
      try {
        await refreshOnce()
        return await run()
      } catch {
        /* 刷新令牌失效，继续用统一身份会话换票 */
      }
    }

    await exchangeSsoSession()
    return run()
  }
}

/* ---------- 上传 ---------- */

const UPLOAD_TIMEOUT = 60000

interface UploadResult {
  url: string
}

function uploadOne(path: string, filePath: string, extra: Record<string, string> = {}) {
  return new Promise<UploadResult>((resolve, reject) => {
    uni.uploadFile({
      url: `${env.blogBase}${path}`,
      filePath,
      name: 'file',
      formData: extra,
      timeout: UPLOAD_TIMEOUT,
      header: {
        'X-Visitor-Id': visitorId(),
        ...(accessToken() ? { Authorization: `Bearer ${accessToken()}` } : {}),
      },
      success: (res) => {
        let body: { code?: number; message?: string; data?: UploadResult } = {}
        try {
          body = JSON.parse(res.data || '{}')
        } catch {
          /* 非 JSON 响应按失败处理 */
        }
        if (res.statusCode >= 200 && res.statusCode < 300 && body.code === 0 && body.data) {
          resolve(body.data)
          return
        }
        reject(new ApiError(body.message || '上传失败', body.code ?? -1, res.statusCode))
      },
      fail: () => reject(new ApiError('网络异常，上传失败', -1, 0)),
    })
  })
}

/** 多文件上传（音乐需要音频 + 封面）：H5 走 FormData，其他端不支持多文件 */
function uploadForm(path: string, files: Record<string, { filePath: string }>, extra: Record<string, string> = {}) {
  const names = Object.keys(files)
  if (names.length === 1) return uploadOne(path, files[names[0]].filePath, extra)

  if (typeof FormData === 'undefined' || typeof XMLHttpRequest === 'undefined') {
    return Promise.reject(new ApiError('当前端暂不支持同时上传音频和封面，请使用网页端', -1, 0))
  }

  return new Promise<UploadResult>((resolve, reject) => {
    const form = new FormData()
    names.forEach((name) => {
      const file = files[name]
      // H5 下 filePath 是 blob: 地址，需先取回二进制
      form.append(name, file.filePath)
    })
    Object.entries(extra).forEach(([key, value]) => form.append(key, value))

    const xhr = new XMLHttpRequest()
    xhr.open('POST', `${env.blogBase}${path}`)
    xhr.setRequestHeader('X-Visitor-Id', visitorId())
    const token = accessToken()
    if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
    xhr.timeout = UPLOAD_TIMEOUT
    xhr.onload = () => {
      let body: { code?: number; message?: string; data?: UploadResult } = {}
      try {
        body = JSON.parse(xhr.responseText || '{}')
      } catch {
        /* ignore */
      }
      if (xhr.status >= 200 && xhr.status < 300 && body.code === 0 && body.data) {
        resolve(body.data)
      } else {
        reject(new ApiError(body.message || '上传失败', body.code ?? -1, xhr.status))
      }
    }
    xhr.onerror = () => reject(new ApiError('网络异常，上传失败', -1, 0))
    xhr.ontimeout = () => reject(new ApiError('上传超时，请稍后重试', -1, 0))
    xhr.send(form)
  })
}

/** 动态/评论配图：匿名可用 */
export function uploadImage(filePath: string) {
  return uploadOne('/blog/v1/uploads', filePath)
}

/** 文章配图：需要登录 */
export function uploadArticleMedia(filePath: string) {
  return uploadOne('/blog/v1/me/article-media', filePath)
}

/** 食记图片/视频：需要登录 */
export function uploadFoodMedia(filePath: string) {
  return uploadOne('/blog/v1/food/media', filePath)
}

/** 上传曲目：需要登录，返回待审核曲目 */
export function uploadMusic(
  audioPath: string,
  coverPath: string,
  form: { title: string; artist: string; category: string },
) {
  return uploadForm('/blog/v1/music', { file: { filePath: audioPath }, cover: { filePath: coverPath } }, form)
}

/* ---------- 文章 ---------- */

export function listArticles(page = 1, size = 50, type?: string) {
  return publicHttp.get<ArticlePage>('/blog/v1/articles', { query: { page, size, type } })
}

export function getArticle(slug: string) {
  return publicHttp.get<ArticleDetail>(`/blog/v1/articles/${encodeURIComponent(slug)}`)
}

export function myArticles() {
  return authed(() => http.get<ArticleSummary[]>('/blog/v1/me/articles'))
}

export function myArticleDetail(id: string) {
  return authed(() => http.get<ArticleDetail>(`/blog/v1/me/articles/${encodeURIComponent(id)}`))
}

export interface ArticlePayload {
  title: string
  slug?: string
  description?: string
  contentMd: string
  type?: string
  tags?: string[]
  cover?: string
  no?: number | null
}

export function createArticle(payload: ArticlePayload) {
  return authed(() => http.post<ArticleDetail>('/blog/v1/me/articles', payload))
}

export function updateArticle(id: string, payload: ArticlePayload) {
  return authed(() => http.patch<ArticleDetail>(`/blog/v1/me/articles/${encodeURIComponent(id)}`, payload))
}

export function deleteArticle(id: string) {
  return authed(() => http.delete<void>(`/blog/v1/me/articles/${encodeURIComponent(id)}`))
}

/* ---------- 动态 / 评论 / 点赞 ---------- */

export function listMoments(page = 1, size = 20) {
  return publicHttp.get<MomentPage>('/blog/v1/moments', { query: { page, size } })
}

export function getMoment(id: string) {
  return publicHttp.get<Moment>(`/blog/v1/moments/${encodeURIComponent(id)}`)
}

export function createMoment(payload: { content: string; images?: string[]; mood?: string }) {
  return publicHttp.post<Moment>('/blog/v1/moments', payload)
}

export function deleteMoment(id: string) {
  return publicHttp.delete<void>(`/blog/v1/moments/${encodeURIComponent(id)}`)
}

export function listComments(targetType: 'article' | 'moment', targetId: string, page = 1, size = 20) {
  return publicHttp.get<CommentPage>('/blog/v1/comments', { query: { targetType, targetId, page, size } })
}

export function createComment(payload: {
  targetType: 'article' | 'moment'
  targetId: string
  parentId?: string
  nickname?: string
  website?: string
  content: string
}) {
  return publicHttp.post<Comment>('/blog/v1/comments', payload)
}

export function deleteComment(id: string) {
  return publicHttp.delete<void>(`/blog/v1/comments/${encodeURIComponent(id)}`)
}

export function likeStats(targetType: 'article' | 'moment', targetId: string) {
  return publicHttp.get<LikeState>('/blog/v1/likes/stats', { query: { targetType, targetId } })
}

export function like(targetType: 'article' | 'moment', targetId: string) {
  return publicHttp.post<LikeState>('/blog/v1/likes', { targetType, targetId })
}

export function unlike(targetType: 'article' | 'moment', targetId: string) {
  return publicHttp.delete<LikeState>('/blog/v1/likes', { query: { targetType, targetId } })
}

export function toggleLike(currentlyLiked: boolean, targetType: 'article' | 'moment', targetId: string) {
  return currentlyLiked ? unlike(targetType, targetId) : like(targetType, targetId)
}

/* ---------- 留言墙 / 打卡 ---------- */

export function listBarrage(limit = 30) {
  return publicHttp.get<Barrage[]>('/blog/v1/barrage', { query: { limit } })
}

export function sendBarrage(payload: { nickname?: string; content: string }) {
  return publicHttp.post<Barrage>('/blog/v1/barrage', payload)
}

export function checkinState() {
  return publicHttp.get<CheckinState>('/blog/v1/checkins')
}

export function checkin(nickname?: string) {
  return publicHttp.post<CheckinState>('/blog/v1/checkins', { nickname })
}

/* ---------- 音乐 ---------- */

export function listMusic(category?: string) {
  return publicHttp.get<MusicTrack[]>('/blog/v1/music', { query: { category } })
}

export function reportPlay(id: string) {
  return publicHttp.post<void>(`/blog/v1/music/${encodeURIComponent(id)}/play`)
}

export function myMusic() {
  return authed(() => http.get<MusicTrack[]>('/blog/v1/me/music'))
}

/** 编辑自己上传的曲目：后端约定 multipart PATCH，仅 H5 可用 */
export function updateMusic(
  id: string,
  payload: { title?: string; artist?: string; category?: string; coverPath?: string },
) {
  if (typeof FormData === 'undefined' || typeof XMLHttpRequest === 'undefined') {
    return Promise.reject(new ApiError('当前端暂不支持编辑曲目，请使用网页端', -1, 0))
  }
  return authed(
    () =>
      new Promise<MusicTrack>((resolve, reject) => {
        const form = new FormData()
        if (payload.title !== undefined) form.append('title', payload.title)
        if (payload.artist !== undefined) form.append('artist', payload.artist)
        if (payload.category !== undefined) form.append('category', payload.category)
        if (payload.coverPath) form.append('cover', payload.coverPath)

        const xhr = new XMLHttpRequest()
        xhr.open('PATCH', `${env.blogBase}/blog/v1/me/music/${encodeURIComponent(id)}`)
        xhr.setRequestHeader('X-Visitor-Id', visitorId())
        const token = accessToken()
        if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
        xhr.timeout = UPLOAD_TIMEOUT
        xhr.onload = () => {
          let body: { code?: number; message?: string; data?: MusicTrack } = {}
          try {
            body = JSON.parse(xhr.responseText || '{}')
          } catch {
            /* ignore */
          }
          if (xhr.status >= 200 && xhr.status < 300 && body.code === 0 && body.data) {
            resolve(body.data)
          } else {
            reject(new ApiError(body.message || '保存失败', body.code ?? -1, xhr.status))
          }
        }
        xhr.onerror = () => reject(new ApiError('网络异常，保存失败', -1, 0))
        xhr.ontimeout = () => reject(new ApiError('保存超时，请稍后重试', -1, 0))
        xhr.send(form)
      }),
  )
}

export function publicPlaylists() {
  return publicHttp.get<Playlist[]>('/blog/v1/playlists')
}

export function playlistDetail(id: string) {
  return publicHttp.get<PlaylistDetail>(`/blog/v1/playlists/${encodeURIComponent(id)}`)
}

export function myPlaylists() {
  return authed(() => http.get<Playlist[]>('/blog/v1/me/playlists'))
}

export function createPlaylist(payload: { name: string; description?: string; visibility?: boolean }) {
  return authed(() => http.post<Playlist>('/blog/v1/me/playlists', payload))
}

export function updatePlaylist(id: string, payload: { name?: string; description?: string; visibility?: boolean }) {
  return authed(() => http.patch<Playlist>(`/blog/v1/me/playlists/${encodeURIComponent(id)}`, payload))
}

export function deletePlaylist(id: string) {
  return authed(() => http.delete<void>(`/blog/v1/me/playlists/${encodeURIComponent(id)}`))
}

export function addPlaylistTrack(id: string, trackId: string) {
  return authed(() => http.post<Playlist>(`/blog/v1/me/playlists/${encodeURIComponent(id)}/tracks`, { trackId }))
}

export function removePlaylistTrack(id: string, trackId: string) {
  return authed(() =>
    http.delete<Playlist>(`/blog/v1/me/playlists/${encodeURIComponent(id)}/tracks/${encodeURIComponent(trackId)}`),
  )
}

export function myLikedTracks() {
  return authed(() => http.get<string[]>('/blog/v1/me/likes'))
}

export function likeTrack(trackId: string) {
  return authed(() => http.put<void>(`/blog/v1/me/likes/${encodeURIComponent(trackId)}`, {}))
}

export function unlikeTrack(trackId: string) {
  return authed(() => http.delete<void>(`/blog/v1/me/likes/${encodeURIComponent(trackId)}`))
}

/* ---------- 个人信息 / 作者主页 ---------- */

export function myProfile() {
  return authed(() => http.get<Profile>('/blog/v1/me/profile'))
}

export function userProfile(id: number | string) {
  return publicHttp.get<PublicProfile>(`/blog/v1/users/${encodeURIComponent(String(id))}`)
}

export function userArticles(id: number | string, limit = 20) {
  return publicHttp.get<AuthorArticle[]>(`/blog/v1/users/${encodeURIComponent(String(id))}/articles`, {
    query: { limit },
  })
}

export function follows() {
  return publicHttp.get<{ followeeId: number; createdAt: string }[]>('/blog/v1/follows')
}

export function follow(id: number | string) {
  return publicHttp.post<FollowState>(`/blog/v1/follows/${encodeURIComponent(String(id))}`)
}

export function unfollow(id: number | string) {
  return publicHttp.delete<FollowState>(`/blog/v1/follows/${encodeURIComponent(String(id))}`)
}

/* ---------- 站点内容 ---------- */

export function pageContent(key: string) {
  return publicHttp.get<SitePage>(`/blog/v1/pages/${encodeURIComponent(key)}`)
}

export function weather() {
  return publicHttp.get<WeatherView>('/blog/v1/weather')
}

export function currentWallpaper(scene?: string) {
  return publicHttp.get<WallpaperView>('/blog/v1/wallpaper/current', { query: { scene } })
}

/* ---------- 食记 ---------- */

export function foodFeed(options: {
  verdict?: FoodVerdict | 'all'
  city?: string
  page?: number
  size?: number
  sort?: 'latest' | 'hot'
} = {}) {
  const verdict = options.verdict && options.verdict !== 'all' ? options.verdict : undefined
  return publicHttp.get<FoodPage>('/blog/v1/food/feed', {
    query: {
      verdict,
      city: options.city,
      page: options.page ?? 1,
      size: options.size ?? 12,
      sort: options.sort === 'hot' ? 'hot' : undefined,
    },
  })
}

export function foodCities() {
  return publicHttp.get<FoodCity[]>('/blog/v1/food/cities')
}

export function foodSpots(city?: string, keyword?: string) {
  return publicHttp.get<FoodSpotSummary[]>('/blog/v1/food/spots', { query: { city, keyword } })
}

export function foodSpotCheckins(spotId: string) {
  return publicHttp.get<FoodCheckin[]>(`/blog/v1/food/spots/${encodeURIComponent(spotId)}/checkins`)
}

export function foodStats() {
  return publicHttp.get<FoodStats>('/blog/v1/food/stats')
}

export function foodDetail(id: string) {
  return publicHttp.get<FoodCheckin>(`/blog/v1/food/checkins/${encodeURIComponent(id)}`)
}

export function createFoodCheckin(payload: FoodCheckinPayload) {
  return authed(() => http.post<FoodCheckin>('/blog/v1/food/checkins', payload))
}

export function updateFoodCheckin(id: string, payload: FoodCheckinPayload) {
  return authed(() => http.patch<FoodCheckin>(`/blog/v1/food/checkins/${encodeURIComponent(id)}`, payload))
}

export function deleteFoodCheckin(id: string) {
  return authed(() => http.delete<void>(`/blog/v1/food/checkins/${encodeURIComponent(id)}`))
}

export function likeFoodCheckin(id: string) {
  return authed(() => http.post<{ likeCount: number; liked: boolean }>(`/blog/v1/food/checkins/${encodeURIComponent(id)}/like`))
}

export function unlikeFoodCheckin(id: string) {
  return authed(() =>
    http.delete<{ likeCount: number; liked: boolean }>(`/blog/v1/food/checkins/${encodeURIComponent(id)}/like`),
  )
}

export function myFoodCheckins(options: { verdict?: FoodVerdict | 'all'; page?: number; size?: number } = {}) {
  const verdict = options.verdict && options.verdict !== 'all' ? options.verdict : undefined
  return authed(() =>
    http.get<FoodPage>('/blog/v1/me/food/checkins', {
      query: { verdict, page: options.page ?? 1, size: options.size ?? 12 },
    }),
  )
}

export function myFoodWants() {
  return authed(() => http.get<FoodWant[]>('/blog/v1/me/food/wants'))
}

export function addFoodWant(payload: { checkinId?: string; spotId?: string; note?: string }) {
  return authed(() => http.post<FoodWant>('/blog/v1/me/food/wants', payload))
}

export function removeFoodWant(id: string) {
  return authed(() => http.delete<void>(`/blog/v1/me/food/wants/${encodeURIComponent(id)}`))
}

export function foodAlbum(type: FoodMediaType | 'all', page = 1, size = 60) {
  return authed(() =>
    http.get<FoodAlbumPage>('/blog/v1/me/food/album', {
      query: { type: type === 'all' ? undefined : type, page, size },
    }),
  )
}

/* ---------- 常量 ---------- */

export const TYPE_LABEL: Record<string, string> = { article: '文章', note: '笔记', log: '日志' }

export function typeLabel(type: string) {
  return TYPE_LABEL[type] || '文章'
}

export const ARTICLE_TYPES = [
  { key: 'article', label: '文章' },
  { key: 'note', label: '笔记' },
  { key: 'log', label: '日志' },
]

export const MUSIC_CATEGORIES = [
  { key: 'chinese', label: '华语' },
  { key: 'japanese', label: '日语' },
  { key: 'korean', label: '韩语' },
  { key: 'western', label: '欧美' },
  { key: 'anime', label: '动漫' },
  { key: 'pure', label: '纯音乐' },
  { key: 'other', label: '其他' },
]

export function musicCategoryLabel(key: string | null | undefined) {
  return MUSIC_CATEGORIES.find((item) => item.key === key)?.label ?? '其他'
}

export const FOOD_CATEGORIES = ['火锅', '烧烤', '日料', '咖啡', '甜品', '面馆', '小吃', '家常菜']

export function verdictLabel(verdict: string) {
  return verdict === 'good' ? '值得再来' : '踩雷了'
}

export function priceText(value: number | null | undefined) {
  return value && value > 0 ? `人均 ¥${value}` : ''
}
