<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { api, errorText } from '@/api';
import Avatar from '@/components/Avatar.vue';
import Icon from '@/components/Icon.vue';
import { rsaEncrypt, warmPublicKey } from '@/crypto';
import {
  applyUser,
  formatDate,
  formatIso,
  loadSession,
  logout,
  relativeTime,
  session,
  type CredentialPayload,
  type CredentialView,
  type DeviceItem,
  type GrantItem,
  type User
} from '@/session';

type Tab = 'overview' | 'credential' | 'profile' | 'security' | 'apps' | 'devices';

const route = useRoute();
const router = useRouter();

const tabs: { key: Tab; label: string; icon: string }[] = [
  { key: 'overview', label: '概览', icon: 'grid' },
  { key: 'credential', label: '有效授权码', icon: 'id' },
  { key: 'profile', label: '个人资料', icon: 'user' },
  { key: 'security', label: '密码与安全', icon: 'lock' },
  { key: 'apps', label: '已开通应用', icon: 'key' },
  { key: 'devices', label: '登录设备', icon: 'laptop' }
];

function initialTab(): Tab {
  const value = typeof route.query.tab === 'string' ? route.query.tab : '';
  return (tabs.find((item) => item.key === value)?.key ?? 'overview') as Tab;
}

const tab = ref<Tab>(initialTab());
const loading = ref(true);
const loadError = ref('');

const grants = ref<GrantItem[]>([]);
const devices = ref<DeviceItem[]>([]);
const credential = ref<CredentialView | null>(null);
const clock = ref(Math.floor(Date.now() / 1000));
const copied = ref(false);
let clockTimer: number | undefined;
let copyTimer: number | undefined;

const nickname = ref('');
const avatarUrl = ref('');
const savingProfile = ref(false);
const profileNotice = ref('');
const uploadingAvatar = ref(false);
const avatarError = ref('');
const fileInput = ref<HTMLInputElement | null>(null);

const currentPassword = ref('');
const newPassword = ref('');
const confirmPassword = ref('');
const savingPassword = ref(false);
const passwordError = ref('');
const passwordNotice = ref('');

const confirmRevoke = ref('');
const busy = ref('');

const toast = ref<{ text: string; kind: 'ok' | 'error' } | null>(null);
let toastTimer: number | undefined;

const user = computed(() => session.user);
const stats = computed(() => ({
  apps: grants.value.length,
  devices: devices.value.length
}));
const remaining = computed(() => Math.max(0, (credential.value?.expiresAt ?? 0) - clock.value));
const countdown = computed(() => {
  const total = remaining.value;
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const seconds = total % 60;
  return `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`;
});
const expiresAtText = computed(() => (credential.value ? formatDate(credential.value.expiresAt) : '—'));
const issuedAtText = computed(() => (credential.value ? formatDate(credential.value.issuedAt) : '—'));
const deviceText = computed(() => (credential.value?.device === 'mobile' ? '移动端浏览器' : '桌面浏览器'));
const ttlPercent = computed(() => {
  const ttl = credential.value?.ttlSeconds ?? 0;
  if (ttl <= 0) return 0;
  return Math.min(100, Math.max(0, Math.round((remaining.value / ttl) * 100)));
});

function pad(value: number): string {
  return value < 10 ? `0${value}` : String(value);
}
const greeting = computed(() => {
  const hour = new Date().getHours();
  if (hour < 6) return '夜深了';
  if (hour < 11) return '早上好';
  if (hour < 14) return '中午好';
  if (hour < 18) return '下午好';
  return '晚上好';
});

function notify(text: string, kind: 'ok' | 'error' = 'ok') {
  toast.value = { text, kind };
  if (toastTimer) window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => {
    toast.value = null;
  }, 2600);
}

async function loadAll() {
  loading.value = true;
  loadError.value = '';
  try {
    const [grantData, deviceData, credentialData] = await Promise.all([
      api<{ items: GrantItem[] }>('/api/account/grants'),
      api<{ items: DeviceItem[] }>('/api/account/devices'),
      api<CredentialPayload>('/api/account/credentials')
    ]);
    grants.value = grantData.items ?? [];
    devices.value = deviceData.items ?? [];
    credential.value = credentialData.credential ?? null;
    if (credentialData.grants) grants.value = credentialData.grants;
  } catch (error) {
    loadError.value = errorText(error, '账号信息加载失败');
  } finally {
    loading.value = false;
  }
}

async function refreshCredential() {
  try {
    const data = await api<CredentialPayload>('/api/account/credentials');
    credential.value = data.credential ?? null;
    grants.value = data.grants ?? grants.value;
  } catch {
    // 保持上一次的快照，等待下次轮询
  }
}

async function copyCode() {
  const code = credential.value?.code;
  if (!code) return;
  try {
    await navigator.clipboard.writeText(code);
  } catch {
    // 非安全上下文（http + 非 localhost）拿不到剪贴板，退回选中文本
    notify('复制失败，请手动选中授权码', 'error');
    return;
  }
  copied.value = true;
  if (copyTimer) window.clearTimeout(copyTimer);
  copyTimer = window.setTimeout(() => {
    copied.value = false;
  }, 1800);
}

