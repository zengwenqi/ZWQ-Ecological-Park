import { reactive } from 'vue';
import { apiGet } from '@/api/client';
import type { SiteData } from '@/api/types';

interface SiteState {
  data: SiteData | null;
  loading: boolean;
  error: string | null;
}

export const siteState = reactive<SiteState>({
  data: null,
  loading: false,
  error: null
});

let pending: Promise<void> | null = null;

export function loadSite(force = false): Promise<void> {
  if (siteState.data && !force) {
    return Promise.resolve();
  }
  if (pending) {
    return pending;
  }
  siteState.loading = true;
  siteState.error = null;
  pending = apiGet<SiteData>('/site')
    .then((data) => {
      siteState.data = data;
    })
    .catch((error: unknown) => {
      siteState.error = error instanceof Error ? error.message : '站点信息加载失败';
    })
    .finally(() => {
      siteState.loading = false;
      pending = null;
    });
  return pending;
}
