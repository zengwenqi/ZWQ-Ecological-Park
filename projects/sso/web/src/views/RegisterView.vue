<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { api, errorText } from '@/api';
import Icon from '@/components/Icon.vue';
import { rsaEncrypt, warmPublicKey } from '@/crypto';
import { applyUser, loadSession, session, type User } from '@/session';

const route = useRoute();
const router = useRouter();

const username = ref('');
const email = ref('');
const nickname = ref('');
const code = ref('');
const password = ref('');
const confirm = ref('');
const error = ref('');
const notice = ref('');
const devCode = ref('');
const loading = ref(false);
const sending = ref(false);
const countdown = ref(0);

const registerEnabled = ref(true);
const minLength = ref(8);
const mailConfigured = ref(false);
const loadingConfig = ref(true);

let timer: number | undefined;

const strength = computed(() => {
  const value = password.value;
  if (!value) return 0;
  let score = 0;
  if (value.length >= minLength.value) score += 1;
  if (value.length >= 12) score += 1;
  if (/[a-zA-Z]/.test(value) && /\d/.test(value)) score += 1;
  if (/[^a-zA-Z\d]/.test(value)) score += 1;
  return Math.min(score, 4);
});

const strengthText = computed(() => ['太短', '偏弱', '尚可', '不错', '很强'][strength.value]);

const canSubmit = computed(
  () =>
    username.value.trim().length >= 3 &&
    email.value.includes('@') &&
    code.value.trim().length === 6 &&
    password.value.length >= minLength.value &&
    confirm.value === password.value
);

async function loadConfig() {
  loadingConfig.value = true;
  try {
    const data = await api<{
      registerEnabled: boolean;
      passwordMinLength: number;
      mailConfigured: boolean;
    }>('/api/auth/config');
    registerEnabled.value = data.registerEnabled;
    minLength.value = data.passwordMinLength || 8;
    mailConfigured.value = data.mailConfigured;
  } catch {
    // 配置接口失败不阻塞页面，按默认值展示，提交时仍由后端兜底
  } finally {
    loadingConfig.value = false;
  }
}

async function sendCode() {
  if (sending.value || countdown.value > 0) return;
  error.value = '';
  notice.value = '';
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.value.trim())) {
    error.value = '请先填写有效的邮箱';
    return;
  }
  sending.value = true;
  try {
    const data = await api<{ delivered: boolean; devCode?: string }>('/api/auth/register/code', {
      method: 'POST',
      body: { email: email.value.trim() }
    });
    if (data.devCode) {
      devCode.value = data.devCode;
      code.value = data.devCode;
      notice.value = `本地未配置邮件服务，验证码 ${data.devCode} 已直接填入。`;
    } else {
      notice.value = '验证码已发送，请查收邮箱（10 分钟内有效）。';
    }
    startCountdown();
  } catch (e) {
    error.value = errorText(e, '验证码发送失败');
  } finally {
    sending.value = false;
  }
}

function startCountdown() {
  countdown.value = 60;
  timer = window.setInterval(() => {
    countdown.value -= 1;
    if (countdown.value <= 0 && timer) {
      window.clearInterval(timer);
      timer = undefined;
    }
  }, 1000);
}

async function submit() {
  if (loading.value) return;
  error.value = '';
  notice.value = '';
  if (!canSubmit.value) {
    error.value = '请检查信息是否填写完整，两次密码需一致';
    return;
  }
  loading.value = true;
  try {
    // 强度检查在明文上做，出网前替换成密文
    const encrypted = await rsaEncrypt(password.value);
    const data = await api<{ user: User }>('/api/auth/register', {
      method: 'POST',
      body: {
        username: username.value.trim().toLowerCase(),
        email: email.value.trim(),
        nickname: nickname.value.trim(),
        password: encrypted,
        code: code.value.trim()
      }
    });
    applyUser(data.user);
    const requestId = typeof route.query.request_id === 'string' ? route.query.request_id : '';
    if (requestId) {
      await router.replace({ path: '/authorize', query: { request_id: requestId } });
      return;
    }
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/account';
    await router.replace(redirect);
  } catch (e) {
    error.value = errorText(e, '注册失败');
  } finally {
    loading.value = false;
  }
}