async function loadDevices() {
  try {
    const data = await api<{ items: DeviceItem[] }>('/api/account/devices');
    devices.value = data.items ?? [];
  } catch {
    // 保持旧数据，避免页面抖动
  }
}

async function saveProfile() {
  if (savingProfile.value) return;
  savingProfile.value = true;
  profileNotice.value = '';
  try {
    const data = await api<{ user: User }>('/api/account/profile', {
      method: 'PATCH',
      body: { nickname: nickname.value.trim(), avatarUrl: avatarUrl.value.trim() }
    });
    applyUser(data.user);
    notify('资料已更新');
  } catch (error) {
    notify(errorText(error, '保存失败'), 'error');
  } finally {
    savingProfile.value = false;
  }
}

function onAvatarPick(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (file) void uploadAvatar(file);
}

async function uploadAvatar(file: File) {
  if (uploadingAvatar.value) return;
  avatarError.value = '';
  if (!/^image\/(png|jpeg|webp|gif)$/.test(file.type)) {
    avatarError.value = '只支持 JPG、PNG、WEBP、GIF';
    return;
  }
  if (file.size > 2 * 1024 * 1024) {
    avatarError.value = '头像不能超过 2MB';
    return;
  }
  uploadingAvatar.value = true;
  try {
    const form = new FormData();
    form.append('file', file);
    const response = await fetch('/api/account/avatar', {
      method: 'POST',
      credentials: 'include',
      body: form
    });
    const body = await response.json().catch(() => null);
    if (!response.ok || !body?.user) {
      throw new Error(body?.error_description || '头像上传失败');
    }
    applyUser(body.user as User);
    avatarUrl.value = (body.user as User).avatarUrl || '';
    notify('头像已更新');
  } catch (error) {
    avatarError.value = errorText(error, '头像上传失败');
  } finally {
    uploadingAvatar.value = false;
  }
}

async function clearAvatar() {
  avatarUrl.value = '';
  await saveProfile();
}

async function savePassword() {
  if (savingPassword.value) return;
  passwordError.value = '';
  passwordNotice.value = '';
  if (newPassword.value !== confirmPassword.value) {
    passwordError.value = '两次输入的新密码不一致';
    return;
  }
  savingPassword.value = true;
  try {
    // 两个密码字段都先 RSA 加密，后端解密后再比对
    const [currentCipher, newCipher] = await Promise.all([
      rsaEncrypt(currentPassword.value),
      rsaEncrypt(newPassword.value)
    ]);
    const data = await api<{ revoked: number }>('/api/account/password', {
      method: 'POST',
      body: { currentPassword: currentCipher, newPassword: newCipher }
    });
    currentPassword.value = '';
    newPassword.value = '';
    confirmPassword.value = '';
    passwordNotice.value =
      data.revoked > 0 ? `密码已更新，其他 ${data.revoked} 台设备已下线。` : '密码已更新。';
    await loadDevices();
    notify('密码已更新');
  } catch (error) {
    passwordError.value = errorText(error, '修改失败');
  } finally {
    savingPassword.value = false;
  }
}

async function revokeGrant(clientId: string) {
  if (busy.value) return;
  busy.value = clientId;
  try {
    await api(`/api/account/grants/${encodeURIComponent(clientId)}`, { method: 'DELETE' });
    grants.value = grants.value.filter((item) => item.clientId !== clientId);
    confirmRevoke.value = '';
    notify('已收回授权，需管理员重新开通后才能再次进入该站点');
  } catch (error) {
    notify(errorText(error, '撤销失败'), 'error');
  } finally {
    busy.value = '';
  }
}

async function revokeDevice(device: DeviceItem) {
  if (busy.value) return;
  busy.value = device.id;
  try {
    await api(`/api/account/devices/${encodeURIComponent(device.id)}`, { method: 'DELETE' });
    notify(device.current ? '当前设备已下线' : '设备已下线');
    if (device.current) {
      await logout();
      await router.replace('/login?loggedOut=1');
      return;
    }
    await loadDevices();
  } catch (error) {
    notify(errorText(error, '下线失败'), 'error');
  } finally {
    busy.value = '';
  }
}

async function doLogout() {
  await logout();
  await router.replace('/login?loggedOut=1');
}

watch(tab, (value) => {
  void router.replace({ query: { ...route.query, tab: value } });
  if (value === 'credential') void refreshCredential();
});

watch(
  () => user.value,
  (value) => {
    if (value) {
      nickname.value = value.nickname || '';
      avatarUrl.value = value.avatarUrl || '';
    }
  },
  { immediate: true }
);

onMounted(async () => {
  void warmPublicKey();
  clockTimer = window.setInterval(() => {
    clock.value = Math.floor(Date.now() / 1000);
  }, 1000);
  await loadSession();
  if (session.user) {
    nickname.value = session.user.nickname || '';
    avatarUrl.value = session.user.avatarUrl || '';
  }
  await loadAll();
});

