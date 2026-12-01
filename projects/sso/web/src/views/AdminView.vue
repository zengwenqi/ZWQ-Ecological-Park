<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { api, errorText } from '@/api';
import Icon from '@/components/Icon.vue';
import { loadSession, session } from '@/session';

type Tab = 'overview' | 'review' | 'users' | 'clients' | 'grants';

interface Overview {
  users: number;
  activeUsers: number;
  admins: number;
  clients: number;
  pendingClients: number;
  grants: number;
  loginsToday: number;
}

interface UserRow {
  id: string;
  username: string;
  nickname: string;
  email: string;
  role: string;
  status: number;
  lastLoginAt: string;
  createdAt: string;
  grants: number;
  devices: number;
}

interface ClientRow {
  clientId: string;
  name: string;
  homepage: string;
  description: string;
  redirectUris: string[];
  postLogoutRedirectUris: string[];
  enabled: boolean;
  requireGrant: boolean;
  reviewStatus: string;
  reviewNote: string;
  reviewedBy: string;
  reviewedAt: string;
  createdAt: string;
  grants: number;
}

interface GrantRow {
  userId: string;
  username: string;
  nickname: string;
  clientId: string;
  clientName: string;
  scopes: string;
  grantedBy?: string;
  grantedByName?: string;
  note?: string;
  createdAt: string;
  lastUsedAt: string;
}

const router = useRouter();
const tabs: { key: Tab; label: string; idx: string }[] = [
  { key: 'overview', label: '概览', idx: '01' },
  { key: 'review', label: '接入审批', idx: '02' },
  { key: 'users', label: '账号', idx: '03' },
  { key: 'clients', label: '接入方', idx: '04' },
  { key: 'grants', label: '访问授权', idx: '05' }
];

const tab = ref<Tab>('overview');
const loading = ref(true);
const error = ref('');
const busy = ref('');
const toast = ref<{ text: string; kind: 'ok' | 'error' } | null>(null);
let toastTimer: number | undefined;

const overview = ref<Overview | null>(null);
const users = ref<UserRow[]>([]);
const clients = ref<ClientRow[]>([]);
const grants = ref<GrantRow[]>([]);
const keyword = ref('');
const noteDraft = ref<Record<string, string>>({});
const editing = ref('');
const redirectDraft = ref('');

const pendingClients = computed(() => clients.value.filter((item) => item.reviewStatus === 'pending'));
const approvedClients = computed(() => clients.value.filter((item) => item.reviewStatus !== 'pending'));
/** 可开通授权的站点：已审批通过且启用中 */
const grantableClients = computed(() =>
  approvedClients.value.filter((item) => item.enabled && item.reviewStatus === 'approved')
);
const grantedKeys = computed(() => new Set(grants.value.map((row) => `${row.userId}:${row.clientId}`)));

const grantUserId = ref('');
const grantClientId = ref('');
const grantNote = ref('');
const granting = ref(false);
const grantError = ref('');
const selectedGrantClient = computed(() =>
  grantableClients.value.find((item) => item.clientId === grantClientId.value) ?? null
);

function notify(text: string, kind: 'ok' | 'error' = 'ok') {
  toast.value = { text, kind };
  if (toastTimer) window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => {
    toast.value = null;
  }, 2600);
}

