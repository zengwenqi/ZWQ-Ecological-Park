<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { api, errorText } from '@/api';
import Avatar from '@/components/Avatar.vue';
import Icon from '@/components/Icon.vue';
import { displayName, formatDate, loadSession, logout, session } from '@/session';

interface ClientCard {
  clientId: string;
  name: string;
  homepage: string;
  description: string;
  covered?: boolean;
}

const apps = ref<ClientCard[]>([]);
const loadingApps = ref(true);
const appsError = ref('');
const loggingOut = ref(false);
const pendingCount = ref(0);

const coveredCount = computed(() => apps.value.filter((item) => item.covered).length);

async function loadApps() {
  loadingApps.value = true;
  appsError.value = '';
  try {
    const data = await api<{ items: ClientCard[] }>('/api/clients');
    apps.value = data.items ?? [];
  } catch (error) {
    appsError.value = errorText(error, '站点列表加载失败');
  } finally {
    loadingApps.value = false;
  }
}

function initial(name: string): string {
  return (name || 'A').trim().slice(0, 1).toUpperCase();
}

/** 进入节点时带上 sso=auto：站点据此自动完成单点登录，不用再点一次登录 */
function entryHref(homepage: string): string {
  if (!homepage) return '';
  const sep = homepage.includes('?') ? '&' : '?';
  return homepage.includes('sso=') ? homepage : `${homepage}${sep}sso=auto`;
}

async function doLogout() {
  loggingOut.value = true;
  try {
    await logout();
    await loadApps();
  } finally {
    loggingOut.value = false;
  }
}

onMounted(async () => {
  await loadSession();
  await loadApps();
  if (session.user?.role === 'admin') {
    try {
      const data = await api<{ overview: { pendingClients: number } }>('/api/admin/overview');
      pendingCount.value = data.overview?.pendingClients ?? 0;
    } catch {
      pendingCount.value = 0;
    }
  }
});
</script>