onUnmounted(() => {
  if (clockTimer) window.clearInterval(clockTimer);
  if (copyTimer) window.clearTimeout(copyTimer);
  if (toastTimer) window.clearTimeout(toastTimer);
});
</script>

<template>
  <div class="account">
    <aside class="rail block">
      <header class="block-head">
        <span class="block-idx">00</span>
        <span class="block-title">账号导航</span>
      </header>
      <div class="rail-inner">
      <div class="rail-profile">
        <Avatar :user="user" :size="58" />
        <div class="rail-id">
          <strong>{{ user?.nickname || user?.username }}</strong>
          <span class="dim">@{{ user?.username }}</span>
        </div>
        <span class="chip" :class="{ 'chip-gold': user?.role === 'admin' }">
          {{ user?.role === 'admin' ? '管理员' : '成员' }}
        </span>
      </div>

      <nav class="rail-nav">
        <button
          v-for="item in tabs"
          :key="item.key"
          type="button"
          class="rail-link"
          :class="{ 'is-on': tab === item.key }"
          @click="tab = item.key"
        >
          <Icon :name="item.icon" :size="16" />
          <span>{{ item.label }}</span>
          <em v-if="item.key === 'apps'">{{ stats.apps }}</em>
          <em v-else-if="item.key === 'devices'">{{ stats.devices }}</em>
        </button>
      </nav>

      <RouterLink v-if="user?.role === 'admin'" class="rail-logout rail-admin" to="/admin">
        <Icon name="shield" :size="15" />
        管理台
      </RouterLink>

      <RouterLink class="rail-logout" to="/">
        <Icon name="arrow" :size="15" />
        返回首页
      </RouterLink>

      <button type="button" class="rail-logout" @click="doLogout">
        <Icon name="logout" :size="15" />
        退出登录
      </button>
      </div>
    </aside>

    <section class="main">
      <div v-if="loadError" class="notice notice-error">{{ loadError }}</div>

      <!-- 概览 -->
      <template v-if="tab === 'overview'">
        <header class="main-head fade-up">
          <span class="eyebrow">账号中心</span>
          <h1 class="title">{{ greeting }}，{{ user?.nickname || user?.username }}</h1>
          <p class="sub">
            这里是你的身份档案。授权、设备与密码都在同一个地方管理，改动会立即在各站点生效。
          </p>
        </header>

        <div class="stat-grid fade-up delay-1">
          <article class="block stat">
            <header class="block-head">
              <span class="block-idx">S1</span>
              <span class="block-title">已开通应用</span>
            </header>
            <div class="stat-body">
              <strong class="stat-value">{{ loading ? '—' : stats.apps }}</strong>
              <span class="stat-foot">管理员为你开通的站点</span>
            </div>
          </article>
          <article class="block stat">
            <header class="block-head">
              <span class="block-idx">S2</span>
              <span class="block-title">登录设备</span>
            </header>
            <div class="stat-body">
              <strong class="stat-value">{{ loading ? '—' : stats.devices }}</strong>
              <span class="stat-foot">含当前这台浏览器</span>
            </div>
          </article>
          <article class="block stat">
            <header class="block-head">
              <span class="block-idx">S3</span>
              <span class="block-title">账号类型</span>
            </header>
            <div class="stat-body">
              <strong class="stat-value is-text">{{ user?.role === 'admin' ? '管理员' : '普通成员' }}</strong>
              <span class="stat-foot">创建于 {{ formatIso(user?.createdAt).slice(0, 10) }}</span>
            </div>
          </article>
        </div>

        <section class="panel fade-up delay-1 cred-strip">
          <header class="panel-head">
            <h2 class="panel-title">当前有效授权码</h2>
            <span v-if="remaining > 0" class="chip chip-ok"><span class="dot-live" /> 有效</span>
            <span v-else class="chip chip-warn">已过期</span>
          </header>
          <div v-if="credential" class="cred-strip-body">
            <div class="cred-id">
              <span class="cred-label">Session grant</span>
              <strong class="cred-code mono">{{ credential.code }}</strong>
            </div>
            <div class="cred-facts">
              <div>
                <span>剩余</span>
                <strong class="mono">{{ countdown }}</strong>
              </div>
              <div>
                <span>到期</span>
                <strong class="mono">{{ expiresAtText }}</strong>
              </div>
              <div>
                <span>授权节点</span>
                <strong class="mono">{{ grants.length }}</strong>
              </div>
            </div>
            <div class="cred-ops">
              <button type="button" class="btn btn-sm" @click="copyCode">
                <Icon :name="copied ? 'check' : 'copy'" :size="13" />
                {{ copied ? '已复制' : '复制' }}
              </button>
              <button type="button" class="btn btn-quiet btn-sm" @click="tab = 'credential'">
                查看明细
                <Icon name="arrow" :size="13" />
              </button>
            </div>
          </div>
          <div v-else class="empty">正在读取当前会话凭据…</div>
        </section>

        <div class="panel-grid fade-up delay-2">
          <section class="panel">
            <header class="panel-head">
              <h2 class="panel-title">最近授权的应用</h2>
              <button type="button" class="btn btn-quiet btn-sm" @click="tab = 'apps'">全部</button>
            </header>
            <div v-if="!grants.length" class="empty">还没有授权记录，去任意站点登录后会出现在这里。</div>
            <ul v-else class="mini-list">
              <li v-for="item in grants.slice(0, 3)" :key="item.clientId">
                <span class="mini-glyph">{{ item.name.slice(0, 1) }}</span>
                <div class="mini-id">
                  <strong>{{ item.name }}</strong>
                  <span>{{ relativeTime(item.lastUsedAt) }}使用</span>
                </div>
                <a v-if="item.homepage" class="mini-link" :href="item.homepage" target="_blank" rel="noreferrer">
                  <Icon name="external" :size="13" />
                </a>
              </li>
            </ul>
          </section>

          <section class="panel">
            <header class="panel-head">
              <h2 class="panel-title">安全建议</h2>
            </header>
            <ul class="tips">
              <li><Icon name="lock" :size="14" /> 为身份中心设置与其他站点不同的密码</li>
              <li><Icon name="laptop" :size="14" /> 定期清理不认识的登录设备</li>
              <li><Icon name="key" :size="14" /> 不再使用的应用可收回授权，之后需管理员重新开通</li>
            </ul>
          </section>
        </div>
      </template>

      <!-- 有效授权码 -->
      <template v-else-if="tab === 'credential'">
        <header class="main-head fade-up">
          <span class="eyebrow">Active credential</span>
          <h1 class="title">有效授权码</h1>
          <p class="sub">
            这里是你此刻这一条统一登录凭据。授权码由会话 ID 单向派生，只用于核对；真正的凭据存放在 HttpOnly Cookie
            里，页面脚本读不到，也无法被复制到其他设备使用。
          </p>
        </header>

        <section class="panel fade-up delay-1">
          <header class="panel-head">
            <h2 class="panel-title">会话授权码</h2>
            <span v-if="remaining > 0" class="chip chip-ok"><span class="dot-live" /> 有效</span>
            <span v-else class="chip chip-warn">已过期</span>
          </header>

          <div v-if="!credential" class="empty">没有可展示的凭据，请重新登录后再看。</div>
          <div v-else class="cred-card">
            <div class="cred-line">
              <code class="cred-code mono">{{ credential.code }}</code>
              <button type="button" class="btn btn-sm" @click="copyCode">
                <Icon :name="copied ? 'check' : 'copy'" :size="13" />
                {{ copied ? '已复制' : '复制授权码' }}
              </button>
            </div>

            <div class="cred-timer">
              <div class="cred-timer-head">
                <span>剩余有效期</span>
                <strong class="mono">{{ countdown }}</strong>
              </div>
              <div class="cred-bar"><i :style="{ width: `${ttlPercent}%` }" /></div>
              <span class="hint">持续使用会自动续期（滑动 TTL）；到期后需要重新输入密码。</span>
            </div>

            <dl class="kv-list cred-kv">
              <div>
                <dt>签发时间</dt>
                <dd class="mono">{{ issuedAtText }}</dd>
              </div>
              <div>
                <dt>到期时间</dt>
                <dd class="mono">{{ expiresAtText }}</dd>
              </div>
              <div>
                <dt>签发设备</dt>
                <dd>{{ deviceText }}</dd>
              </div>
              <div>
                <dt>记住登录</dt>
                <dd>{{ credential.rememberMe ? '是 · 长期会话' : '否 · 关闭浏览器结束' }}</dd>
              </div>
              <div>
                <dt>签名算法</dt>
                <dd class="mono">RS256 · PKCE S256</dd>
              </div>
              <div>
                <dt>可访问节点</dt>
                <dd class="mono">{{ grants.length }} 个</dd>
              </div>
            </dl>
          </div>
        </section>

        <section class="panel fade-up delay-2">
          <header class="panel-head">
            <h2 class="panel-title">这条授权码能进入的节点</h2>
            <span class="chip">{{ grants.length }} 个</span>
          </header>
          <div v-if="!grants.length" class="empty">还没有站点获得授权。去任意站点登录后会出现在这里。</div>
          <ul v-else class="cred-grants">
            <li v-for="item in grants" :key="item.clientId">
              <span class="grant-glyph">{{ item.name.slice(0, 1) }}</span>
              <div class="grant-body">
                <div class="grant-title">
                  <strong>{{ item.name }}</strong>
                  <span class="mono chip">{{ item.clientId }}</span>
                </div>
                <div class="scope-row">
                  <span v-for="scope in item.scopes.split(' ')" :key="scope" class="scope-tag mono">{{ scope }}</span>
                </div>
                <div class="grant-meta">
                  <span>开通于 {{ formatIso(item.createdAt) }}</span>
                  <span class="dot" />
                  <span>最近使用 {{ relativeTime(item.lastUsedAt) }}</span>
                </div>
              </div>
              <div class="grant-actions">
                <button
                  v-if="confirmRevoke !== item.clientId"
                  type="button"
                  class="btn btn-danger btn-sm"
                  :disabled="busy === item.clientId"
                  @click="confirmRevoke = item.clientId"
                >
                  撤销
                </button>
                <template v-else>
                  <button
                    type="button"
                    class="btn btn-danger btn-sm"
                    :disabled="busy === item.clientId"
                    @click="revokeGrant(item.clientId)"
                  >
                    <span v-if="busy === item.clientId" class="spin" />
                    <span v-else>确认撤销</span>
                  </button>
                  <button type="button" class="btn btn-quiet btn-sm" @click="confirmRevoke = ''">取消</button>
                </template>
              </div>
            </li>
          </ul>
        </section>
      </template>

      <!-- 资料 -->
      <template v-else-if="tab === 'profile'">
        <header class="main-head fade-up">
          <span class="eyebrow">Profile</span>
          <h1 class="title">个人资料</h1>
          <p class="sub">昵称与头像会随授权一起提供给各站点；账号本身不可修改。</p>
        </header>

        <section class="panel fade-up delay-1">
          <header class="panel-head">
            <h2 class="panel-title">资料字段</h2>
            <span class="chip">可编辑</span>
          </header>
          <div class="avatar-edit">
            <Avatar :user="{ ...(user as User), nickname: nickname || user?.username || 'A', avatarUrl }" :size="84" />
            <div class="avatar-meta">
              <strong>头像</strong>
              <span class="hint">JPG / PNG / WEBP / GIF，2MB 以内；授权给站点时会一并发过去。</span>
              <div class="avatar-ops">
                <input ref="fileInput" type="file" accept="image/png,image/jpeg,image/webp,image/gif" hidden @change="onAvatarPick" />
                <button type="button" class="btn btn-sm" :disabled="uploadingAvatar" @click="fileInput?.click()">
                  {{ uploadingAvatar ? '上传中…' : '上传头像' }}
                </button>
                <button v-if="avatarUrl" type="button" class="btn btn-sm btn-quiet" :disabled="uploadingAvatar" @click="clearAvatar">
                  移除
                </button>
                <span v-if="avatarError" class="hint err">{{ avatarError }}</span>
              </div>
            </div>
          </div>

          <form class="form" @submit.prevent="saveProfile">
            <div class="field">
              <label class="field-label" for="nickname">昵称</label>
              <input id="nickname" v-model="nickname" class="input" type="text" placeholder="站点里显示的名字" maxlength="24" />
            </div>

            <div class="readonly-grid">
              <div>
                <span class="readonly-label">账号</span>
                <span class="readonly-value mono">{{ user?.username }}</span>
              </div>
              <div>
                <span class="readonly-label">邮箱</span>
                <span class="readonly-value">{{ user?.email }}</span>
              </div>
            </div>

            <div class="form-foot">
              <button type="submit" class="btn btn-primary" :disabled="savingProfile">
                <span v-if="savingProfile" class="spin" />
                <span v-else>保存资料</span>
              </button>
              <span v-if="profileNotice" class="hint">{{ profileNotice }}</span>
            </div>
          </form>
        </section>
      </template>

      <!-- 安全 -->
      <template v-else-if="tab === 'security'">
        <header class="main-head fade-up">
          <span class="eyebrow">Security</span>
          <h1 class="title">密码与安全</h1>
          <p class="sub">修改密码后，其他设备上的登录会立即失效，当前浏览器保持在线。</p>
        </header>

        <section class="panel fade-up delay-1">
          <header class="panel-head">
            <h2 class="panel-title">更新口令</h2>
            <span class="chip chip-warn">高风险</span>
          </header>
          <form class="form narrow" @submit.prevent="savePassword">
            <div class="field">
              <label class="field-label" for="current">当前密码</label>
              <input id="current" v-model="currentPassword" class="input" type="password" autocomplete="current-password" />
            </div>
            <div class="field">
              <label class="field-label" for="new">新密码</label>
              <input
                id="new"
                v-model="newPassword"
                class="input"
                type="password"
                autocomplete="new-password"
                placeholder="至少 8 位，字母 + 数字"
              />
            </div>
            <div class="field">
              <label class="field-label" for="confirm-new">确认新密码</label>
              <input id="confirm-new" v-model="confirmPassword" class="input" type="password" autocomplete="new-password" />
            </div>

            <div v-if="passwordError" class="notice notice-error">{{ passwordError }}</div>
            <div v-if="passwordNotice" class="notice notice-ok">{{ passwordNotice }}</div>

            <div class="form-foot">
              <button type="submit" class="btn btn-primary" :disabled="savingPassword">
                <span v-if="savingPassword" class="spin" />
                <span v-else>更新密码</span>
              </button>
            </div>
          </form>
        </section>

        <section class="panel fade-up delay-2">
          <header class="panel-head">
            <h2 class="panel-title">当前登录设备</h2>
            <button type="button" class="btn btn-quiet btn-sm" @click="tab = 'devices'">管理</button>
          </header>
          <ul class="mini-list">
            <li v-for="device in devices" :key="device.id">
              <span class="mini-glyph ghost"><Icon :name="device.device === 'mobile' ? 'phone' : 'laptop'" :size="15" /></span>
              <div class="mini-id">
                <strong>{{ device.device === 'mobile' ? '移动端浏览器' : '桌面浏览器' }}</strong>
                <span>{{ formatIso(new Date(device.loginAt * 1000).toISOString()) }}</span>
              </div>
              <span v-if="device.current" class="chip chip-ok">当前</span>
            </li>
          </ul>
        </section>
      </template>

      <!-- 已开通应用 -->
      <template v-else-if="tab === 'apps'">
        <header class="main-head fade-up">
          <span class="eyebrow">已开通应用</span>
          <h1 class="title">已开通应用</h1>
          <p class="sub">你有权限访问的站点：管理员授权站点由管理员开通，自助站点由你确认后开通。收回后下次进入需重新确认。</p>
        </header>

        <section class="panel fade-up delay-1">
          <header class="panel-head">
            <h2 class="panel-title">授权清单</h2>
            <span class="chip">{{ grants.length }} 个站点</span>
          </header>
          <div v-if="!grants.length" class="empty">还没有获得任何站点的访问权限。</div>
          <ul v-else class="grant-list">
            <li v-for="item in grants" :key="item.clientId" class="grant-row">
              <span class="grant-glyph">{{ item.name.slice(0, 1) }}</span>
              <div class="grant-body">
                <div class="grant-title">
                  <strong>{{ item.name }}</strong>
                  <span class="chip">{{ item.grantedBy === 'self' ? '自助确认' : '管理员开通' }}</span>
                  <span class="chip">{{ item.scopes.split(' ').length }} 项信息</span>
                </div>
                <p class="grant-desc">{{ item.description }}</p>
                <div class="grant-meta">
                  <span>开通于 {{ formatIso(item.createdAt) }}</span>
                  <span class="dot" />
                  <span>最近使用 {{ relativeTime(item.lastUsedAt) }}</span>
                </div>
              </div>
              <div class="grant-actions">
                <a v-if="item.homepage" class="btn btn-ghost btn-sm" :href="item.homepage" target="_blank" rel="noreferrer">
                  前往
                  <Icon name="external" :size="13" />
                </a>
                <button
                  v-if="confirmRevoke !== item.clientId"
                  type="button"
                  class="btn btn-danger btn-sm"
                  :disabled="busy === item.clientId"
                  @click="confirmRevoke = item.clientId"
                >
                  撤销
                </button>
                <template v-else>
                  <button
                    type="button"
                    class="btn btn-danger btn-sm"
                    :disabled="busy === item.clientId"
                    @click="revokeGrant(item.clientId)"
                  >
                    <span v-if="busy === item.clientId" class="spin" />
                    <span v-else>确认撤销</span>
                  </button>
                  <button type="button" class="btn btn-quiet btn-sm" @click="confirmRevoke = ''">取消</button>
                </template>
              </div>
            </li>
          </ul>
        </section>
      </template>

      <!-- 设备 -->
      <template v-else>
        <header class="main-head fade-up">
          <span class="eyebrow">Devices</span>
          <h1 class="title">登录设备</h1>
          <p class="sub">每个浏览器一条记录。下线某台设备后，它需要重新登录。</p>
        </header>

        <section class="panel fade-up delay-1">
          <header class="panel-head">
            <h2 class="panel-title">设备清单</h2>
            <span class="chip">{{ devices.length }} 条会话</span>
          </header>
          <ul class="device-list">
            <li v-for="device in devices" :key="device.id" class="device-row">
              <span class="device-glyph">
                <Icon :name="device.device === 'mobile' ? 'phone' : 'laptop'" :size="18" />
              </span>
              <div class="device-body">
                <div class="device-title">
                  <strong>{{ device.device === 'mobile' ? '移动端浏览器' : '桌面浏览器' }}</strong>
                  <span v-if="device.current" class="chip chip-ok"><span class="dot-live" /> 当前设备</span>
                  <span v-if="device.rememberMe" class="chip">长期登录</span>
                </div>
                <span class="hint">登录于 {{ formatIso(new Date(device.loginAt * 1000).toISOString()) }}</span>
              </div>
              <button
                type="button"
                class="btn btn-danger btn-sm"
                :disabled="busy === device.id"
                @click="revokeDevice(device)"
              >
                <span v-if="busy === device.id" class="spin" />
                <span v-else>{{ device.current ? '退出这台' : '下线' }}</span>
              </button>
            </li>
          </ul>
        </section>
      </template>
    </section>

    <transition name="toast">
      <div v-if="toast" class="toast" :class="`toast-${toast.kind}`">{{ toast.text }}</div>
    </transition>
  </div>