function when(value?: string) {
  if (!value) return '—';
  const date = new Date(value.endsWith('Z') ? value : `${value}Z`);
  if (Number.isNaN(date.getTime())) return '—';
  const pad = (n: number) => (n < 10 ? `0${n}` : `${n}`);
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

async function loadAll() {
  loading.value = true;
  error.value = '';
  try {
    const [ov, us, cl, gr] = await Promise.all([
      api<{ overview: Overview }>('/api/admin/overview'),
      api<{ items: UserRow[] }>('/api/admin/users'),
      api<{ items: ClientRow[] }>('/api/admin/clients'),
      api<{ items: GrantRow[] }>('/api/admin/grants')
    ]);
    overview.value = ov.overview;
    users.value = us.items ?? [];
    clients.value = cl.items ?? [];
    grants.value = gr.items ?? [];
  } catch (e) {
    error.value = errorText(e, '管理台加载失败');
  } finally {
    loading.value = false;
  }
}

async function searchUsers() {
  try {
    const data = await api<{ items: UserRow[] }>(`/api/admin/users?keyword=${encodeURIComponent(keyword.value.trim())}`);
    users.value = data.items ?? [];
  } catch (e) {
    notify(errorText(e, '搜索失败'), 'error');
  }
}

async function reviewClient(item: ClientRow, status: 'approved' | 'rejected') {
  busy.value = item.clientId;
  try {
    const note = (noteDraft.value[item.clientId] ?? '').trim();
    const data = await api<{ client: ClientRow }>(`/api/admin/clients/${item.clientId}`, {
      method: 'PATCH',
      body: { reviewStatus: status, reviewNote: note }
    });
    clients.value = clients.value.map((row) => (row.clientId === item.clientId ? data.client : row));
    noteDraft.value[item.clientId] = '';
    notify(status === 'approved' ? '已通过接入申请' : '已驳回接入申请');
    void loadAll();
  } catch (e) {
    notify(errorText(e, '审批失败'), 'error');
  } finally {
    busy.value = '';
  }
}

async function toggleClient(item: ClientRow) {
  busy.value = item.clientId;
  try {
    const data = await api<{ client: ClientRow }>(`/api/admin/clients/${item.clientId}`, {
      method: 'PATCH',
      body: { enabled: !item.enabled }
    });
    clients.value = clients.value.map((row) => (row.clientId === item.clientId ? data.client : row));
    notify(item.enabled ? '已停用该接入方' : '已启用该接入方');
  } catch (e) {
    notify(errorText(e, '操作失败'), 'error');
  } finally {
    busy.value = '';
  }
}

/** 切换站点的授权策略；切回管理员授权制时后端会清掉自助确认记录 */
async function toggleRequireGrant(item: ClientRow) {
  busy.value = item.clientId;
  try {
    const data = await api<{ client: ClientRow }>(`/api/admin/clients/${item.clientId}`, {
      method: 'PATCH',
      body: { requireGrant: !item.requireGrant }
    });
    clients.value = clients.value.map((row) => (row.clientId === item.clientId ? data.client : row));
    notify(item.requireGrant ? '已改为用户自助确认，登录后本人同意即可进入' : '已改为管理员授权，自助记录已清空');
    void loadAll();
  } catch (e) {
    notify(errorText(e, '切换失败'), 'error');
  } finally {
    busy.value = '';
  }
}

function startEdit(item: ClientRow) {
  editing.value = item.clientId;
  redirectDraft.value = item.redirectUris.join('\n');
}

async function saveRedirects(item: ClientRow) {
  busy.value = item.clientId;
  try {
    const list = redirectDraft.value
      .split('\n')
      .map((line) => line.trim())
      .filter(Boolean);
    const data = await api<{ client: ClientRow }>(`/api/admin/clients/${item.clientId}`, {
      method: 'PATCH',
      body: { redirectUris: list }
    });
    clients.value = clients.value.map((row) => (row.clientId === item.clientId ? data.client : row));
    editing.value = '';
    notify('回调白名单已更新');
  } catch (e) {
    notify(errorText(e, '保存失败'), 'error');
  } finally {
    busy.value = '';
  }
}

async function patchUser(item: UserRow, body: { role?: string; status?: number }) {
  busy.value = item.id;
  try {
    const data = await api<{ user: UserRow }>(`/api/admin/users/${item.id}`, { method: 'PATCH', body });
    users.value = users.value.map((row) => (row.id === item.id ? data.user : row));
    notify('账号已更新');
    if (item.id === session.user?.id) {
      await loadSession(true);
    }
  } catch (e) {
    notify(errorText(e, '更新失败'), 'error');
  } finally {
    busy.value = '';
  }
}

async function kickUser(item: UserRow) {
  busy.value = item.id;
  try {
    const data = await api<{ revoked: number }>(`/api/admin/users/${item.id}/kick`, { method: 'POST' });
    notify(`已下线 ${data.revoked} 个会话`);
    void loadAll();
  } catch (e) {
    notify(errorText(e, '操作失败'), 'error');
  } finally {
    busy.value = '';
  }
}

async function revokeGrant(item: GrantRow) {
  busy.value = `${item.userId}:${item.clientId}`;
  try {
    await api(`/api/admin/grants?userId=${encodeURIComponent(item.userId)}&clientId=${encodeURIComponent(item.clientId)}`, {
      method: 'DELETE'
    });
    grants.value = grants.value.filter(
      (row) => !(row.userId === item.userId && row.clientId === item.clientId)
    );
    notify('授权已收回，该用户将无法再登录此站点');
    void loadAll();
  } catch (e) {
    notify(errorText(e, '撤销失败'), 'error');
  } finally {
    busy.value = '';
  }
}

async function createGrant() {
  if (granting.value) return;
  grantError.value = '';
  if (!grantUserId.value || !grantClientId.value) {
    grantError.value = '请选择要开通的账号与站点';
    return;
  }
  granting.value = true;
  try {
    const data = await api<{ created: boolean; items: GrantRow[] }>('/api/admin/grants', {
      method: 'POST',
      body: { userId: grantUserId.value, clientId: grantClientId.value, note: grantNote.value.trim() }
    });
    grants.value = data.items ?? [];
    notify(data.created ? '授权已开通，该用户现在可以登录该站点' : '该用户此前已有授权，已续期');
    grantNote.value = '';
    void loadAll();
  } catch (e) {
    grantError.value = errorText(e, '开通失败');
  } finally {
    granting.value = false;
  }
}

onMounted(async () => {
  await loadSession();
  if (session.user?.role !== 'admin') {
    void router.replace('/');
    return;
  }
  await loadAll();
});
</script>

<template>
  <div class="admin">
    <header class="admin-head">
      <div>
        <h1>管理台</h1>
        <p class="sub">审批接入站点、为账号开通各站点的访问授权、处理异常账号。</p>
      </div>
      <div class="head-ops">
        <button type="button" class="btn btn-ghost" :disabled="loading" @click="loadAll">
          <Icon name="refresh" :size="14" />
          刷新
        </button>
        <RouterLink class="btn btn-ghost" to="/">返回首页</RouterLink>
      </div>
    </header>

    <nav class="tabs" aria-label="管理台分区">
      <button
        v-for="item in tabs"
        :key="item.key"
        type="button"
        class="tab"
        :class="{ 'is-on': tab === item.key }"
        @click="tab = item.key"
      >
        {{ item.label }}
        <span v-if="item.key === 'review' && pendingClients.length" class="tab-badge">
          {{ pendingClients.length }}
        </span>
      </button>
    </nav>

    <p v-if="error" class="alert">{{ error }}</p>

    <!-- 概览 -->
    <section v-if="tab === 'overview'" class="metrics">
      <article class="metric-card">
        <span class="metric-label">账号总数</span>
        <b>{{ overview?.users ?? '—' }}</b>
        <span class="metric-foot">启用 {{ overview?.activeUsers ?? 0 }} · 管理员 {{ overview?.admins ?? 0 }}</span>
      </article>
      <article class="metric-card">
        <span class="metric-label">接入方</span>
        <b>{{ overview?.clients ?? '—' }}</b>
        <span class="metric-foot">待审批 {{ overview?.pendingClients ?? 0 }}</span>
      </article>
      <article class="metric-card">
        <span class="metric-label">访问授权</span>
        <b>{{ overview?.grants ?? '—' }}</b>
        <span class="metric-foot">已开通的用户 × 站点</span>
      </article>
      <article class="metric-card">
        <span class="metric-label">今日登录</span>
        <b>{{ overview?.loginsToday ?? '—' }}</b>
        <span class="metric-foot">按最近登录时间统计</span>
      </article>
    </section>

    <div v-if="tab === 'overview'" class="grid-2">
      <section class="block">
        <header class="block-head">
          <span class="block-title">待处理审批</span>
          <div class="block-tools">
            <button type="button" class="btn btn-sm btn-quiet" @click="tab = 'review'">去处理</button>
          </div>
        </header>
        <div class="block-body">
          <p v-if="!pendingClients.length" class="empty">没有待审批的接入申请。</p>
          <ul v-else class="mini-list">
            <li v-for="item in pendingClients" :key="item.clientId">
              <span class="mini-glyph">{{ item.name.slice(0, 1) }}</span>
              <span class="mini-id">
                <strong>{{ item.name }}</strong>
                <span class="mono">{{ item.clientId }}</span>
              </span>
              <button type="button" class="btn btn-sm" @click="tab = 'review'">审批</button>
            </li>
          </ul>
        </div>
      </section>

      <section class="block">
        <header class="block-head">
          <span class="block-title">最近的访问授权</span>
          <div class="block-tools">
            <button type="button" class="btn btn-sm btn-quiet" @click="tab = 'grants'">全部</button>
          </div>
        </header>
        <div class="block-body">
          <p v-if="!grants.length" class="empty">还没有开通任何访问授权。</p>
          <ul v-else class="mini-list">
            <li v-for="item in grants.slice(0, 5)" :key="`${item.userId}:${item.clientId}`">
              <span class="mini-glyph ghost">{{ item.clientName.slice(0, 1) }}</span>
              <span class="mini-id">
                <strong>{{ item.nickname || item.username }} → {{ item.clientName }}</strong>
                <span class="mono">{{ when(item.lastUsedAt) }}</span>
              </span>
            </li>
          </ul>
        </div>
      </section>
    </div>

    <!-- 审批 -->
    <section v-if="tab === 'review'" class="block">
      <header class="block-head">
        <span class="block-title">待审批接入申请</span>
        <div class="block-tools"><span class="mono dim">{{ pendingClients.length }} 条</span></div>
      </header>
      <div class="block-body">
        <p v-if="!pendingClients.length" class="empty">
          没有待审批的接入申请。配置里新增站点并重启身份服务后，会先落到这里等待确认。
        </p>
        <article v-for="item in pendingClients" :key="item.clientId" class="review-row">
          <div class="review-main">
            <div class="review-title">
              <span class="mini-glyph">{{ item.name.slice(0, 1) }}</span>
              <div>
                <strong>{{ item.name }}</strong>
                <span class="mono dim">{{ item.clientId }}</span>
              </div>
            </div>
            <dl class="kv-list">
              <div><dt>首页</dt><dd>{{ item.homepage || '—' }}</dd></div>
              <div><dt>回调白名单</dt><dd>{{ item.redirectUris.join(' , ') }}</dd></div>
              <div><dt>登出回跳</dt><dd>{{ item.postLogoutRedirectUris.join(' , ') || '—' }}</dd></div>
              <div><dt>声明时间</dt><dd>{{ when(item.createdAt) }}</dd></div>
            </dl>
            <label class="field">
              <span class="field-label">审批意见（可选）</span>
              <input v-model="noteDraft[item.clientId]" class="input" placeholder="例如：回调地址已核对" />
            </label>
          </div>
          <div class="review-ops">
            <button
              type="button"
              class="btn btn-primary"
              :disabled="busy === item.clientId"
              @click="reviewClient(item, 'approved')"
            >通过并上线</button>
            <button
              type="button"
              class="btn btn-danger"
              :disabled="busy === item.clientId"
              @click="reviewClient(item, 'rejected')"
            >驳回</button>
          </div>
        </article>
      </div>
    </section>

    <!-- 账号 -->
    <section v-if="tab === 'users'" class="block">
      <header class="block-head">
        <span class="block-title">账号</span>
        <div class="block-tools">
          <input
            v-model="keyword"
            class="input search"
            placeholder="搜索用户名 / 昵称 / 邮箱"
            @keyup.enter="searchUsers"
          />
          <button type="button" class="btn btn-sm" @click="searchUsers">搜索</button>
        </div>
      </header>
      <div class="block-body flush">
        <table class="table">
          <thead>
            <tr>
              <th>账号</th>
              <th>角色</th>
              <th>状态</th>
              <th>最近登录</th>
              <th class="num">授权</th>
              <th class="num">设备</th>
              <th class="ops-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in users" :key="item.id">
              <td>
                <strong>{{ item.nickname || item.username }}</strong>
                <span class="mono dim">@{{ item.username }} · {{ item.email || '无邮箱' }}</span>
              </td>
              <td>
                <span class="tag" :class="{ admin: item.role === 'admin' }">{{ item.role === 'admin' ? '管理员' : '成员' }}</span>
              </td>
              <td>
                <span class="tag" :class="item.status === 1 ? 'ok' : 'bad'">{{ item.status === 1 ? '正常' : '已停用' }}</span>
              </td>
              <td class="mono">{{ when(item.lastLoginAt) }}</td>
              <td class="num mono">{{ item.grants }}</td>
              <td class="num mono">{{ item.devices }}</td>
              <td class="ops-col">
                <button
                  type="button"
                  class="btn btn-sm btn-quiet"
                  :disabled="busy === item.id || item.id === session.user?.id"
                  @click="patchUser(item, { role: item.role === 'admin' ? 'user' : 'admin' })"
                >{{ item.role === 'admin' ? '降为成员' : '设为管理员' }}</button>
                <button
                  type="button"
                  class="btn btn-sm btn-quiet"
                  :disabled="busy === item.id || item.id === session.user?.id"
                  @click="patchUser(item, { status: item.status === 1 ? 0 : 1 })"
                >{{ item.status === 1 ? '停用' : '启用' }}</button>
                <button
                  type="button"
                  class="btn btn-sm btn-quiet"
                  :disabled="busy === item.id"
                  @click="kickUser(item)"
                >下线</button>
              </td>
            </tr>
            <tr v-if="!users.length">
              <td colspan="7" class="empty-cell">没有匹配的账号。</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 接入方 -->
    <section v-if="tab === 'clients'" class="block">
      <header class="block-head">
        <span class="block-title">接入方</span>
        <div class="block-tools"><span class="mono dim">{{ clients.length }} 个</span></div>
      </header>
      <div class="block-body flush">
        <table class="table">
          <thead>
            <tr>
              <th>站点</th>
              <th>审批</th>
              <th>状态</th>
              <th>授权方式</th>
              <th class="num">授权</th>
              <th class="ops-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="item in approvedClients" :key="item.clientId">
              <tr>
                <td>
                  <strong>{{ item.name }}</strong>
                  <span class="mono dim">{{ item.clientId }} · {{ item.homepage || '无首页' }}</span>
                </td>
                <td>
                  <span class="tag" :class="item.reviewStatus === 'approved' ? 'ok' : 'bad'">
                    {{ item.reviewStatus === 'approved' ? '已通过' : '已驳回' }}
                  </span>
                </td>
                <td>
                  <span class="tag" :class="item.enabled ? 'ok' : 'off'">{{ item.enabled ? '启用' : '停用' }}</span>
                </td>
                <td>
                  <button
                    type="button"
                    class="policy-switch"
                    :class="{ 'is-open': !item.requireGrant }"
                    :disabled="busy === item.clientId"
                    :title="item.requireGrant ? '点击改为：用户登录后自己确认即可进入' : '点击改为：必须由管理员开通授权'"
                    @click="toggleRequireGrant(item)"
                  >
                    <span class="policy-dot" />
                    {{ item.requireGrant ? '管理员授权' : '用户自助' }}
                  </button>
                </td>
                <td class="num mono">{{ item.grants }}</td>
                <td class="ops-col">
                  <button type="button" class="btn btn-sm btn-quiet" :disabled="busy === item.clientId" @click="toggleClient(item)">
                    {{ item.enabled ? '停用' : '启用' }}
                  </button>
                  <button type="button" class="btn btn-sm btn-quiet" @click="editing = editing === item.clientId ? '' : item.clientId; redirectDraft = item.redirectUris.join('\n')">
                    {{ editing === item.clientId ? '收起' : '回调白名单' }}
                  </button>
                </td>
              </tr>
              <tr v-if="editing === item.clientId" class="edit-row">
                <td colspan="6">
                  <label class="field">
                    <span class="field-label">每行一个回调地址，必须与站点实际回调完全一致</span>
                    <textarea v-model="redirectDraft" class="input textarea" rows="3"></textarea>
                  </label>
                  <div class="edit-ops">
                    <button type="button" class="btn btn-sm" @click="editing = ''">取消</button>
                    <button type="button" class="btn btn-sm btn-primary" :disabled="busy === item.clientId" @click="saveRedirects(item)">
                      保存
                    </button>
                  </div>
                </td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 访问授权 -->
    <section v-if="tab === 'grants'" class="block">
      <header class="block-head">
        <span class="block-title">访问授权</span>
        <div class="block-tools"><span class="mono dim">{{ grants.length }} 条</span></div>
      </header>

      <div class="block-body grant-create-body">
        <div class="grant-create">
          <div class="grant-create-intro">
            <strong>开通授权</strong>
            <span>仅用于「管理员授权」站点：开通后用户即可进入该站点，未开通的账号会在登录时被拦下。设为「用户自助」的站点无需在这里开通。</span>
          </div>
          <div class="grant-create-form">
            <label class="field grant-field">
              <span class="field-label">账号</span>
              <select v-model="grantUserId" class="input">
                <option value="" disabled>选择账号</option>
                <option v-for="item in users" :key="item.id" :value="item.id">
                  {{ item.nickname || item.username }}（@{{ item.username }}{{ item.status !== 1 ? ' · 已停用' : '' }}）
                </option>
              </select>
            </label>
            <label class="field grant-field">
              <span class="field-label">站点</span>
              <select v-model="grantClientId" class="input">
                <option value="" disabled>选择站点</option>
                <option v-for="item in grantableClients" :key="item.clientId" :value="item.clientId">
                  {{ item.name }}（{{ item.clientId }}）{{ item.requireGrant ? '' : ' · 用户自助' }}
                </option>
              </select>
            </label>
            <label class="field grant-field grant-field-note">
              <span class="field-label">备注（可选）</span>
              <input
                v-model="grantNote"
                class="input"
                placeholder="例如：博客站内容组，2026-11 开通"
                @keyup.enter="createGrant"
              />
            </label>
            <button type="button" class="btn btn-primary grant-field-btn" :disabled="granting" @click="createGrant">
              <span v-if="granting" class="spin" />
              <span v-else>开通授权</span>
            </button>
          </div>
          <div v-if="grantError" class="notice notice-error">{{ grantError }}</div>
          <p v-else-if="selectedGrantClient && !selectedGrantClient.requireGrant" class="hint">
            「{{ selectedGrantClient.name }}」是用户自助站点，账号登录后自己确认即可进入，无需管理员开通。
          </p>
          <p v-else class="hint">
            已开通：{{ grantedKeys.size }} 条 · 站内现有 {{ users.length }} 个账号，可在「账号」页签搜索。
          </p>
        </div>
      </div>

      <div class="block-body flush">
        <table class="table">
          <thead>
            <tr>
              <th>用户</th>
              <th>站点</th>
              <th>开通人</th>
              <th>备注</th>
              <th>最近使用</th>
              <th class="ops-col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in grants" :key="`${item.userId}:${item.clientId}`">
              <td>
                <strong>{{ item.nickname || item.username }}</strong>
                <span class="mono dim">@{{ item.username }}</span>
              </td>
              <td>{{ item.clientName }}<span class="mono dim">{{ item.clientId }}</span></td>
              <td>{{ item.grantedBy === 'self' ? '用户自助' : (item.grantedByName || item.grantedBy || '系统') }}</td>
              <td class="note-cell">{{ item.note || '—' }}</td>
              <td class="mono">{{ when(item.lastUsedAt) }}</td>
              <td class="ops-col">
                <button
                  type="button"
                  class="btn btn-sm btn-quiet"
                  :disabled="busy === `${item.userId}:${item.clientId}`"
                  @click="revokeGrant(item)"
                >收回</button>
              </td>
            </tr>
            <tr v-if="!grants.length">
              <td colspan="6" class="empty-cell">还没有任何访问授权，用上方表单开通第一条。</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <div v-if="toast" class="toast" :class="`toast-${toast.kind}`">{{ toast.text }}</div>
  </div>
</template>

<style scoped>
.admin {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.admin-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  flex-wrap: wrap;
}

.admin-head h1 {
  margin: 0;
  font-size: 26px;
  font-weight: 640;
  letter-spacing: -0.01em;
}

.sub {
  margin: 6px 0 0;
  font-size: 12.5px;
  color: var(--ink-3);
}

.head-ops {
  display: flex;
  align-items: center;
  gap: 8px;
}

.head-ops .btn {
  gap: 6px;
}

.tabs {
  display: flex;
  align-items: stretch;
  gap: 4px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 4px;
  overflow-x: auto;
}

.tab {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 36px;
  padding: 0 16px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--ink-3);
  font-size: 12.5px;
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.14s ease, color 0.14s ease;
}

