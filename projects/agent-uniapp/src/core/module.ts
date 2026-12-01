/** 模块清单契约：每个 modules/<name>/module.ts 默认导出一个实现 */
export interface ModuleManifest {
  id: string
  title: string
  /** tab 文案与图标字符（跨端不依赖图标字体） */
  tab: { icon: string; route: string }
  /** 模块注册的页面路径，需与 pages.json 一致 */
  routes: string[]
  /** 下线某个模块只改这一处 */
  enabled: boolean
}