</template>

<style scoped>
.account {
  display: grid;
  grid-template-columns: 236px minmax(0, 1fr);
  gap: 12px;
  align-items: start;
}

/* 左侧导航区块 */
.rail {
  position: sticky;
  top: 76px;
}

.rail-inner {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 14px 12px;
}

.rail-profile {
  display: flex;
  align-items: center;
  gap: 9px;
  flex-wrap: wrap;
  padding: 0 2px;
}

.rail-id {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
  min-width: 0;
  flex: 1;
}

.rail-id strong {
  font-size: 13px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rail-id span {
  font-size: 10.5px;
  color: var(--ink-4);
}

.rail-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px 0;
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
}

.rail-link {
  display: flex;
  align-items: center;
  gap: 9px;
  height: 34px;
  padding: 0 8px;
  border-radius: 8px;
  border-left: 3px solid transparent;
  background: transparent;
  color: var(--ink-3);
  font-size: 12.5px;
  cursor: pointer;
  transition: background 0.16s ease, color 0.16s ease, border-color 0.16s ease;
}

.rail-link em {
  margin-left: auto;
  font-style: normal;
  font-family: var(--font-mono);
  font-size: 10.5px;
  color: var(--ink-4);
}

.rail-link:hover {
  color: var(--ink);
  background: var(--surface-2);
}

