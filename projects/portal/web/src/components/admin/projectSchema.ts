import type { SectionDef } from './schema';

const STATUS_OPTIONS = [
  { label: '进行中', value: 'active' },
  { label: '开发中', value: 'wip' },
  { label: '已归档', value: 'archived' },
  { label: '筹备中', value: 'planned' }
];

/**
 * 项目清单的可编辑结构。
 * 与 ManifestService 的校验规则一一对应；新增字段时先加后端 record 字段，再在这里声明控件。
 */
export function projectSections(isNew: boolean): SectionDef[] {
  return [
    {
      key: 'basic',
      title: '基本信息',
      desc: '决定卡片与详情页的标题、状态和排序。',
      fields: [
        {
          key: 'id',
          label: 'ID（文件名）',
          kind: isNew ? 'text' : 'readonly',
          max: 32,
          span: 'half',
          placeholder: 'my-project',
          hint: isNew ? '小写字母开头，2–32 位字母、数字或短横线，创建后不可修改。' : '文件名即 ID，创建后不可修改。'
        },
        { key: 'name', label: '名称', kind: 'text', max: 40, span: 'half', placeholder: 'Agent 工作台' },
        { key: 'tagline', label: '一句话简介', kind: 'text', max: 60, span: 'full' },
        {
          key: 'description',
          label: '详细介绍',
          kind: 'textarea',
          rows: 3,
          max: 240,
          span: 'full',
          hint: '最多 240 字，卡片悬停与详情页会用到。'
        },
        {
          key: 'kind',
          label: '类型',
          kind: 'select',
          span: 'half',
          options: [
            { label: '作品', value: 'work' },
            { label: '基础设施', value: 'infra' }
          ]
        },
        { key: 'status', label: '状态', kind: 'select', span: 'half', options: STATUS_OPTIONS },
        { key: 'year', label: '年份', kind: 'number', span: 'half', min: 2000, max: 2100 },
        {
          key: 'order',
          label: '排序',
          kind: 'number',
          span: 'half',
          hint: '数字越小越靠前。'
        }
      ]
    },
    {
      key: 'links',
      title: '入口与链接',
      desc: '项目入口必填 http(s)；源码与文档可选。',
      fields: [
        {
          key: 'url',
          label: '项目入口',
          kind: 'text',
          span: 'full',
          placeholder: 'https://example.com'
        },
        {
          key: 'repo',
          label: '源码地址',
          kind: 'text',
          span: 'half',
          placeholder: 'https://github.com/...'
        },
        { key: 'docs', label: '文档地址', kind: 'text', span: 'half', placeholder: 'https://...' }
      ]
    },
    {
      key: 'flags',
      title: '展示开关',
      desc: '控制首页精选与前台可见性。',
      fields: [
        {
          key: 'featured',
          label: '精选项目',
          kind: 'switch',
          span: 'half',
          hint: '首页优先展示，并带精选标记。'
        },
        {
          key: 'sso',
          label: '已接入统一身份',
          kind: 'switch',
          span: 'half',
          hint: '详情页展示 SSO 标记。'
        },
        {
          key: 'hidden',
          label: '在前台隐藏',
          kind: 'switch',
          span: 'half',
          hint: '文件与后台仍保留，前台不展示。'
        }
      ]
    },
    {
      key: 'visual',
      title: '封面与视觉',
      desc: '封面建议 16:9；技术栈最多 8 项。',
      fields: [
        {
          key: 'cover',
          label: '封面',
          kind: 'mediaRef',
          mediaKind: 'image',
          span: 'full',
          hint: '从媒体库选择；建议 16:9，会自动生成缩略图与 srcset。'
        },
        { key: 'accent', label: '主题色', kind: 'color', span: 'half', hint: '六位十六进制，例如 #8ea2ff。' },
        {
          key: 'stack',
          label: '技术栈',
          kind: 'tags',
          span: 'full',
          maxItems: 8,
          placeholder: 'Vue、Spring Boot… 回车添加'
        }
      ]
    },
    {
      key: 'gallery',
      title: '图库',
      desc: '展示在详情页，可混合图片与视频，最多 12 项。',
      arrayKey: 'gallery',
      maxItems: 12,
      addLabel: '添加媒体',
      itemTitleKey: 'caption',
      itemFactory: () => ({ media: null, caption: '', credit: '' }),
      itemFields: [
        {
          key: 'media',
          label: '素材',
          kind: 'mediaRef',
          mediaKind: 'any',
          span: 'full',
          hint: '视频会自动按视频渲染。'
        },
        { key: 'caption', label: '说明', kind: 'text', max: 80, span: 'half', placeholder: '可选' },
        { key: 'credit', label: '版权 / 摄影', kind: 'text', max: 120, span: 'half', placeholder: '可选' }
      ]
    },
    {
      key: 'story',
      title: '案例叙事',
      desc: '用图文、全幅图、数据与引言讲述这个项目的来龙去脉，展示在详情页图库下方。',
      fields: [
        {
          key: 'story',
          label: '叙事块',
          kind: 'blocks',
          span: 'full',
          maxItems: 30,
          hint: '每块只描述语义，排版由前台设计系统统一决定。'
        }
      ]
    },
    {
      key: 'related',
      title: '相关链接',
      desc: '最多 4 个，展示在详情页。',
      arrayKey: 'links',
      maxItems: 4,
      addLabel: '添加链接',
      itemTitleKey: 'label',
      itemFactory: () => ({ label: '', url: '' }),
      itemFields: [
        { key: 'label', label: '名称', kind: 'text', max: 20, span: 'half', placeholder: '设计稿' },
        { key: 'url', label: '地址', kind: 'text', span: 'half', placeholder: 'https://...' }
      ]
    }
  ];
}
