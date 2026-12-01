const STATUS_LABELS: Record<string, string> = {
  active: '进行中',
  wip: '进行中',
  archived: '归档',
  planned: '筹备中'
};

const STATUS_TONES: Record<string, string> = {
  active: 'active',
  wip: 'wip',
  archived: 'archived',
  planned: 'planned'
};

export function statusLabel(status: string): string {
  return STATUS_LABELS[status] ?? status;
}

export function statusTone(status: string): string {
  return STATUS_TONES[status] ?? 'planned';
}

export function formatDate(value: string | null | undefined): string {
  if (!value) {
    return '—';
  }
  return value.slice(0, 10).replaceAll('-', '.');
}

export function formatViews(value: number): string {
  if (!value) {
    return '0';
  }
  return value > 999 ? `${(value / 1000).toFixed(1)}k` : String(value);
}

export function hostOf(url: string | null | undefined): string {
  if (!url) {
    return '';
  }
  try {
    return new URL(url).host;
  } catch {
    return '';
  }
}

export function isInternal(href: string): boolean {
  return href.startsWith('/') && !href.startsWith('//');
}
