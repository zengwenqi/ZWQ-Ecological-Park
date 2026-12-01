import type { ModuleManifest } from '@/core/module'
import { routes } from '@/core/routes'

export default {
  id: 'intro',
  title: '首页',
  tab: { icon: '⌂', route: routes.intro },
  routes: [routes.intro],
  enabled: true,
} satisfies ModuleManifest
