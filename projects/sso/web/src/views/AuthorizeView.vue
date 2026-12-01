<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import { api, errorText } from '@/api';
import Avatar from '@/components/Avatar.vue';
import Icon from '@/components/Icon.vue';
import { rsaEncrypt, warmPublicKey } from '@/crypto';
import { applyUser, loadSession, logout, type PendingInfo, type User } from '@/session';

const route = useRoute();

const requestId = computed(() => (typeof route.query.request_id === 'string' ? route.query.request_id : ''));
const pending = ref<PendingInfo | null>(null);
const loading = ref(true);
const loadError = ref('');
const expired = ref(false);

const account = ref('');
const password = ref('');
const remember = ref(true);
const loginError = ref('');
const loggingIn = ref(false);
const approving = ref(false);
const jumping = ref<{ url: string; name: string } | null>(null);

const clientName = computed(() => pending.value?.client.name || '应用');
const authorized = computed(() => Boolean(pending.value?.authorized));
const needLogin = computed(() => pending.value && !pending.value.loggedIn);
/** 该站点是否为用户自助确认制（由管理员在管理台按站点设置） */
const selfService = computed(() => pending.value?.client.requireGrant === false);

async function load() {
  loading.value = true;
  loadError.value = '';
  if (!requestId.value) {
    expired.value = true;
    loadError.value = '缺少登录请求参数，请回到应用重新点击登录。';
    loading.value = false;
    return;
  }
  try {
    pending.value = await api<PendingInfo>(`/api/oidc/pending?request_id=${encodeURIComponent(requestId.value)}`);
    if (!pending.value.loggedIn) {
      account.value = pending.value.loginHint || '';
    }
  } catch (error) {
    expired.value = true;
    loadError.value = errorText(error, '登录请求已失效');
  } finally {
    loading.value = false;
  }
}

async function doLogin() {
  if (loggingIn.value) return;
  loginError.value = '';
  if (!account.value.trim() || !password.value) {
    loginError.value = '请输入账号和密码';
    return;
  }
  loggingIn.value = true;
  try {
    const encrypted = await rsaEncrypt(password.value);
    const data = await api<{ user: User }>('/api/auth/login', {
      method: 'POST',
      body: { account: account.value.trim(), password: encrypted, remember: remember.value }
    });
    applyUser(data.user);
    await load();
  } catch (error) {
    loginError.value = errorText(error, '登录失败');
    password.value = '';
  } finally {
    loggingIn.value = false;
  }
}

async function approve() {
  if (approving.value) return;
  approving.value = true;
  try {
    const data = await api<{ redirect: string }>('/api/oidc/approve', {
      method: 'POST',
      body: { requestId: requestId.value }
    });
    jump(data.redirect);
  } catch (error) {
    loginError.value = errorText(error, '授权失败');
    approving.value = false;
  }
}

/** 返回应用：按 OIDC 规范回 access_denied，应用会展示「取消了登录」 */
async function deny() {
  if (approving.value) return;
  approving.value = true;
  try {
    const data = await api<{ redirect: string }>('/api/oidc/deny', {
      method: 'POST',
      body: { requestId: requestId.value }
    });
    jump(data.redirect);
  } catch (error) {
    loginError.value = errorText(error, '操作失败');
    approving.value = false;
  }
}

function jump(url: string) {
  jumping.value = { url, name: clientName.value };
  window.setTimeout(() => {
    window.location.replace(url);
  }, 950);
}

async function switchAccount() {
  await logout();
  password.value = '';
  await load();
}

onMounted(async () => {
  void warmPublicKey();
  await loadSession();
  await load();
});
</script>

