import type { MediaAsset, MediaRef } from '../api/types';

/** 兼容旧内容里的裸地址字符串 */
type MediaInput = MediaRef | string | null | undefined;

function asRef(ref: MediaInput): MediaRef | null {
  if (!ref) {
    return null;
  }
  return typeof ref === 'string' ? { url: ref } : ref;
}

/** 取媒体可用地址（已解析的 url，或旧数据里的裸地址） */
export function mediaSrc(input: MediaInput): string {
  const ref = asRef(input);
  if (!ref) {
    return '';
  }
  return typeof ref.url === 'string' ? ref.url : '';
}

/** 组装 srcset；没有变体时返回空字符串，由 img 回退到 src */
export function mediaSrcset(input: MediaInput): string {
  const list = asRef(input)?.srcset;
  if (!list || !list.length) {
    return '';
  }
  return list
    .filter((item) => item && item.url)
    .map((item) => `${item.url} ${item.width}w`)
    .join(', ');
}

export function mediaAlt(input: MediaInput, fallback = ''): string {
  const ref = asRef(input);
  if (!ref || ref.decorative) {
    return '';
  }
  return ref.alt || fallback || '';
}

export function isVideoRef(input: MediaInput): boolean {
  const ref = asRef(input);
  if (!ref) {
    return false;
  }
  if (ref.kind === 'video') {
    return true;
  }
  return /\.(mp4|webm|ogv|mov)(?:[?#]|$)/i.test(mediaSrc(ref));
}

/** 焦点转 object-position，未设置时居中 */
export function focalStyle(input: MediaInput): Record<string, string> {
  const ref = asRef(input);
  const x = ref?.focal?.x ?? 0.5;
  const y = ref?.focal?.y ?? 0.5;
  return { objectPosition: `${Math.round(x * 100)}% ${Math.round(y * 100)}%` };
}

export function ratioToCss(ratio: string | null | undefined): string | undefined {
  if (!ratio || ratio === 'free') {
    return undefined;
  }
  const [width, height] = ratio.split(':');
  if (!width || !height) {
    return undefined;
  }
  return `${Number(width)} / ${Number(height)}`;
}

/** 资产 → 内容引用；alt 优先用资产元数据 */
export function assetToRef(asset: MediaAsset): MediaRef {
  const src = `/portal/v1/media/${asset.original.key}`;
  return {
    asset: asset.id,
    url: src,
    alt: asset.meta.alt || '',
    caption: asset.meta.caption,
    credit: asset.meta.credit,
    focal: asset.meta.focal,
    ratio: null,
    decorative: null,
    kind: asset.kind === 'video' ? 'video' : 'image',
    srcset: (asset.variants ?? []).map((variant) => ({
      url: `/portal/v1/media/${variant.key}`,
      width: variant.width,
      format: variant.format
    })),
    width: asset.original.width,
    height: asset.original.height,
    dominant: asset.meta.dominant,
    blurhash: asset.meta.blurhash
  };
}

/** 缩略图地址：优先最小变体，避免网格里拉原图 */
export function thumbOf(asset: MediaAsset | null | undefined): string {
  if (!asset) {
    return '';
  }
  const thumb = (asset.variants ?? []).find((variant) => variant.preset === 'thumb')
    ?? (asset.variants ?? []).find((variant) => variant.preset === 'sm');
  return thumb ? `/portal/v1/media/${thumb.key}` : `/portal/v1/media/${asset.original.key}`;
}

export function formatBytes(bytes: number | null | undefined): string {
  if (!bytes || bytes <= 0) {
    return '—';
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(0)} KB`;
  }
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}