.rail-link.is-on {
  color: var(--signal-2);
  background: var(--signal-soft);
  border-left-color: var(--signal);
  font-weight: 600;
}

.rail-link.is-on svg {
  color: var(--signal);
}

.rail-link.is-on em {
  color: var(--signal);
}

.rail-logout {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding: 0 8px;
  border-radius: 2px;
  border: 1px solid var(--line);
  background: transparent;
  color: var(--ink-3);
  font-size: 12px;
  cursor: pointer;
  transition: color 0.14s ease, border-color 0.14s ease, background 0.14s ease;
}

.rail-logout:hover {
  color: var(--danger);
  border-color: var(--danger-line);
  background: var(--danger-soft);
}

a.rail-logout {
  text-decoration: none;
}

a.rail-logout:hover {
  color: var(--ink);
  border-color: var(--line-strong);
  background: var(--surface-2);
}

.rail-admin,
a.rail-admin {
  border-color: var(--signal-line);
  background: var(--signal-soft);
  color: var(--signal-2);
}

a.rail-admin:hover {
  color: var(--signal-2);
  border-color: var(--signal);
  background: var(--signal-soft);
}

/* 右侧 */
.main {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}

.main-head {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 4px 0 8px;
}

.main-head .sub {
  max-width: 64ch;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.stat-body {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 14px;
}

.stat-value {
  font-family: var(--font-mono);
  font-size: 26px;
  font-weight: 600;
  line-height: 1.1;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
}

.stat-value.is-text {
  font-family: var(--font-ui);
  font-size: 16px;
  letter-spacing: 0;
  padding: 4px 0;
}

.stat-foot {
  font-size: 11px;
  color: var(--ink-4);
}

.panel-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

/* panel 沿用区块外观 */
.panel {
  padding: 0 14px 14px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-lg);
  background: var(--surface);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-height: 36px;
  margin: 0 -14px;
  padding: 0 11px;
  border-bottom: 1px solid var(--line);
  background: var(--surface-2);
}