<template>
  <div class="authz">
    <article v-if="loading" class="block state-block fade-up">
      <div class="block-body state-body">
        <span class="spin" />
        正在核对这次登录请求…
      </div>
    </article>

    <article v-else-if="expired" class="block state-block fade-up">
      <div class="block-body state-body">
        <span class="state-icon state-icon-warn"><Icon name="warning" :size="20" /></span>
        <h1 class="title-sm">这次登录请求没法继续</h1>
        <p class="sub">{{ loadError }}</p>
        <div class="state-actions">
          <RouterLink to="/" class="btn btn-ghost">回到身份中心</RouterLink>
          <RouterLink to="/login" class="btn btn-primary">重新登录</RouterLink>
        </div>
      </div>
    </article>

    <!-- 未授权：管理员未开通该账号的访问权限 -->
    <article v-else-if="!needLogin && !selfService && !authorized" class="block state-block fade-up">
      <div class="block-body state-body">
        <span class="state-icon state-icon-lock"><Icon name="lock" :size="20" /></span>
        <h1 class="title-sm">暂无 {{ clientName }} 的访问权限</h1>
        <p class="sub">
          本站采用管理员授权制：由管理员为账号开通各站点的登录权限，用户无法自行申请。
        </p>
        <div v-if="pending?.user" class="account-row">
          <Avatar :user="pending.user" :size="40" />
          <div class="account-id">
            <strong>{{ pending.user.nickname || pending.user.username }}</strong>
            <span class="mono">@{{ pending.user.username }}</span>
          </div>
        </div>
        <p class="hint">如需访问该应用，请联系管理员在管理台为你开通授权。</p>
        <div class="state-actions">
          <RouterLink to="/" class="btn btn-primary">回到身份中心</RouterLink>
          <button type="button" class="btn btn-ghost" :disabled="approving" @click="deny">
            返回 {{ clientName }}
          </button>
        </div>
      </div>
    </article>

    <div v-else-if="pending" class="consent-grid">
      <!-- 左：应用与授权范围 -->
      <article class="block consent-main fade-up">
        <div class="block-body consent-body">
          <div class="client-head">
            <span class="client-glyph">{{ pending.client.initial }}</span>
            <div class="client-id">
              <h1 class="title-sm">
                {{ clientName }}
              </h1>
              <span class="client-tag">已接入统一身份</span>
            </div>
          </div>

          <p v-if="pending.client.description" class="sub client-desc">{{ pending.client.description }}</p>

          <div class="scope-block">
            <h2 class="scope-title">
              {{ selfService ? '本次将共享给应用的信息' : '管理员为你开通的访问范围' }}
            </h2>
            <ul class="scope-list">
              <li v-for="scope in pending.scopes" :key="scope.key">
                <span class="scope-check"><Icon name="check" :size="11" /></span>
                <div>
                  <strong>{{ scope.label }}</strong>
                  <span>{{ scope.detail }}</span>
                </div>
              </li>
            </ul>
          </div>

          <p class="hint scope-note">
            {{
              selfService
                ? '该站点无需管理员开通，由你确认后即可进入；登录过程不会向任何站点泄露你的密码。'
                : '授权由管理员开通，登录过程不会向任何站点泄露你的密码。'
            }}<span v-if="pending.client.homepage">
              你也可以先去
              <a class="link" :href="pending.client.homepage" target="_blank" rel="noreferrer">{{ clientName }}</a>
              看看。</span
            >
          </p>
        </div>
      </article>

      <!-- 右：登录或进入 -->
      <article class="block consent-side fade-up delay-1">
        <div class="block-body side-body">
          <template v-if="needLogin">
            <h2 class="side-title">登录以继续</h2>
            <p class="hint">
              {{
                selfService
                  ? '使用 AgentHub 统一身份登录，登录后由你确认是否进入该应用。'
                  : '使用 AgentHub 统一身份登录，登录后系统会核对管理员是否已为你开通该应用。'
              }}
            </p>

            <form class="form" @submit.prevent="doLogin">
              <div class="field">
                <label class="field-label" for="authz-account">账号或邮箱</label>
                <input
                  id="authz-account"
                  v-model="account"
                  class="input"
                  type="text"
                  autocomplete="username"
                  placeholder="输入账号"
                  spellcheck="false"
                />
              </div>
              <div class="field">
                <label class="field-label" for="authz-password">密码</label>
                <input
                  id="authz-password"
                  v-model="password"
                  class="input"
                  type="password"
                  autocomplete="current-password"
                  placeholder="输入密码"
                />
              </div>

              <div class="form-row">
                <label class="check">
                  <input v-model="remember" type="checkbox" />
                  保持登录
                </label>
                <RouterLink class="link" :to="{ path: '/register', query: { request_id: requestId } }">
                  创建新账号
                </RouterLink>
              </div>

              <div v-if="loginError" class="notice notice-error">{{ loginError }}</div>

              <button type="submit" class="btn btn-primary btn-block" :disabled="loggingIn">
                <span v-if="loggingIn" class="spin" />
                <span v-else>登录并继续</span>
              </button>
            </form>
          </template>

          <template v-else>
            <h2 class="side-title">{{ selfService ? '确认进入' : '进入' }} {{ clientName }}</h2>
            <p class="hint">
              {{
                selfService
                  ? '该站点为自助访问，确认后即可进入，无需联系管理员。'
                  : '管理员已授权你的账号访问该应用。'
              }}
            </p>

            <div v-if="pending.user" class="account-row">
              <Avatar :user="pending.user" :size="40" />
              <div class="account-id">
                <strong>{{ pending.user.nickname || pending.user.username }}</strong>
                <span class="mono">@{{ pending.user.username }}</span>
              </div>
              <button type="button" class="btn btn-quiet btn-sm" @click="switchAccount">切换</button>
            </div>

            <div v-if="loginError" class="notice notice-error side-notice">{{ loginError }}</div>

            <div class="side-actions">
              <button type="button" class="btn btn-primary btn-block" :disabled="approving" @click="approve">
                <span v-if="approving" class="spin" />
                <span v-else>{{ selfService ? '同意并进入' : '以该身份进入' }}</span>
              </button>
              <button type="button" class="btn btn-ghost btn-block" :disabled="approving" @click="deny">
                取消登录
              </button>
            </div>

            <p class="hint side-tip">
              <template v-if="selfService">
                确认记录可在
                <RouterLink class="link" to="/account?tab=apps">账号中心</RouterLink>
                查看并收回；管理员也可将该站点改回管理员授权制。
              </template>
              <template v-else>
                管理员可随时在管理台收回这项授权；你也可以在
                <RouterLink class="link" to="/account?tab=apps">账号中心</RouterLink>
                查看已开通的应用。
              </template>
            </p>
          </template>
        </div>
      </article>
    </div>

    <!-- 跳回应用的过渡层（不展示任何地址） -->
    <div v-if="jumping" class="jump-layer">
      <div class="jump-box">
        <span class="jump-spin" aria-hidden="true" />
        <h2 class="jump-title">正在进入 {{ jumping.name }}</h2>
        <p class="hint">正在把本次会话交给该应用。</p>
        <div class="jump-track"><span /></div>
        <a class="jump-link" :href="jumping.url">没有自动跳转？点这里继续</a>
      </div>
    </div>
  </div>
