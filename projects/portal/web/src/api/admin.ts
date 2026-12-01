import { apiGet, apiSend, apiUpload, apiUploadWithProgress } from './client';
import type {
  AdminOverview,
  AdminUser,
  MediaAsset,
  MediaCollection,
  MediaPage,
  MediaUsage,
  ProjectManifest,
  SiteData
} from './types';

export interface MediaQuery {
  status?: 'active' | 'trashed' | 'all';
  kind?: 'image' | 'video' | '';
  collection?: string;
  q?: string;
  page?: number;
  size?: number;
}

export interface MediaPatch {
  title?: string;
  alt?: string;
  caption?: string | null;
  credit?: string | null;
  license?: string | null;
  tags?: string[];
  collectionId?: string | null;
  focalX?: number | null;
  focalY?: number | null;
}

export interface ChunkUploadInit {
  uploadId: string;
  chunkSize: number;
  totalChunks: number;
}

/** 后台接口：统一走 /portal/v1/admin，登录态由 HttpOnly Cookie 携带 */
export const adminApi = {
  me: () => apiGet<AdminUser>('/admin/auth/me'),
  login: (username: string, password: string) =>
    apiSend<AdminUser>('POST', '/admin/auth/login', { username, password }),
  logout: () => apiSend<AdminUser>('POST', '/admin/auth/logout'),

  overview: () => apiGet<AdminOverview>('/admin/overview'),

  site: () => apiGet<SiteData>('/admin/site'),
  saveSite: (site: SiteData) => apiSend<SiteData>('PUT', '/admin/site', site),

  projects: () => apiGet<ProjectManifest[]>('/admin/projects'),
  createProject: (project: ProjectManifest) => apiSend<ProjectManifest>('POST', '/admin/projects', project),
  updateProject: (id: string, project: ProjectManifest) =>
    apiSend<ProjectManifest>('PUT', `/admin/projects/${encodeURIComponent(id)}`, project),
  deleteProject: (id: string) =>
    apiSend<boolean>('DELETE', `/admin/projects/${encodeURIComponent(id)}`),

  media: (query: MediaQuery = {}) => {
    const params = new URLSearchParams();
    if (query.status) params.set('status', query.status);
    if (query.kind) params.set('kind', query.kind);
    if (query.collection) params.set('collection', query.collection);
    if (query.q) params.set('q', query.q);
    params.set('page', String(query.page ?? 1));
    params.set('size', String(query.size ?? 40));
    return apiGet<MediaPage>(`/admin/media?${params.toString()}`);
  },
  mediaDetail: (id: string) => apiGet<MediaAsset>(`/admin/media/${encodeURIComponent(id)}`),
  mediaUsage: (id: string) =>
    apiGet<MediaUsage[]>(`/admin/media/${encodeURIComponent(id)}/usage`),
  uploadMedia: (file: File, collectionId?: string | null) =>
    apiUpload<MediaAsset>('/admin/media', file, {
      fields: collectionId ? { collection: collectionId } : {}
    }),
  initChunkUpload: (payload: { filename: string; contentType: string; size: number; collectionId?: string | null }) =>
    apiSend<ChunkUploadInit>('POST', '/admin/media/upload/init', payload),
  uploadMediaChunk: (
    uploadId: string,
    index: number,
    chunk: Blob,
    onProgress?: (loaded: number, total: number) => void,
    signal?: AbortSignal
  ) => {
    const form = new FormData();
    form.append('file', chunk, `chunk-${index}`);
    return apiUploadWithProgress<boolean>(
      `/admin/media/upload/${encodeURIComponent(uploadId)}/chunk?index=${index}`,
      form,
      { method: 'PUT', onProgress, signal }
    );
  },
  completeChunkUpload: (uploadId: string) =>
    apiSend<MediaAsset>('POST', `/admin/media/upload/${encodeURIComponent(uploadId)}/complete`),
  abortChunkUpload: (uploadId: string) =>
    apiSend<boolean>('DELETE', `/admin/media/upload/${encodeURIComponent(uploadId)}`),
  replaceMedia: (id: string, file: File) =>
    apiUpload<MediaAsset>(`/admin/media/${encodeURIComponent(id)}/file`, file, { method: 'PUT' }),
  patchMedia: (id: string, patch: MediaPatch) =>
    apiSend<MediaAsset>('PATCH', `/admin/media/${encodeURIComponent(id)}`, patch),
  trashMedia: (id: string, force = false) =>
    apiSend<boolean>('DELETE', `/admin/media/${encodeURIComponent(id)}${force ? '?force=true' : ''}`),
  restoreMedia: (id: string) =>
    apiSend<boolean>('POST', `/admin/media/${encodeURIComponent(id)}/restore`),
  purgeMedia: (id: string) =>
    apiSend<boolean>('DELETE', `/admin/media/${encodeURIComponent(id)}/purge`),
  emptyTrash: () =>
    apiSend<{ deleted: number; skipped: number }>('DELETE', '/admin/media/trash'),

  collections: () => apiGet<MediaCollection[]>('/admin/media/collections'),
  createCollection: (name: string) =>
    apiSend<MediaCollection>('POST', '/admin/media/collections', { name }),
  renameCollection: (id: string, name: string) =>
    apiSend<MediaCollection>('PUT', `/admin/media/collections/${encodeURIComponent(id)}`, { name }),
  deleteCollection: (id: string) =>
    apiSend<boolean>('DELETE', `/admin/media/collections/${encodeURIComponent(id)}`)
};

