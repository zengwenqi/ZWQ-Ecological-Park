<script setup lang="ts">
import LoginPanel from '@/components/islands/LoginPanel.vue';
</script>

<template>
  <section class="login-wrap">
    <LoginPanel />
  </section>
</template>

<style scoped>
.login-wrap {
  display: grid;
  place-items: center;
  min-height: calc(100vh - var(--header-h) - 220px);
  padding-block: var(--sp-6) var(--sp-8);
}
</style>