</template>

<style scoped>
.authz {
  display: flex;
  justify-content: center;
}

.state-block {
  width: 100%;
  max-width: 520px;
}

.state-body {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 12px;
  padding: 26px;
  color: var(--ink-2);
}

.state-icon {
  width: 40px;
  height: 40px;
  display: grid;
  place-items: center;
  border-radius: 12px;
  flex: none;
}

.state-icon-warn {
  background: var(--warn-soft);
  color: var(--warn);
}

.state-icon-lock {
  background: var(--surface-3);
  color: var(--ink-3);
}

.state-actions {
  display: flex;
  gap: 10px;
  margin-top: 8px;
  flex-wrap: wrap;
}

.consent-grid {
  width: 100%;
  max-width: 980px;
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(320px, 0.92fr);
  gap: 16px;
  align-items: stretch;
}

.consent-body {
  padding: clamp(22px, 3vw, 32px);
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.client-head {
  display: flex;
  align-items: flex-start;
  gap: 14px;
}

.client-glyph {
  width: 46px;
  height: 46px;
  display: grid;
  place-items: center;
  font-size: 20px;
  font-weight: 600;
  color: var(--signal);
  background: var(--signal-soft);
  border-radius: 14px;
  flex: none;
}

.client-id {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.client-tag {
  display: inline-block;
  width: fit-content;
  font-size: 11px;
  color: var(--ink-4);
  background: var(--surface-2);
  border-radius: 999px;
  padding: 2px 10px;
}

.client-desc {
  max-width: 46ch;
}

.scope-block {
  border: 1px solid var(--line);
  background: var(--surface-2);
  border-radius: var(--radius-lg);
  overflow: hidden;
}

.scope-title {
  font-size: 12.5px;
  color: var(--ink-3);
  padding: 11px 16px;
  border-bottom: 1px solid var(--line);
  font-weight: 600;
}

.scope-list {
  list-style: none;
  margin: 0;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.scope-list li {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}

.scope-check {
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border-radius: 999px;
  background: var(--signal-soft);
  color: var(--signal);
  flex: none;
  margin-top: 2px;
}

.scope-list div {
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.scope-list strong {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink);
}

.scope-list span {
  font-size: 11.5px;
  color: var(--ink-4);
}

.scope-note {
  margin-top: auto;
}

.side-body {
  padding: clamp(22px, 3vw, 28px);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.side-title {
  font-size: 18px;
  font-weight: 640;
  letter-spacing: -0.01em;
}

.account-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  border-radius: var(--radius-md);
}

.account-id {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
  min-width: 0;
  flex: 1;
}

.account-id strong {
  font-size: 13px;
  font-weight: 600;
}

.account-id span {
  font-size: 10.5px;
  color: var(--ink-4);
  overflow: hidden;
  text-overflow: ellipsis;
}

.side-notice {
  font-size: 11.5px;
}

.side-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: auto;
  padding-top: 4px;
}

.side-tip {
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.link {
  color: var(--signal);
  font-weight: 500;
}

.link:hover {
  color: var(--signal-2);
}

/* 过渡层 */
.jump-layer {
  position: fixed;
  inset: 0;
  z-index: 30;
  display: grid;
  place-items: center;
  background: rgba(246, 247, 249, 0.88);
  backdrop-filter: blur(4px);
}

.jump-box {
  width: min(360px, calc(100vw - 40px));
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 32px 26px 26px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 16px;
  box-shadow: var(--shadow-pop);
  text-align: center;
}

.jump-spin {
  width: 30px;
  height: 30px;
  border: 2px solid var(--line);
  border-top-color: var(--signal);
  border-radius: 999px;
  animation: turn 0.85s linear infinite;
  margin-bottom: 10px;
}

@keyframes turn {
  to {
    transform: rotate(360deg);
  }
}

.jump-title {
  font-size: 17px;
  font-weight: 640;
  letter-spacing: -0.01em;
}

.jump-track {
  width: 100%;
  height: 4px;
  background: var(--surface-3);
  border-radius: 999px;
  overflow: hidden;
  margin-top: 12px;
}

.jump-track span {
  display: block;
  height: 100%;
  width: 38%;
  background: var(--signal);
  border-radius: 999px;
  animation: slide 1.1s ease-in-out infinite;
}

@keyframes slide {
  0% {
    transform: translateX(-110%);
  }
  100% {
    transform: translateX(280%);
  }
}

.jump-link {
  margin-top: 10px;
  font-size: 11.5px;
  color: var(--signal);
}

.jump-link:hover {
  color: var(--signal-2);
  text-decoration: underline;
}

@media (max-width: 900px) {
  .consent-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 620px) {
  .consent-body {
    padding: 18px 16px;
    gap: 16px;
  }
  .state-actions .btn {
    flex: 1 1 100%;
    justify-content: center;
  }
}
</style>
