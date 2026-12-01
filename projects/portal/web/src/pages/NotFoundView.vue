<template>
  <div class="not-found container">
    <p class="mono code">ERROR 404</p>
    <h1 class="number">404</h1>
    <p class="message">这个地址没有对应的页面。</p>
    <p class="hint">可能是链接已经过期，或者页面搬到了别处。</p>
    <div class="actions">
      <RouterLink to="/" class="btn btn-primary">回到首页</RouterLink>
      <RouterLink to="/projects" class="btn btn-ghost">看看项目</RouterLink>
    </div>
  </div>
</template>

<style scoped>
.not-found {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  min-height: 66vh;
  padding-block: clamp(72px, 10vw, 120px);
}

.code {
  font-size: 11px;
}

.number {
  margin-top: 10px;
  font-size: clamp(88px, 16vw, 168px);
  line-height: 0.92;
  letter-spacing: -0.05em;
}

.message {
  margin-top: 20px;
  font-family: var(--font-display);
  font-size: clamp(20px, 2.2vw, 26px);
  font-weight: 700;
}

.hint {
  margin-top: 8px;
  color: var(--ink-2);
  font-size: var(--fs-small);
}

.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 32px;
}
</style>
