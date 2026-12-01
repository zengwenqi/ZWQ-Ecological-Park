import type { ModuleManifest } from '@/core/module'
import blogModule from '@/modules/blog/module'
import agentModule from '@/modules/agent/module'
import ssoModule from '@/modules/sso/module'
import introModule from '@/modules/intro/module'

/** shell 只聚合清单，模块本身不反向依赖 shell */
export const moduleList: ModuleManifest[] = [introModule, blogModule, agentModule, ssoModule]

export const enabledModules = moduleList.filter((item) => item.enabled)
