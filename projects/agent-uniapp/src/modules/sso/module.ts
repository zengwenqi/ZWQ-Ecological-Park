import type { ModuleManifest } from '@/core/module'
import { routes } from '@/core/routes'

export default {
  id: 'sso',
  title: '我的',
  tab: { icon: '◉', route: routes.sso.profile },
  routes: [routes.sso.login, routes.sso.profile],
  enabled: true,
} satisfies ModuleManifest
