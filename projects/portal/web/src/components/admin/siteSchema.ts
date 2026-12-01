import type { SectionDef } from './schema';

/**
 * 站点内容的可编辑结构。
 * 新增一节内容时：这里加 SectionDef，后端 SiteContent 加字段，前端页面消费即可。
 * 表单控件、折叠、排序、媒体选择都由 SchemaForm 统一提供。
 */
export const siteSections: SectionDef[] = [
  {
    key: 'site',
    title: '站点信息',
    desc: '出现在页脚、SEO 与浏览器标题里。',
    path: ['site'],
    fields: [
      { key: 'name', label: '站点名称', kind: 'text', max: 40, span: 'half', placeholder: 'AgentHub' },
      { key: 'owner', label: 'Owner', kind: 'text', max: 40, span: 'half', placeholder: 'zengwenqi' },
      { key: 'title', label: '站点标题', kind: 'text', max: 80, span: 'full' },
      {
        key: 'description',
        label: '站点描述',
        kind: 'textarea',
        rows: 2,
        max: 160,
        span: 'full',
        hint: '一句话说明这个站点是什么，会用于社交分享。'
      },
      {
        key: 'logo',
        label: '站点 Logo',
        kind: 'mediaRef',
        mediaKind: 'image',
        span: 'full',
        hint: '用于页头品牌位；建议透明背景 PNG，高度 64px 以上。'
      },
      {
        key: 'ogImage',
        label: '社交分享图',
        kind: 'mediaRef',
        mediaKind: 'image',
        span: 'full',
        hint: '分享到社交平台时的封面，建议 1200×630。'
      },
      {
        key: 'favicon',
        label: '站点图标',
        kind: 'mediaRef',
        mediaKind: 'image',
        span: 'full',
        hint: '可选，建议 512×512 的 PNG。'
      }
    ]
  },
  {
    key: 'hero',
    title: '首屏 Hero',
    desc: '首页第一屏的眉题、主标题与两个入口按钮。',
    path: ['hero'],
    fields: [
      {
        key: 'eyebrow',
        label: '眉题',
        kind: 'text',
        max: 60,
        span: 'full',
        placeholder: 'PERSONAL DEVELOPER ECOSYSTEM'
      },
      {
        key: 'title',
        label: '主标题',
        kind: 'textarea',
        rows: 2,
        max: 120,
        span: 'full',
        hint: '建议 1–2 行，保持留白。'
      },
      { key: 'subtitle', label: '副标题', kind: 'textarea', rows: 2, max: 200, span: 'full' },
      {
        key: 'image',
        label: '首屏主视觉',
        kind: 'mediaRef',
        mediaKind: 'image',
        span: 'full',
        hint: '桌面端展示在首屏右侧；建议 16:9 或 4:3 横图。'
      },
      {
        key: 'portrait',
        label: '人物照',
        kind: 'mediaRef',
        mediaKind: 'image',
        span: 'half',
        hint: '关于页身份卡的头像。'
      },
      {
        key: 'imageLayout',
        label: '主视觉布局',
        kind: 'select',
        span: 'half',
        options: [
          { label: '左右分栏', value: 'split' },
          { label: '背景铺满', value: 'backdrop' },
          { label: '不展示', value: 'none' }
        ]
      },
      {
        key: 'primaryCta',
        label: '主要按钮',
        kind: 'optional',
        span: 'full',
        factory: () => ({ label: '', href: '' }),
        fields: [
          { key: 'label', label: '按钮文字', kind: 'text', max: 20, span: 'half' },
          { key: 'href', label: '跳转地址', kind: 'text', placeholder: '/projects', span: 'half' }
        ]
      },
      {
        key: 'secondaryCta',
        label: '次级按钮',
        kind: 'optional',
        span: 'full',
        factory: () => ({ label: '', href: '' }),
        fields: [
          { key: 'label', label: '按钮文字', kind: 'text', max: 20, span: 'half' },
          { key: 'href', label: '跳转地址', kind: 'text', placeholder: '/writing', span: 'half' }
        ]
      }
    ]
  },
  {
    key: 'now',
    title: '近况 Now',
    desc: '“动态”页与首页的近况卡片。',
    path: ['now'],
    fields: [
      { key: 'status', label: '状态标签', kind: 'text', max: 30, span: 'half', placeholder: '门户 MVP' },
      { key: 'updatedAt', label: '更新日期', kind: 'date', span: 'half' },
      { key: 'main', label: '正在做', kind: 'textarea', rows: 2, span: 'full' },
      { key: 'recent', label: '最近完成', kind: 'textarea', rows: 2, span: 'full' },
      { key: 'next', label: '接下来', kind: 'textarea', rows: 2, span: 'full' },
      {
        key: 'image',
        label: '近况配图',
        kind: 'mediaRef',
        mediaKind: 'image',
        span: 'full',
        hint: '显示在首页与动态页的近况卡上，可选。'
      }
    ]
  },
  {
    key: 'stack',
    title: '技术栈',
    desc: '按分组展示；每组的条目在输入框里回车添加。',
    arrayKey: 'stack',
    addLabel: '添加分组',
    itemTitleKey: 'group',
    itemFactory: () => ({ group: '', items: [] }),
    itemFields: [
      { key: 'group', label: '分组名', kind: 'text', max: 20, span: 'half', placeholder: '语言' },
      {
        key: 'items',
        label: '技术项',
        kind: 'tags',
        span: 'full',
        maxItems: 12,
        placeholder: 'Java、TypeScript… 回车添加'
      }
    ]
  },
  {
    key: 'timeline',
    title: '时间线',
    desc: '“动态”页的进展记录，最新的排在前面。',
    arrayKey: 'timeline',
    addLabel: '添加记录',
    itemTitleKey: 'title',
    itemFactory: () => ({ date: '', title: '', description: '', type: 'feature' }),
    itemFields: [
      { key: 'date', label: '时间', kind: 'text', max: 20, span: 'half', placeholder: '2026-11' },
      { key: 'type', label: '类型', kind: 'text', max: 20, span: 'half', placeholder: 'design' },
      { key: 'title', label: '标题', kind: 'text', max: 40, span: 'full' },
      { key: 'description', label: '说明', kind: 'textarea', rows: 2, max: 120, span: 'full' }
    ]
  },
  {
    key: 'contact',
    title: '联系方式',
    desc: '页脚“联系”一栏与关于页。',
    arrayKey: 'contact',
    addLabel: '添加联系方式',
    itemTitleKey: 'label',
    itemFactory: () => ({ label: '', value: '', href: '' }),
    itemFields: [
      { key: 'label', label: '名称', kind: 'text', max: 20, span: 'half', placeholder: 'GitHub' },
      { key: 'value', label: '展示值', kind: 'text', max: 60, span: 'half', placeholder: '@zengwenqi' },
      {
        key: 'href',
        label: '跳转地址',
        kind: 'text',
        span: 'full',
        placeholder: 'mailto:hello@example.dev'
      }
    ]
  },
  {
    key: 'about',
    title: '关于正文',
    desc: 'Markdown 正文用于旧版内容；「叙事编排」里有内容时优先渲染叙事块。',
    fields: [
      {
        key: 'aboutMarkdown',
        label: 'Markdown',
        kind: 'markdown',
        rows: 14,
        span: 'full',
        hint: '改动会直接写入 site.yml 的 aboutMarkdown 字段。'
      }
    ]
  }
];
