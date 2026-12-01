/** 音乐栏目分类：与后端 MusicService.CATEGORIES 保持一致 */
export const MUSIC_CATEGORIES = [
  { key: 'chinese', label: '华语' },
  { key: 'japanese', label: '日语' },
  { key: 'korean', label: '韩语' },
  { key: 'western', label: '欧美' },
  { key: 'anime', label: '动漫' },
  { key: 'pure', label: '纯音乐' },
  { key: 'other', label: '其他' }
] as const;

export type MusicCategoryKey = (typeof MUSIC_CATEGORIES)[number]['key'];

export function musicCategoryLabel(key: string | null | undefined): string {
  return MUSIC_CATEGORIES.find((item) => item.key === key)?.label ?? '其他';
}
