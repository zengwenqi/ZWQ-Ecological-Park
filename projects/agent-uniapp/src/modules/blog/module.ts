import type { ModuleManifest } from '@/core/module'
import { routes } from '@/core/routes'

export default {
  id: 'blog',
  title: '博客',
  tab: { icon: '✎', route: routes.blog.index },
  routes: [
    routes.blog.index,
    routes.blog.post,
    routes.blog.tags,
    routes.blog.tag,
    routes.blog.archive,
    routes.blog.moments,
  ],
  enabled: true,
} satisfies ModuleManifest
