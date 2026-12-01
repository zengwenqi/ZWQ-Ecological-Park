<script setup lang="ts">
import { computed } from 'vue';
import { useRoute } from 'vue-router';
import Icon from '@/components/Icon.vue';

const route = useRoute();

const notFound = computed(() => route.name === 'not-found');
const code = computed(() => (notFound.value ? '404' : String(route.query.code || '400')));
const title = computed(() => {
  if (notFound.value) return '这个页面走丢了';
  return typeof route.query.title === 'string' ? route.query.title : '请求没能完成';
});
const detail = computed(() => {
  if (notFound.value) return '地址可能输错了，或者这个页面已经搬家。';
  return typeof route.query.detail === 'string' ? route.query.detail : '请回到应用重新发起，或稍后再试。';
});
</script>

<template>
  <div class="oops fade-up">
    <article class="block oops-card">
      <header class="block-head">
        <span class="block-idx">ERR</span>
        <span class="block-title">Request failed</span>
        <span class="block-tools"><span class="chip chip-warn">HTTP {{ code }}</span></span>
      </header>

      <div class="block-body oops-body">
        <span class="oops-icon"><Icon name="warning" :size="20" /></span>
        <h1 class="title">{{ title }}</h1>
        <p class="sub">{{ detail }}</p>

        <div class="oops-actions">
          <RouterLink to="/" class="btn btn-ghost">回到首页</RouterLink>
          <RouterLink to="/login" class="btn btn-primary">去登录</RouterLink>
        </div>

        <p class="hint oops-tip">如果你是从某个站点跳转过来的，回到那个站点重新点击「登录」即可。</p>
      </div>
    </article>
  </div>
</template>

<style scoped>
.oops {
  display: flex;
  justify-content: center;
  padding: clamp(16px, 6vh, 56px) 0;
}

.oops-card {
  width: 100%;
  max-width: 520px;
}

.oops-body {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 12px;
  padding: 24px;
}

.oops-icon {
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  background: var(--danger-soft);
  border: 1px solid var(--danger-line);
  color: var(--danger);
}

.oops-body .sub {
  max-width: 42ch;
}

.oops-actions {
  display: flex;
  gap: 8px;
  margin-top: 6px;
  flex-wrap: wrap;
}

.oops-tip {
  margin-top: 6px;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
  width: 100%;
}
</style>