.tab:hover {
  background: var(--surface-2);
  color: var(--ink);
}

.tab.is-on {
  background: var(--signal-soft);
  color: var(--signal-2);
  font-weight: 600;
}

.tab-badge {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  display: inline-grid;
  place-items: center;
  border-radius: 999px;
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 10px;
}

.metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.metric-card {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 16px 18px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 14px;
  box-shadow: var(--shadow-card);
}

.metric-label {
  font-size: 11.5px;
  color: var(--ink-4);
}

.metric-card b {
  font-family: var(--font-mono);
  font-size: 26px;
  font-weight: 620;
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
}

.metric-foot {
  font-size: 11px;
  color: var(--ink-4);
}

.grid-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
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
  border-bottom: 1px dashed var(--line);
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
  flex: none;
  font-size: 12px;
  font-weight: 600;
  color: var(--signal);
  background: var(--signal-soft);
  border-radius: 10px;
}

.mini-glyph.ghost {
  color: var(--ink-3);
  background: var(--surface-2);
  border-color: var(--line);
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
}

.empty {
  margin: 0;
  color: var(--ink-4);
  font-size: 12px;
  line-height: 1.8;
}

.alert {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--danger-line);
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 12px;
  border-radius: 10px;
}

.review-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 170px;
  gap: 18px;
  padding: 16px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  border-radius: 12px;
}