<template>
  <div class="home">
    <!-- 第一屏：身份总览 -->
    <section class="hero-grid">
      <article class="block hero-block fade-up">
        <header class="block-head">
          <span class="block-idx">00</span>
          <span class="block-title">Identity Twin</span>
          <span class="block-tools">
            <span class="chip chip-gold">统一身份</span>
          </span>
        </header>
        <div class="block-body hero-body">
          <h1 class="title">一个账号，<br />映射到所有站点。</h1>
          <p class="sub hero-sub">
            身份在中心只存在一份，各站点持有的是它的受权副本。
            站点之间传递一次性授权码，而不是你的密码。
          </p>
          <div class="hero-actions">
            <template v-if="session.loggedIn">
              <RouterLink to="/account" class="btn btn-primary">
                进入账号中心
                <Icon name="arrow" :size="15" />
              </RouterLink>
              <RouterLink v-if="session.user?.role === 'admin'" to="/admin" class="btn btn-ghost">
                <Icon name="shield" :size="15" />
                管理台{{ pendingCount ? `（${pendingCount}）` : '' }}
              </RouterLink>
              <button type="button" class="btn btn-ghost" :disabled="loggingOut" @click="doLogout">
                <span v-if="loggingOut" class="spin" />
                <span v-else>退出登录</span>
              </button>
            </template>
            <template v-else>
              <RouterLink to="/login" class="btn btn-primary">
                登录身份中心
                <Icon name="arrow" :size="15" />
              </RouterLink>
              <RouterLink to="/register" class="btn btn-ghost">创建账号</RouterLink>
            </template>
          </div>
          <ul class="facts">
            <li><Icon name="shield" :size="14" />密码只在中心输入</li>
            <li><Icon name="key" :size="14" />授权码 60 秒一次性</li>
            <li><Icon name="logout" :size="14" />登出即全站失效</li>
          </ul>
        </div>
      </article>

      <article class="block session-block fade-up delay-1">
        <header class="block-head">
          <span class="block-idx">01</span>
          <span class="block-title">会话状态</span>
          <span class="block-tools">
            <span v-if="session.loggedIn" class="chip chip-ok"><span class="dot-live" /> 在线</span>
            <span v-else class="chip">未登录</span>
          </span>
        </header>

        <div class="block-body">
          <template v-if="session.loggedIn && session.user">
            <div class="session-id">
              <Avatar :user="session.user" :size="46" />
              <div class="session-name">
                <strong>{{ displayName }}</strong>
                <span class="mono dim">@{{ session.user.username }}</span>
              </div>
            </div>

            <dl class="kv-list session-kv">
              <div>
                <dt>邮箱</dt>
                <dd>{{ session.user.email }}</dd>
              </div>
              <div>
                <dt>角色</dt>
                <dd>{{ session.user.role === 'admin' ? 'ADMIN' : 'MEMBER' }}</dd>
              </div>
              <div>
                <dt>本次登录</dt>
                <dd>{{ formatDate(session.loginAt) }}</dd>
              </div>
              <div>
                <dt>身份 ID</dt>
                <dd>{{ session.user.id.slice(0, 12) }}</dd>
              </div>
            </dl>

            <div class="session-actions">
              <RouterLink to="/account" class="btn btn-ghost btn-sm">资料与安全</RouterLink>
              <RouterLink to="/account?tab=apps" class="btn btn-ghost btn-sm">授权管理</RouterLink>
            </div>
          </template>

          <template v-else>
            <div class="session-off">
              <span class="off-mark"><Icon name="shield" :size="18" /></span>
              <div>
                <strong>当前没有活动会话</strong>
                <p class="hint">登录后，这些站点都不再需要单独输入密码。</p>
              </div>
            </div>
            <dl class="kv-list session-kv">
              <div>
                <dt>已接入节点</dt>
                <dd>{{ loadingApps ? '—' : apps.length }}</dd>
              </div>
              <div>
                <dt>已授权节点</dt>
                <dd>{{ loadingApps ? '—' : coveredCount }}</dd>
              </div>
              <div>
                <dt>会话有效期</dt>
                <dd>12 H</dd>
              </div>
            </dl>
            <div class="session-actions">
              <RouterLink to="/login" class="btn btn-primary btn-sm">立即登录</RouterLink>
              <RouterLink to="/register" class="btn btn-ghost btn-sm">注册新账号</RouterLink>
            </div>
          </template>
        </div>
      </article>
    </section>

    <!-- 接入节点 -->
    <section class="section fade-up delay-2">
      <header class="section-bar">
        <span class="section-no">01</span>
        <h2>接入节点</h2>
        <span class="section-desc">已注册的站点 · {{ loadingApps ? '读取中' : `${coveredCount}/${apps.length} 已授权` }}</span>
      </header>

      <div v-if="loadingApps" class="state-row"><span class="spin" /> 正在读取节点清单…</div>
      <div v-else-if="appsError" class="notice notice-error">{{ appsError }}</div>
      <div v-else class="apps-grid">
        <article v-for="(app, index) in apps" :key="app.clientId" class="block app-card">
          <header class="block-head">
            <span class="block-idx">{{ String(index + 1).padStart(2, '0') }}</span>
            <span class="block-title">Node</span>
            <span class="block-tools">
              <span v-if="app.covered" class="chip chip-ok">已授权</span>
              <span v-else class="chip">未授权</span>
            </span>
          </header>
          <div class="block-body app-body">
            <div class="app-title">
              <span class="app-initial">{{ initial(app.name) }}</span>
              <h3>{{ app.name }}</h3>
            </div>
            <p class="app-desc">{{ app.description || '已接入统一身份' }}</p>
          </div>
          <div class="block-foot">
            <span class="mono dim app-cid">{{ app.clientId }}</span>
            <a v-if="app.homepage" class="app-go" :href="entryHref(app.homepage)" target="_blank" rel="noreferrer">
              进入
              <Icon name="external" :size="12" />
            </a>
            <span v-else class="dim app-go">待开放</span>
          </div>
        </article>
      </div>
    </section>

    <!-- 握手时序 -->
    <section class="section fade-up delay-3">
      <header class="section-bar">
        <span class="section-no">02</span>
        <h2>握手时序</h2>
        <span class="section-desc">标准 OIDC 授权码流程 · 站点不接触口令</span>
      </header>

      <ol class="flow-grid">
        <li class="block flow-step">
          <header class="block-head">
            <span class="block-idx">01</span>
            <span class="block-title">Request</span>
          </header>
          <div class="block-body">
            <h3>站点发起</h3>
            <p>点击「登录」后，站点把你的浏览器指向身份中心，并声明自己的回跳标识。</p>
          </div>
        </li>
        <li class="block flow-step">
          <header class="block-head">
            <span class="block-idx">02</span>
            <span class="block-title">Authorize</span>
          </header>
          <div class="block-body">
            <h3>确认身份</h3>
            <p>在这里登录并确认授权范围，授权码与 PKCE 校验值绑定，只对本次请求有效。</p>
          </div>
        </li>
        <li class="block flow-step">
          <header class="block-head">
            <span class="block-idx">03</span>
            <span class="block-title">Exchange</span>
          </header>
          <div class="block-body">
            <h3>返回站点</h3>
            <p>站点用授权码换取令牌并验签，之后每个请求都带着这张短期副本。</p>
          </div>
        </li>
      </ol>
    </section>

    <!-- 运行参数 -->
    <section class="section">
      <header class="section-bar">
        <span class="section-no">03</span>
        <h2>运行参数</h2>
        <span class="section-desc">身份中心当前生效的安全基线</span>
      </header>

      <div class="param-grid">
        <article class="block param">
          <div class="block-body">
            <span class="metric-label">签名算法</span>
            <strong class="param-value">RS256</strong>
            <span class="hint">站点凭公钥验签，不共享密钥</span>
          </div>
        </article>
        <article class="block param">
          <div class="block-body">
            <span class="metric-label">令牌副本</span>
            <strong class="param-value">J W K S</strong>
            <span class="hint">密钥轮换时旧签名仍可验证</span>
          </div>
        </article>
        <article class="block param">
          <div class="block-body">
            <span class="metric-label">授权撤销</span>
            <strong class="param-value">即时</strong>
            <span class="hint">在账号中心收回后，下轮需重新确认</span>
          </div>
        </article>
      </div>
    </section>
  </div>