onMounted(async () => {
  void warmPublicKey();
  await Promise.all([loadConfig(), loadSession()]);
});

onUnmounted(() => {
  if (timer) window.clearInterval(timer);
});
</script>

<template>
  <div class="reg-grid">
    <article class="block reg-card fade-up">
      <header class="block-head">
        <span class="block-idx">01</span>
        <span class="block-title">Create identity</span>
        <span class="block-tools">
          <RouterLink class="link" to="/login">已有账号</RouterLink>
        </span>
      </header>

      <div class="block-body reg-body">
        <div class="reg-head">
          <h1 class="title">创建账号</h1>
          <p class="sub">验证邮箱后即可使用统一身份登录所有已接入站点。</p>
        </div>

        <div v-if="loadingConfig" class="state-row"><span class="spin" /> 正在读取注册配置…</div>

        <div v-else-if="!registerEnabled" class="notice notice-info">
          当前未开放自助注册，请联系管理员开通账号。
          <RouterLink class="link" to="/login">返回登录</RouterLink>
        </div>

        <form v-else class="form" @submit.prevent="submit">
          <div class="grid-2">
            <div class="field">
              <label class="field-label" for="username">账号</label>
              <input
                id="username"
                v-model="username"
                class="input"
                type="text"
                autocomplete="username"
                placeholder="3-24 位，小写字母/数字"
                spellcheck="false"
              />
            </div>
            <div class="field">
              <label class="field-label" for="nickname">昵称 <span class="dim">可选</span></label>
              <input id="nickname" v-model="nickname" class="input" type="text" placeholder="站点里显示的名字" />
            </div>
          </div>

          <div class="field">
            <label class="field-label" for="email">邮箱</label>
            <div class="input-wrap has-suffix">
              <input
                id="email"
                v-model="email"
                class="input"
                type="email"
                autocomplete="email"
                placeholder="you@example.com"
                spellcheck="false"
              />
              <span class="input-suffix">
                <button type="button" class="input-btn" :disabled="sending || countdown > 0" @click="sendCode">
                  {{ countdown > 0 ? `${countdown}s` : sending ? '发送中' : '获取验证码' }}
                </button>
              </span>
            </div>
          </div>

          <div class="field">
            <label class="field-label" for="code">邮箱验证码</label>
            <input
              id="code"
              v-model="code"
              class="input code-input"
              type="text"
              inputmode="numeric"
              maxlength="6"
              autocomplete="one-time-code"
              placeholder="6 位数字"
            />
          </div>

          <div class="field">
            <label class="field-label" for="password">密码</label>
            <input
              id="password"
              v-model="password"
              class="input"
              type="password"
              autocomplete="new-password"
              :placeholder="`至少 ${minLength} 位，字母 + 数字`"
            />
            <div v-if="password" class="strength">
              <span class="bar" :class="`s${strength}`" />
              <span class="dim strength-text">{{ strengthText }}</span>
            </div>
          </div>

          <div class="field">
            <label class="field-label" for="confirm">确认密码</label>
            <input
              id="confirm"
              v-model="confirm"
              class="input"
              type="password"
              autocomplete="new-password"
              placeholder="再输入一次"
            />
            <p v-if="confirm && confirm !== password" class="hint warn-text">两次输入不一致</p>
          </div>

          <div v-if="notice" class="notice notice-info">{{ notice }}</div>
          <div v-if="error" class="notice notice-error">{{ error }}</div>

          <button type="submit" class="btn btn-primary btn-block" :disabled="loading">
            <span v-if="loading" class="spin" />
            <span v-else>创建并登录</span>
          </button>

          <p class="hint">
            {{ mailConfigured ? '验证码会发送到你的邮箱。' : '本地环境未接邮件服务，验证码会直接显示在页面上。' }}
          </p>
        </form>
      </div>
    </article>

    <div class="side">
      <article class="block fade-up delay-1">
        <header class="block-head">
          <span class="block-idx">02</span>
          <span class="block-title">身份范围</span>
        </header>
        <div class="block-body">
          <ol class="scope">
            <li>
              <span class="scope-no">01</span>
              <div>
                <strong>一个主体</strong>
                <span>博客、控制台、门户共用这一份身份</span>
              </div>
            </li>
            <li>
              <span class="scope-no">02</span>
              <div>
                <strong>可见字段</strong>
                <span>昵称、邮箱、头像；不含口令</span>
              </div>
            </li>
            <li>
              <span class="scope-no">03</span>
              <div>
                <strong>随时收回</strong>
                <span>在账号中心撤销后立即生效</span>
              </div>
            </li>
          </ol>
        </div>
      </article>

      <article class="block fade-up delay-2">
        <header class="block-head">
          <span class="block-idx">03</span>
          <span class="block-title">节点策略</span>
        </header>
        <div class="block-body">
          <dl class="kv-list">
            <div>
              <dt>密码长度</dt>
              <dd>≥ {{ minLength }}</dd>
            </div>
            <div>
              <dt>验证码有效期</dt>
              <dd>10 MIN</dd>
            </div>
            <div>
              <dt>重发冷却</dt>
              <dd>60 S</dd>
            </div>
            <div>
              <dt>自助注册</dt>
              <dd>{{ registerEnabled ? 'OPEN' : 'CLOSED' }}</dd>
            </div>
          </dl>
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.reg-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(270px, 340px);
  gap: 12px;
  align-items: start;
}

