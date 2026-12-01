import { reactive } from 'vue';
import { apiGet } from '@/api/client';

/**
 * 生态外链，由后端 /portal/v1/links 在运行时下发。
 * 不写死在前端包里，避免线上跳到访客本机的 localhost。
 */
export interface ExternalLinks {
  agentUrl: string;
  blogUrl: string;
  ssoUrl: string;
}

interface LinksState {
  data: ExternalLinks;
  loaded: boolean;
}

export const linksState = reactive<LinksState>({
  data: { agentUrl: '', blogUrl: '', ssoUrl: '' },
  loaded: false
});

let pending: Promise<void> | null = null;

export function loadLinks(): Promise<void> {
  if (pending) {
    return pending;
  }
  pending = apiGet<ExternalLinks>('/links')
    .then((data) => {
      linksState.data = {
        agentUrl: data?.agentUrl ?? '',
        blogUrl: data?.blogUrl ?? '',
        ssoUrl: data?.ssoUrl ?? ''
      };
      linksState.loaded = true;
    })
    .catch(() => {
      // 外链取不到不影响站点主体，保持空值让前端隐藏入口
      linksState.loaded = true;
    })
    .finally(() => {
      pending = null;
    });
  return pending;
}

/** 拼出外链；未配置时返回空串，调用方据此隐藏入口 */
export function externalUrl(kind: keyof ExternalLinks, path = ''): string {
  const base = linksState.data[kind];
  if (!base) {
    return '';
  }
  return path ? `${base}${path.startsWith('/') ? path : `/${path}`}` : base;
}