</template>

<style scoped>
.home {
  display: flex;
  flex-direction: column;
  gap: 22px;
}

/* 第一屏 */
.hero-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.3fr) minmax(300px, 0.7fr);
  gap: 12px;
  align-items: stretch;
}

.hero-block {
  min-height: 292px;
}

.hero-body {
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: clamp(22px, 3vw, 34px);
}

.hero-sub {
  margin-top: 14px;
  max-width: 52ch;
}

.hero-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 24px;
}

.facts {
  list-style: none;
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  margin: 24px 0 0;
  padding: 14px 0 0;
  border-top: 1px dashed var(--line);
  color: var(--ink-3);
  font-size: 11.5px;
}

.facts li {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.facts svg {
  color: var(--signal);
  opacity: 0.8;
}

.session-block .block-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.session-id {
  display: flex;
  align-items: center;
  gap: 11px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
}

.session-name {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
  min-width: 0;
}

.session-name strong {
  font-size: 15px;
  font-weight: 600;
}

.session-kv {
  flex: 1;
}

.session-actions {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: auto;
  padding-top: 4px;
}

.session-off {
  display: flex;
  gap: 11px;
  align-items: flex-start;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
}

.session-off strong {
  font-size: 13px;
  font-weight: 600;
}

.off-mark {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: var(--surface-2);
  color: var(--ink-3);
  flex: none;
}

/* 分节标题条 */
.section {
  display: flex;
  flex-direction: column;
}

.section-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--line);
  margin-bottom: 10px;
}

.section-no {
  font-size: 10.5px;
  font-weight: 600;
  color: var(--signal);
  border-radius: 6px;
  background: var(--signal-soft);
  padding: 1px 7px;
}

.section-bar h2 {
  font-size: 13px;
  font-weight: 620;
  letter-spacing: 0.01em;
}

.section-desc {
  margin-left: auto;
  font-size: 11.5px;
  color: var(--ink-4);
}

.state-row {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 18px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  color: var(--ink-3);
  font-size: 12.5px;
}

/* 节点卡片 */
.apps-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(268px, 1fr));
  gap: 12px;
}

.app-card {
  transition: border-color 0.14s ease;
}

.app-card:hover {
  border-color: var(--signal-line);
}

.app-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px;
}

.app-title {
  display: flex;
  align-items: center;
  gap: 9px;
}

.app-initial {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  font-family: var(--font-mono);
  font-size: 13px;
  font-weight: 600;
  color: var(--signal);
  background: var(--signal-soft);
  border: 1px solid var(--signal-line);
  flex: none;
}

.app-title h3 {
  font-size: 14px;
  font-weight: 600;
  letter-spacing: -0.005em;
}

.app-desc {
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.6;
  min-height: 38px;
}

.app-cid {
  font-size: 10.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.app-go {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11.5px;
  color: var(--signal);
  font-weight: 500;
  white-space: nowrap;
}

.app-go:hover {
  color: var(--signal-2);
}

/* 时序 */
.flow-grid {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.flow-step .block-body {
  padding: 14px;
}

.flow-step h3 {
  font-size: 13.5px;
  font-weight: 600;
  margin-bottom: 6px;
}

.flow-step p {
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.68;
}

/* 参数 */
.param-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.param .block-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 15px;
}

.param-value {
  font-family: var(--font-mono);
  font-size: 20px;
  font-weight: 600;
  letter-spacing: 0.04em;
  font-variant-numeric: tabular-nums;
}

@media (max-width: 1000px) {
  .hero-grid {
    grid-template-columns: 1fr;
  }
  .hero-block {
    min-height: 0;
  }
  .flow-grid,
  .param-grid {
    grid-template-columns: 1fr;
  }
  .section-bar {
    flex-wrap: wrap;
  }
  .section-desc {
    margin-left: 0;
    width: 100%;
  }
}
</style>