.review-row + .review-row {
  margin-top: 12px;
}

.review-title {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.review-title strong {
  display: block;
  font-size: 14px;
}

.review-title .mono {
  font-size: 10.5px;
  color: var(--ink-4);
}

.review-ops {
  display: flex;
  flex-direction: column;
  gap: 8px;
  justify-content: center;
}

.table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
}

.table th {
  text-align: left;
  padding: 10px 14px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--ink-4);
  background: var(--surface-2);
  border-bottom: 1px solid var(--line);
  white-space: nowrap;
}

.table td {
  padding: 10px 14px;
  border-bottom: 1px solid var(--line);
  vertical-align: middle;
}

.table tr:last-child td {
  border-bottom: 0;
}

.table td strong {
  display: block;
  font-size: 12.5px;
  font-weight: 600;
}

.table td .mono {
  display: block;
  font-size: 10.5px;
  color: var(--ink-4);
}

.table .num {
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.ops-col {
  text-align: right;
  white-space: nowrap;
}

.ops-col .btn {
  margin-left: 4px;
}

.search {
  height: 30px;
  width: 220px;
  font-size: 12px;
}

.tag {
  display: inline-block;
  padding: 1px 9px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  font-size: 11px;
  color: var(--ink-3);
}

.tag.ok {
  border-color: var(--signal-line);
  background: var(--signal-soft);
  color: var(--signal-2);
}

.policy-switch {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-2);
  color: var(--ink-2);
  font-size: 11.5px;
  cursor: pointer;
  transition: background 0.14s ease, border-color 0.14s ease, color 0.14s ease;
}

