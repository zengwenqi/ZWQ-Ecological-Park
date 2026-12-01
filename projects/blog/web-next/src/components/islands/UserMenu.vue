<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { bootstrap, booting, loggedIn, logoutSso, user } from '@/lib/auth';

const open = ref(false);
const root = ref<HTMLElement | null>(null);

const displayName = computed(() => user.value?.nickname || user.value?.username || '我');
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase());

function onDocumentClick(event: MouseEvent) {
  if (root.value && !root.value.contains(event.target as Node)) {
    open.value = false;
  }
}

onMounted(() => {
  void bootstrap();
  document.addEventListener('click', onDocumentClick);
});

onBeforeUnmount(() => document.removeEventListener('click', onDocumentClick));

function doLogout() {
  open.value = false;
  // 单点登出：本地会话清空后交给统一身份结束 SSO
  logoutSso('/');
}
</script>

<template>
  <div ref="root" class="um">
    <span v-if="booting" class="um-skeleton" aria-hidden="true"></span>

    <RouterLink v-else-if="!loggedIn" class="um-login" to="/login">登录</RouterLink>

    <template v-else>
      <button type="button" class="um-trigger" :aria-expanded="open" @click="open = !open">
        <img v-if="user?.avatarUrl" class="um-avatar" :src="user.avatarUrl" :alt="displayName" />
        <span v-else class="um-avatar um-avatar-text">{{ initial }}</span>
        <span class="um-name">{{ displayName }}</span>
      </button>

      <div v-if="open" class="um-menu" role="menu">
        <RouterLink class="um-item" to="/me" role="menuitem" @click="open = false">个人中心</RouterLink>
        <RouterLink class="um-item" to="/write" role="menuitem" @click="open = false">发布文章</RouterLink>
        <RouterLink class="um-item" to="/music" role="menuitem" @click="open = false">我的歌单</RouterLink>
        <RouterLink v-if="user?.admin" class="um-item" to="/admin" role="menuitem" @click="open = false">管理台</RouterLink>
        <button class="um-item um-danger" type="button" role="menuitem" @click="doLogout">退出登录</button>
      </div>
    </template>
  </div>
</template>

<style scoped>
.um {
  position: relative;
  margin-left: 6px;
  font-family: var(--font-ui);
  font-size: var(--fs-small);
}
.um-skeleton {
  display: block;
  width: 62px;
  height: 26px;
  border-radius: var(--radius-full);
  background: var(--head-hover, rgba(0, 0, 0, 0.06));
}
.um-login {
  display: inline-block;
  padding: 5px 16px;
  border: 1px solid var(--head-line, var(--line));
  border-radius: var(--radius-full);
  color: var(--head-ink, var(--ink));
  transition: border-color 200ms linear, color 200ms linear, background 160ms linear;
}
.um-login:hover {
  background: var(--head-hover, rgba(0, 0, 0, 0.06));
}
.um-trigger {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 3px 10px 3px 3px;
  border: 1px solid var(--head-line, var(--line));
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--head-ink, var(--ink));
  font: inherit;
  cursor: pointer;
  transition: background 160ms linear, border-color 200ms linear;
}
.um-trigger:hover {
  background: var(--head-hover, rgba(0, 0, 0, 0.06));
}
.um-avatar {
  width: 24px;
  height: 24px;
  border-radius: var(--radius-full);
  object-fit: cover;
  display: block;
}
.um-avatar-text {
  display: grid;
  place-items: center;
  background: var(--head-ink, var(--ink));
  color: var(--surface, #fff);
  font-size: 12px;
  font-weight: 600;
}
.um-name {
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.um-menu {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  min-width: 150px;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  box-shadow: var(--shadow-2);
  display: grid;
  gap: 2px;
  z-index: 60;
}
.um-item {
  display: block;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--ink);
  font: inherit;
  text-align: left;
  cursor: pointer;
  white-space: nowrap;
}
.um-item:hover {
  background: rgba(0, 0, 0, 0.05);
}
.um-danger {
  color: #b42318;
}
@media (max-width: 760px) {
  .um-name {
    display: none;
  }
}
</style>