.panel-title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  font-weight: 620;
  color: var(--ink-2);
}

.panel-title::before {
  content: '';
  width: 4px;
  height: 12px;
  border-radius: 999px;
  background: var(--signal);
}

.panel > .panel-head + * {
  padding-top: 0;
}

.panel > :first-child:not(.panel-head) {
  margin-top: 14px;
}

.empty {
  color: var(--ink-4);
  font-size: 12px;
  padding: 6px 0 2px;
  line-height: 1.7;
}

.mini-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.mini-list li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px solid var(--line);
}

.mini-list li:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.mini-glyph {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  font-size: 12px;
  font-weight: 600;
  color: var(--signal);
  background: var(--signal-soft);
  border-radius: 10px;
  flex: none;
}

.mini-glyph.ghost {
  background: var(--surface-2);
  color: var(--ink-3);
}

.mini-id {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
  min-width: 0;
  flex: 1;
}

.mini-id strong {
  font-size: 12.5px;
  font-weight: 600;
}

.mini-id span {
  font-size: 10.5px;
  color: var(--ink-4);
  font-family: var(--font-mono);
}

.mini-link {
  color: var(--ink-4);
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  transition: color 0.14s ease, border-color 0.14s ease;
}

.mini-link:hover {
  color: var(--signal);
  border-color: var(--signal-line);
}

