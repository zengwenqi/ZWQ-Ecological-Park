<script setup lang="ts">
const year = new Date().getFullYear();
</script>

<template>
  <footer class="foot">
    <p class="line">© {{ year }} 小站 · 记录技术，也记录生活</p>
    <p class="line sub">Powered by Vue · 设计灵感来自喜欢的那些小站</p>
  </footer>
</template>

<style scoped>
.foot {
  min-height: 150px;
  margin-top: 56px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  background: transparent;
  border-top: 1px solid var(--line);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: var(--fs-small);
  position: relative;
  z-index: 1;
}
.line {
  margin: 0;
}
.sub {
  font-size: var(--fs-caption);
  color: var(--ink-3);
}
</style>
