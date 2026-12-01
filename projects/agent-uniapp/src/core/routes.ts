/**
 * 跨模块跳转的唯一入口：页面路径只在这里声明。
 * 模块内跳自己的页面可以用相对常量，跳别的模块必须走这里。
 */

export const routes = {
  intro: '/modules/intro/pages/index',

  blog: {
    index: '/modules/blog/pages/index',
    post: '/modules/blog/pages/post',
    tags: '/modules/blog/pages/tags',
    tag: '/modules/blog/pages/tag',
    archive: '/modules/blog/pages/archive',
    moments: '/modules/blog/pages/moments',
    wall: '/modules/blog/pages/wall',
    music: '/modules/blog/pages/music',
    playlist: '/modules/blog/pages/playlist',
    about: '/modules/blog/pages/about',
    me: '/modules/blog/pages/me',
    author: '/modules/blog/pages/author',
    write: '/modules/blog/pages/write',
    food: '/modules/blog/pages/food',
    foodMap: '/modules/blog/pages/food-map',
    foodSpot: '/modules/blog/pages/food-spot',
    foodDetail: '/modules/blog/pages/food-detail',
    foodMine: '/modules/blog/pages/food-mine',
    foodAlbum: '/modules/blog/pages/food-album',
    foodPublish: '/modules/blog/pages/food-publish',
  },

  agent: {
    conversations: '/modules/agent/pages/conversations',
    chat: '/modules/agent/pages/chat',
    settings: '/modules/agent/pages/settings',
  },

  sso: {
    login: '/modules/sso/pages/login',
    profile: '/modules/sso/pages/profile',
  },

  common: {
    webview: '/common/webview',
  },
} as const

/** tab 页之间切换用 reLaunch，保证栈里只有一个 tab 页 */
export function switchTab(url: string) {
  uni.reLaunch({ url })
}

export function navigate(url: string) {
  uni.navigateTo({ url })
}

export function redirect(url: string) {
  uni.redirectTo({ url })
}

export function back(delta = 1) {
  uni.navigateBack({ delta })
}
