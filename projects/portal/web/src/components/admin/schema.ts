/**
 * 后台表单引擎的声明式描述：新增字段只需在 schema 里加一项，不用再写表单模板。
 *
 * 支持的字段类型覆盖站点内容与项目清单目前用到的全部形态，
 * 后续加字段时优先复用这些类型，避免再回到“每个字段一段手写 HTML”。
 */

export type FieldKind =
  | 'text'
  | 'textarea'
  | 'markdown'
  | 'number'
  | 'date'
  | 'select'
  | 'switch'
  | 'color'
  | 'readonly'
  | 'tags'
  | 'mediaRef'
  | 'blocks'
  | 'repeater'
  | 'optional';

export interface FieldOption {
  label: string;
  value: string;
}

export interface FieldDef {
  key: string;
  label: string;
  kind: FieldKind;
  hint?: string;
  placeholder?: string;
  max?: number;
  min?: number;
  rows?: number;
  /** half = 两列布局下占一列；full = 独占一行 */
  span?: 'half' | 'full';
  options?: FieldOption[];
  /** tags / repeater / blocks 的最多项数 */
  maxItems?: number;
  /** mediaRef 允许的类型 */
  mediaKind?: 'image' | 'any';
  /** repeater / optional 的子字段 */
  fields?: FieldDef[];
  /** repeater / optional 新建项的默认值 */
  factory?: () => Dict;
  /** repeater 折叠标题取哪个字段 */
  titleKey?: string;
  /** repeater 添加按钮文案 */
  addLabel?: string;
}

export interface SectionDef {
  key: string;
  title: string;
  desc?: string;
  /** 分组的根路径，例如 ['site']；省略表示编辑 model 本身 */
  path?: string[];
  /** 普通字段 */
  fields?: FieldDef[];
  /** 直接编辑顶层数组，例如 stack / timeline / gallery */
  arrayKey?: string;
  itemFields?: FieldDef[];
  itemTitleKey?: string;
  itemFactory?: () => Dict;
  maxItems?: number;
  addLabel?: string;
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export type Dict = Record<string, any>;

export function getAtPath(root: unknown, path: string[]): any {
  let current: unknown = root;
  for (const key of path) {
    if (current === null || current === undefined || typeof current !== 'object') {
      return undefined;
    }
    current = (current as Dict)[key];
  }
  return current;
}

export function setAtPath(root: Dict, path: string[], value: unknown): void {
  if (!path.length) {
    return;
  }
  let current: Dict = root;
  for (let index = 0; index < path.length - 1; index += 1) {
    const next = current[path[index]];
    if (next === null || next === undefined || typeof next !== 'object') {
      return;
    }
    current = next as Dict;
  }
  current[path[path.length - 1]] = value;
}

const VIDEO_PATTERN = /\.(mp4|webm|ogv|mov)(?:[?#]|$)/i;

export function isVideoUrl(url: string | null | undefined): boolean {
  return typeof url === 'string' && VIDEO_PATTERN.test(url);
}

export function moveItem(items: unknown[], from: number, to: number): void {
  if (to < 0 || to >= items.length || from < 0 || from >= items.length) {
    return;
  }
  const [item] = items.splice(from, 1);
  items.splice(to, 0, item);
}

export function cloneItem<T>(item: T): T {
  return typeof structuredClone === 'function'
    ? structuredClone(item)
    : (JSON.parse(JSON.stringify(item)) as T);
}