.tips {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
  color: var(--ink-3);
  font-size: 12px;
}

.tips li {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}

.tips svg {
  color: var(--signal);
  opacity: 0.7;
  margin-top: 3px;
  flex: none;
}

.avatar-edit {
  display: flex;
  align-items: center;
  gap: 14px;
}

.avatar-meta {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.avatar-meta strong {
  font-size: 12.5px;
  font-weight: 600;
}

.avatar-ops {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 6px;
}

.hint.err {
  color: var(--danger);
}

.readonly-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  padding: 12px;
  border: 1px solid var(--line);
  border-top: 2px solid var(--signal-line);
  background: var(--surface-2);
}

.readonly-grid div {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.readonly-label {
  font-size: 11.5px;
  color: var(--ink-4);
}

.readonly-value {
  font-size: 12.5px;
  color: var(--ink-2);
  overflow: hidden;
  text-overflow: ellipsis;
}

.form-foot {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding-top: 4px;
}

.form.narrow {
  max-width: 380px;
}

/* 有效授权码 */
.cred-strip-body {
  display: flex;
  align-items: center;
  gap: 18px;
  flex-wrap: wrap;
  padding-top: 12px;
}

.cred-id {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.cred-label {
  font-size: 11.5px;
  color: var(--ink-4);
}

.cred-code {
  font-family: var(--font-mono);
  font-size: clamp(13px, 1.5vw, 17px);
  font-weight: 600;
  letter-spacing: 0.12em;
  color: var(--ink);
  padding: 5px 10px;
  border: 1px dashed var(--signal-line);
  background: var(--signal-soft);
  border-radius: 8px;
  user-select: all;
}

.cred-facts {
  display: flex;
  gap: 18px;
  margin-left: auto;
  flex-wrap: wrap;
}

.cred-facts div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.cred-facts span {
  font-size: 11px;
  color: var(--ink-4);
}

.cred-facts strong {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-2);
  font-variant-numeric: tabular-nums;
}

.cred-ops {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.cred-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding-top: 14px;
}

.cred-line {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 12px;
  border: 1px solid var(--line);
  border-left: 3px solid var(--signal);
  background: var(--surface-2);
  border-radius: var(--radius-md);
}

.cred-line .cred-code {
  flex: 1;
  min-width: 0;
  overflow-x: auto;
  border: 0;
  background: transparent;
  padding: 0;
}

.cred-timer {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.cred-timer-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  font-size: 11px;
  color: var(--ink-4);
}

.cred-timer-head strong {
  font-size: 18px;
  color: var(--signal-2);
  font-variant-numeric: tabular-nums;
}

.cred-bar {
  height: 4px;
  background: var(--line);
  overflow: hidden;
}

.cred-bar i {
  display: block;
  height: 100%;
  background: var(--signal);
  transition: width 0.5s linear;
}

.cred-grants {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.cred-grants li {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 13px 0;
  border-bottom: 1px dashed var(--line);
}

.cred-grants li:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.scope-row {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.scope-tag {
  font-size: 9.5px;
  letter-spacing: 0.04em;
  padding: 1px 5px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  color: var(--ink-3);
}

.grant-list,
.device-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.grant-row,
.device-row {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 13px 0;
  border-bottom: 1px dashed var(--line);
}

.grant-row:last-child,
.device-row:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.grant-glyph {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  font-family: var(--font-mono);
  font-size: 14px;
  font-weight: 600;
  color: var(--signal);
  background: var(--signal-soft);
  border: 1px solid var(--signal-line);
  flex: none;
}

.grant-body,
.device-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.grant-title,
.device-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.grant-title strong,
.device-title strong {
  font-size: 13px;
  font-weight: 600;
}

.grant-desc {
  font-size: 11.5px;
  color: var(--ink-4);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.grant-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-family: var(--font-mono);
  font-size: 10.5px;
  color: var(--ink-4);
}

.grant-meta .dot {
  width: 3px;
  height: 3px;
  background: currentColor;
}

.grant-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.device-glyph {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border: 1px solid var(--line);
  background: var(--surface-2);
  color: var(--ink-3);
  flex: none;
}

.toast {
  position: fixed;
  left: 50%;
  bottom: 24px;
  transform: translateX(-50%);
  z-index: 40;
  padding: 10px 16px;
  border-radius: 10px;
  font-size: 12px;
  border: 1px solid var(--line);
  background: var(--surface);
  box-shadow: var(--shadow-pop);
}

.toast-ok {
  border-left-color: var(--ok);
  color: var(--ok);
}

.toast-error {
  border-left-color: var(--danger);
  color: var(--danger);
}

.toast-enter-active,
.toast-leave-active {
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.toast-enter-from,
.toast-leave-to {
  opacity: 0;
  transform: translate(-50%, 5px);
}

@media (max-width: 960px) {
  .account {
    grid-template-columns: 1fr;
  }
  .rail {
    position: static;
  }
  .rail-inner {
    gap: 10px;
  }
  .rail-nav {
    flex-direction: row;
    overflow-x: auto;
    gap: 4px;
    padding: 8px 0;
    border-bottom: 0;
  }
  .rail-link {
    white-space: nowrap;
    padding: 0 10px;
    border-left: 0;
    border-bottom: 2px solid transparent;
  }
  .rail-link.is-on {
    border-left-color: transparent;
    border-bottom-color: var(--signal);
  }
  .rail-link em {
    display: none;
  }
  .rail-logout {
    justify-content: center;
  }
  .panel-grid,
  .stat-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 620px) {
  .grant-row,
  .device-row,
  .cred-grants li {
    flex-wrap: wrap;
  }
  .cred-facts {
    margin-left: 0;
    gap: 12px;
  }
  .grant-actions {
    width: 100%;
    justify-content: flex-start;
  }
  .readonly-grid {
    grid-template-columns: 1fr;
  }
}
</style>
