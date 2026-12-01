<script setup lang="ts">
import MessageWall from '@/components/islands/MessageWall.vue';
</script>

<template>
  <div class="wall-page">
    <header class="wall-head">
      <span class="wall-kicker">MESSAGE WALL</span>
      <h1>留言墙</h1>
      <p>把今天的心情，贴在这片樱花湖边</p>
    </header>
    <MessageWall />
  </div>
</template>

<style scoped>
.wall-page {
  position: relative;
  min-height: 100vh;
}

/* 彩色背景上盖一层很轻的粉紫氛围，不再压成黑白 */
.wall-page::before {
  content: '';
  position: fixed;
  inset: 0;
  z-index: 0;
  background: radial-gradient(
    130% 90% at 50% 30%,
    rgba(255, 183, 209, 0.2) 0%,
    rgba(167, 139, 250, 0.12) 42%,
    rgba(42, 22, 58, 0.4) 100%
  );
  pointer-events: none;
}

/* 不能加 z-index：会把内部 fixed 弹幕层困在低层级里，被顶栏/播放器盖住 */
.wall-page :deep(.wall) {
  position: relative;
}

/* 顶部小刊头：贴纸感，不挡弹幕 */
.wall-head {
  position: fixed;
  top: 78px;
  left: 50%;
  z-index: 6;
  transform: translateX(-50%);
  width: min(92vw, 520px);
  text-align: center;
  pointer-events: none;
}
.wall-kicker {
  display: inline-block;
  padding: 3px 14px;
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.82);
  color: #e85e90;
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 2px;
}
.wall-head h1 {
  margin: 10px 0 4px;
  color: #fff;
  font-family: var(--font-title);
  font-size: clamp(28px, 5vw, 42px);
  letter-spacing: 2px;
  text-shadow: 0 4px 20px rgba(88, 38, 118, 0.5);
}
.wall-head p {
  margin: 0;
  color: rgba(255, 255, 255, 0.86);
  font-family: var(--font-body);
  font-size: 14px;
  letter-spacing: 1px;
  text-shadow: 0 2px 12px rgba(88, 38, 118, 0.5);
}

/* 弹幕气泡：粉紫描边 + 渐变头像，呼应可爱青春基调 */
.wall-page :deep(.danmaku),
.wall-page :deep(.cloud li) {
  border-color: rgba(255, 255, 255, 0.9);
  background: rgba(255, 255, 255, 0.94);
  color: #3a2b44;
  box-shadow: 0 8px 22px rgba(167, 139, 250, 0.28);
}
.wall-page :deep(.avatar) {
  background: linear-gradient(135deg, #ff7ba9 0%, #a78bfa 100%);
  color: #fff;
}
.wall-page :deep(.name) {
  color: #a78bfa;
}

.wall-page :deep(.state),
.wall-page :deep(.status) {
  color: rgba(255, 255, 255, 0.92);
  text-shadow: 0 2px 12px rgba(88, 38, 118, 0.6);
}

/* 底部输入条：白面 + 樱花粉发送键 */
.wall-page :deep(.composer) {
  bottom: 96px;
  border-color: rgba(255, 255, 255, 0.92);
  box-shadow: 0 18px 48px rgba(167, 139, 250, 0.34);
}
.wall-page :deep(.composer button[type='submit']) {
  background: linear-gradient(135deg, #ff7ba9 0%, #a78bfa 100%);
  color: #fff;
  box-shadow: 0 6px 16px rgba(255, 123, 169, 0.34);
}
.wall-page :deep(.composer .nick) {
  border-color: rgba(167, 139, 250, 0.35);
  color: #7a628c;
}
.wall-page :deep(.nick-panel) {
  border-color: rgba(255, 255, 255, 0.92);
  box-shadow: 0 18px 48px rgba(167, 139, 250, 0.3);
}

@media (max-width: 760px) {
  .wall-head {
    top: 58px;
  }
  .wall-head p {
    font-size: 12px;
  }
  .wall-page :deep(.composer) {
    bottom: 88px;
  }
}
</style>