.policy-switch:hover:not(:disabled) {
  border-color: var(--signal-line);
  background: var(--signal-soft);
  color: var(--signal-2);
}

.policy-switch:disabled {
  opacity: 0.55;
  cursor: default;
}

.policy-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--ink-4);
}

.policy-switch.is-open {
  border-color: var(--signal-line);
  background: var(--signal-soft);
  color: var(--signal-2);
}

.policy-switch.is-open .policy-dot {
  background: var(--signal);
}

.tag.bad {
  border-color: var(--danger-line);
  background: var(--danger-soft);
  color: var(--danger);
}

.tag.off {
  border-color: var(--line-strong);
  background: var(--surface-3);
  color: var(--ink-4);
}

.tag.admin {
  border-color: var(--ink);
  background: var(--ink);
  color: #fff;
}

.empty-cell {
  text-align: center;
  color: var(--ink-4);
  padding: 22px 0;
  font-size: 12px;
}

.edit-row td {
  background: var(--surface-2);
  border-bottom: 1px solid var(--line);
}

.textarea {
  height: auto;
  padding: 8px 12px;
  font-family: var(--font-mono);
  font-size: 11.5px;
  line-height: 1.7;
  resize: vertical;
}

.edit-ops {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 8px;
}

.scopes {
  max-width: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.toast {
  position: fixed;
  left: 50%;
  bottom: 24px;
  transform: translateX(-50%);
  z-index: 40;
  padding: 10px 16px;
  font-size: 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface);
  box-shadow: var(--shadow-pop);
}

.toast-error {
  color: var(--danger);
}

/* ---------------------------------------------------- 开通授权表单 */
.grant-create-body {
  background: var(--signal-soft);
  border-bottom: 1px solid var(--signal-line);
}

.grant-create {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.grant-create-intro {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.grant-create-intro strong {
  font-size: 14px;
  font-weight: 640;
  color: var(--ink);
}

.grant-create-intro span {
  font-size: 12px;
  color: var(--ink-2);
  max-width: 72ch;
}

.grant-create-form {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  flex-wrap: wrap;
}

.grant-field {
  min-width: 0;
}

.grant-field select {
  cursor: pointer;
}

.grant-field-note {
  flex: 1 1 220px;
}

.grant-field-btn {
  height: 44px;
  flex: none;
}

.note-cell {
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ink-2);
}

@media (max-width: 980px) {
  .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .grid-2 {
    grid-template-columns: 1fr;
  }
  .review-row {
    grid-template-columns: 1fr;
  }
  .review-ops {
    flex-direction: row;
  }
  .tabs {
    overflow-x: auto;
  }
  .search {
    width: 150px;
  }
}
</style>
