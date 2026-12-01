<script setup lang="ts">
import { computed } from 'vue';
import { day, typeLabel, type ArticleSummary } from '@/lib/posts';
import { coverOf } from '@/lib/cover';

const props = defineProps<{ post: ArticleSummary; featured?: boolean }>();

const iso = computed(() => day(props.post.publishedAt ?? props.post.createdAt));
const label = computed(() => typeLabel(props.post.type));
/** 有封面用原图，没有则按标题生成一张文字封面图片 */
const coverSrc = computed(() => coverOf(props.post, `${label.value} · ${iso.value}`));

</script>

<template>
  <RouterLink class="post-card" :class="{ featured }" :to="`/posts/${post.slug || post.id}`">
    <div class="cover">
      <img :src="coverSrc" alt="" loading="lazy" width="400" height="260" />
    </div>
    <div class="body">
      <div class="kicker">
        <span class="type">{{ label }}</span>
        <span class="dot" aria-hidden="true">·</span>
        <time>{{ iso }}</time>
      </div>
      <h3>{{ post.title }}</h3>
      <p v-if="post.description" class="desc">{{ post.description }}</p>
      <div class="foot">
        <span class="tags">
          <span v-for="tag in post.tags.slice(0, 2)" :key="tag" class="tag">{{ tag }}</span>
        </span>
        <span class="heat">
          <span class="heat-item" title="阅读量">◐ {{ post.viewCount ?? 0 }}</span>
          <span class="heat-item" title="点赞量">♥ {{ post.likeCount ?? 0 }}</span>
          <span class="arrow" aria-hidden="true">↗</span>
        </span>
      </div>
    </div>
  </RouterLink>
</template>

<style scoped>
.post-card {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  color: inherit;
  text-decoration: none;
  transition: border-color 180ms var(--ease-out), transform 180ms var(--ease-out), box-shadow 180ms var(--ease-out);
}
.post-card:hover {
  color: inherit;
  border-color: var(--ink-3);
  transform: translateY(-3px);
  box-shadow: var(--shadow-2);
}
.cover {
  position: relative;
  aspect-ratio: 16 / 10;
  overflow: hidden;
  background: var(--surface-2);
}
.cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 500ms var(--ease-out);
}
.post-card:hover .cover img {
  transform: scale(1.05);
}
/* 头条卡片：宽屏改横向，封面在左、信息在右 */
@media (min-width: 780px) {
  .post-card.featured {
    flex-direction: row;
  }
  .post-card.featured .cover {
    flex: 0 0 46%;
    aspect-ratio: auto;
    min-height: 280px;
  }
  .post-card.featured .body {
    padding: 30px 32px 24px;
  }
  .post-card.featured h3 {
    font-size: 25px;
  }
  .post-card.featured .desc {
    height: auto;
    -webkit-line-clamp: 3;
    font-size: 14px;
  }
}
.body {
  flex: 1;
  display: flex;
  flex-direction: column;
  padding: 20px 22px 18px;
}
.kicker {
  display: flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 12px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
}
.kicker .type {
  color: var(--brand);
  font-weight: 600;
  letter-spacing: 1px;
}
.kicker .dot {
  color: var(--line-dash);
}
h3 {
  margin: 0;
  font-size: 19px;
  line-height: 1.45;
  letter-spacing: -0.01em;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.desc {
  margin: 10px 0 0;
  color: var(--ink-2);
  font-size: 13.5px;
  line-height: 1.7;
  height: 46px;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
.foot {
  margin-top: auto;
  padding-top: 18px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.tag {
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
}
.tag::before {
  content: '#';
  color: var(--ink-3);
  opacity: 0.6;
}
.heat {
  display: flex;
  align-items: center;
  gap: 10px;
}
.heat-item {
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
  letter-spacing: 0.3px;
}
.arrow {
  flex: 0 0 auto;
  color: var(--ink-3);
  font-size: 15px;
  transition: color 150ms linear, transform 150ms var(--ease-out);
}
.post-card:hover .arrow {
  color: var(--brand);
  transform: translate(2px, -2px);
}
/* 触屏没有 hover：去掉位移/缩放，改为按压反馈，避免点后卡在悬停态 */
@media (hover: none) {
  .post-card:hover {
    border-color: var(--line);
    transform: none;
    box-shadow: none;
  }
  .post-card:hover .cover img,
  .post-card:hover .arrow {
    transform: none;
  }
  .post-card:active {
    border-color: var(--ink-3);
    box-shadow: var(--shadow-1);
  }
}
</style>
