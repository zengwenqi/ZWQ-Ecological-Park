<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { api, errorText } from '@/api';
import Icon from '@/components/Icon.vue';
import { rsaEncrypt, warmPublicKey } from '@/crypto';
import { applyUser, displayName, loadSession, session, type User } from '@/session';

const route = useRoute();
const router = useRouter();

const account = ref(typeof route.query.account === 'string' ? route.query.account : '');
const password = ref('');
const remember = ref(true);
const loading = ref(false);
const error = ref('');
const loggedOut = computed(() => route.query.loggedOut === '1');
const redirect = computed(() => (typeof route.query.redirect === 'string' ? route.query.redirect : '/account'));

async function submit() {
  if (loading.value) return;
  error.value = '';
  if (!account.value.trim() || !password.value) {
    error.value = '请输入账号和密码';
    return;
  }
  loading.value = true;
  try {
    // 密码在浏览器内 RSA 加密后再出网，服务端只收到 AH1 密文
    const encrypted = await rsaEncrypt(password.value);
    const data = await api<{ user: User }>('/api/auth/login', {
      method: 'POST',
      body: { account: account.value.trim(), password: encrypted, remember: remember.value }
    });
    applyUser(data.user);
    await router.replace(redirect.value);
  } catch (e) {
    error.value = errorText(e, '登录失败');
    password.value = '';
  } finally {
    loading.value = false;
  }
}

function goAccount() {
  void router.replace(redirect.value);
}

onMounted(async () => {
  void warmPublicKey();
  await loadSession();
  if (!account.value && typeof route.query.login_hint === 'string') {
    account.value = route.query.login_hint;
  }
});
</script>

<template>
  <div class="login-grid">
    <article class="block auth-block fade-up">
      <header class="block-head">
        <span class="block-idx">01</span>
        <span class="block-title">Secure sign-in</span>
        <span class="block-tools">
          <span class="chip"><Icon name="lock" :size="10" /> RSA-2048</span>
        </span>
      </header>

      <div class="block-body auth-body">
        <div class="auth-head">
          <h1 class="title">欢迎回来</h1>
          <p class="sub">用统一身份登录，之后进入各站点无需重复输入密码。</p>
        </div>

        <div v-if="loggedOut" class="notice notice-info">已退出登录，各站点会话均已结束。</div>

        <template v-if="session.loggedIn && session.user">
          <div class="signed">
            <span class="chip chip-ok"><span class="dot-live" /> 会话在线</span>
            <h2 class="title-sm">{{ displayName }}</h2>
            <p class="mono dim">@{{ session.user.username }} · {{ session.user.email }}</p>
            <div class="signed-actions">
              <button type="button" class="btn btn-primary" @click="goAccount">
                继续
                <Icon name="arrow" :size="15" />
              </button>
              <RouterLink to="/" class="btn btn-ghost">回到首页</RouterLink>
            </div>
          </div>
        </template>

        <form v-else class="form" @submit.prevent="submit">
          <div class="field">
            <label class="field-label" for="account">账号或邮箱</label>
            <input
              id="account"
              v-model="account"
              class="input"
              type="text"
              autocomplete="username"
              placeholder="admin 或 admin@agenthub.local"
              spellcheck="false"
            />
          </div>

          <div class="field">
            <label class="field-label" for="password">密码</label>
            <input
              id="password"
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
              在这台设备上保持登录
            </label>
            <RouterLink class="link" to="/forgot-password">忘记密码？</RouterLink>
          </div>

          <p class="hint signup-hint">
            还没有账号？<RouterLink class="link" to="/register">立即注册</RouterLink>
          </p>

          <div v-if="error" class="notice notice-error">{{ error }}</div>

          <button type="submit" class="btn btn-primary btn-block" :disabled="loading">
            <span v-if="loading" class="spin" />
            <span v-else>登录</span>
          </button>

          <p class="hint login-tip">密码在浏览器内完成 RSA 加密后才提交，明文不离开本机；接入站点只收到昵称、邮箱与头像。</p>
        </form>
      </div>
    </article>

    <div class="side">
      <article class="block fade-up delay-1">
        <header class="block-head">
          <span class="block-idx">02</span>
          <span class="block-title">校验链路</span>
        </header>
        <div class="block-body">
          <ol class="chain">
            <li>
              <span class="chain-no">01</span>
              <div>
                <strong>口令校验</strong>
                <span>密码只在本节点比对，不落站点</span>
              </div>
            </li>
            <li>
              <span class="chain-no">02</span>
              <div>
                <strong>签发授权码</strong>
                <span>与 PKCE 校验值绑定，60 秒失效</span>
              </div>
            </li>
            <li>
              <span class="chain-no">03</span>
              <div>
                <strong>站点换票</strong>
                <span>换取短期令牌，凭公钥验签</span>
              </div>
            </li>
          </ol>
        </div>
      </article>

      <article class="block fade-up delay-2">
        <header class="block-head">
          <span class="block-idx">03</span>
          <span class="block-title">节点参数</span>
        </header>
        <div class="block-body">
          <dl class="kv-list">
            <div>
              <dt>会话模式</dt>
              <dd>SSO COOKIE</dd>
            </div>
            <div>
              <dt>令牌签名</dt>
              <dd>RS256</dd>
            </div>
            <div>
              <dt>单点登出</dt>
              <dd>ENABLED</dd>
            </div>
            <div>
              <dt>设备记录</dt>
              <dd>BY SESSION</dd>
            </div>
          </dl>
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.login-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(280px, 360px);
  gap: 12px;
  align-items: start;
}

.auth-body {
  padding: clamp(20px, 3vw, 32px);
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.auth-head .sub {
  margin-top: 8px;
  max-width: 44ch;
}

.login-tip {
  padding-top: 12px;
  border-top: 1px dashed var(--line);
}

.link {
  color: var(--signal);
  font-size: 12px;
  font-weight: 500;
}

.link:hover {
  color: var(--signal-2);
}

.signup-hint {
  margin-top: -6px;
}

.signed {
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: flex-start;
}

.signed-actions {
  display: flex;
  gap: 8px;
  margin-top: 14px;
  flex-wrap: wrap;
}

.side {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.chain {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.chain li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding-bottom: 12px;
  border-bottom: 1px dashed var(--line);
}

.chain li:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.chain-no {
  font-family: var(--font-mono);
  font-size: 10px;
  color: var(--signal);
  border: 1px solid var(--signal-line);
  background: var(--signal-soft);
  padding: 2px 4px;
  line-height: 1.2;
  flex: none;
  margin-top: 1px;
}

.chain div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.chain strong {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
}

.chain span {
  font-size: 11.5px;
  color: var(--ink-4);
  line-height: 1.55;
}

@media (max-width: 940px) {
  .login-grid {
    grid-template-columns: 1fr;
  }
  .side {
    display: grid;
    grid-template-columns: 1fr 1fr;
  }
}

@media (max-width: 620px) {
  .side {
    grid-template-columns: 1fr;
  }
  .auth-body {
    padding: 18px 16px;
    gap: 16px;
  }
  .auth-head .sub {
    max-width: none;
  }
  .signed-actions .btn {
    flex: 1;
    justify-content: center;
  }
}
</style>