/** 超过该阈值自动走分片上传，单片 5MB，失败可以整片重传 */
const CHUNK_THRESHOLD = 8 * 1024 * 1024;

export interface UploadProgress {
  loaded: number;
  total: number;
  percent: number;
  phase: 'uploading' | 'processing';
}

/** 统一上传入口：小文件直传，大文件分片，全程回报进度并支持取消 */
export async function uploadMediaFile(
  file: File,
  options: {
    collectionId?: string | null;
    onProgress?: (progress: UploadProgress) => void;
    signal?: AbortSignal;
  } = {}
): Promise<MediaAsset> {
  const total = Math.max(1, file.size);
  const report = (loaded: number, phase: UploadProgress['phase']): void => {
    options.onProgress?.({
      loaded,
      total,
      percent: Math.max(0, Math.min(100, Math.round((loaded / total) * 100))),
      phase
    });
  };
  report(0, 'uploading');

  if (file.size <= CHUNK_THRESHOLD) {
    const form = new FormData();
    form.append('file', file);
    if (options.collectionId) {
      form.append('collection', options.collectionId);
    }
    const asset = await apiUploadWithProgress<MediaAsset>('/admin/media', form, {
      onProgress: (loaded) => report(loaded, 'uploading'),
      signal: options.signal
    });
    report(total, 'processing');
    return asset;
  }

  const init = await adminApi.initChunkUpload({
    filename: file.name,
    contentType: file.type,
    size: file.size,
    collectionId: options.collectionId ?? null
  });
  let uploaded = 0;
  try {
    for (let index = 0; index < init.totalChunks; index += 1) {
      if (options.signal?.aborted) {
        throw new Error('上传已取消');
      }
      const start = index * init.chunkSize;
      const end = Math.min(file.size, start + init.chunkSize);
      await adminApi.uploadMediaChunk(
        init.uploadId,
        index,
        file.slice(start, end),
        (loaded) => report(Math.min(file.size, uploaded + loaded), 'uploading'),
        options.signal
      );
      uploaded = end;
    }
    report(file.size, 'processing');
    return await adminApi.completeChunkUpload(init.uploadId);
  } catch (ex) {
    void adminApi.abortChunkUpload(init.uploadId).catch(() => undefined);
    throw ex;
  }
}