.reg-body {
  padding: clamp(20px, 3vw, 32px);
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.reg-head .sub {
  margin-top: 8px;
}

.grid-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.code-input {
  letter-spacing: 0.40em;
  font-family: var(--font-mono);
}

.strength {
  display: flex;
  align-items: center;
  gap: 9px;
  margin-top: 3px;
}

.strength .bar {
  flex: 1;
  height: 4px;
  border-radius: 999px;
  background: var(--surface-3);
  position: relative;
  overflow: hidden;
}

.strength .bar::after {
  content: '';
  position: absolute;
  inset: 0;
  width: 0;
  transition: width 0.28s ease, background 0.28s ease;
}

.strength .s1::after {
  width: 25%;
  background: var(--danger);
}
.strength .s2::after {
  width: 50%;
  background: #c07a12;
}
.strength .s3::after {
  width: 75%;
  background: var(--signal);
}
.strength .s4::after {
  width: 100%;
  background: var(--ok);
}

.strength-text {
  font-family: var(--font-mono);
  font-size: 10px;
  width: 26px;
}

.warn-text {
  color: var(--danger);
  margin-top: 3px;
}

.state-row {
  display: flex;
  align-items: center;
  gap: 9px;
  color: var(--ink-3);
  font-size: 12.5px;
  padding: 14px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  border-radius: var(--radius-md);
}

.link {
  color: var(--signal);
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
}

.link:hover {
  color: var(--signal-2);
}

.side {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.scope {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.scope li {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding-bottom: 12px;
  border-bottom: 1px dashed var(--line);
}

.scope li:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.scope-no {
  font-size: 10.5px;
  color: var(--signal);
  border-radius: 6px;
  background: var(--signal-soft);
  padding: 2px 6px;
  line-height: 1.4;
  flex: none;
  margin-top: 1px;
}

.scope div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.scope strong {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
}

.scope span {
  font-size: 11.5px;
  color: var(--ink-4);
  line-height: 1.55;
}

@media (max-width: 940px) {
  .reg-grid {
    grid-template-columns: 1fr;
  }
  .side {
    display: grid;
    grid-template-columns: 1fr 1fr;
  }
}

@media (max-width: 620px) {
  .grid-2,
  .side {
    grid-template-columns: 1fr;
  }
  .reg-body {
    padding: 18px 16px;
  }
}
</style>
