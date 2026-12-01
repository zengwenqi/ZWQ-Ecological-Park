import type { ModuleManifest } from '@/core/module'
import { routes } from '@/core/routes'

export default {
  id: 'agent',
  title: 'Agent',
  tab: { icon: '✦', route: routes.agent.conversations },
  routes: [routes.agent.conversations, routes.agent.chat, routes.agent.settings],
  enabled: true,
} satisfies ModuleManifest
