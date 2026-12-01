<script setup lang="ts">
import { computed, ref } from 'vue';
import { priceText, timeAgo, verdictLabel, type FoodCheckin } from '@/lib/food';

/**
 * 食记卡片：媒体 + 店铺信息 + 互动。
 * 数据变更交给父组件调接口，卡片只负责呈现与事件，方便公共广场与我的空间复用。
 */
const props = withDefaults(
  defineProps<{
    item: FoodCheckin;
    mineView?: boolean;
    pending?: boolean;
  }>(),
  { mineView: false, pending: false }
);

const emit = defineEmits<{
  (event: 'like'): void;
  (event: 'want'): void;
  (event: 'edit'): void;
  (event: 'remove'): void;
  (event: 'open'): void;
}>();

const cover = computed(() => props.item.media[0] ?? null);
const extraMedia = computed(() => Math.max(0, props.item.media.length - 1));
const isVideo = computed(() => cover.value?.type === 'video');
const hoverPlay = ref<HTMLVideoElement | null>(null);
const wanted = computed(() => props.item.wanted);
const liked = computed(() => props.item.liked);

function onEnter() {
  if (hoverPlay.value && isVideo.value) void hoverPlay.value.play().catch(() => undefined);
}

function onLeave() {
  if (hoverPlay.value && isVideo.value) {
    hoverPlay.value.pause();
    hoverPlay.value.currentTime = 0;
  }
}

const initial = computed(() => (props.item.authorName || '食').slice(0, 1));
</script>

<template>
  <article class="fcard" :class="[`is-${item.verdict}`, { pending }]" @click="emit('open')">
    <div class="media" :class="{ empty: !cover }" @mouseenter="onEnter" @mouseleave="onLeave">
      <template v-if="cover">
        <video
          v-if="isVideo"
          ref="hoverPlay"
          :src="cover.url"
          muted
          loop
          playsinline
          preload="metadata"
          class="cover"
        ></video>
        <img v-else :src="cover.url" :alt="item.spot.name" class="cover" loading="lazy" />
      </template>
      <span v-else class="media-fallback" aria-hidden="true">
        <svg viewBox="0 0 24 24" width="30" height="30">
          <path d="M6 3v8a3 3 0 0 0 3 3v7M6 3v6M9 3v6M17 3c-1.4 2-2 4-2 6 0 1.6.8 2.6 2 3v9"
            fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
        </svg>
      </span>

      <span class="badge-verdict" :class="item.verdict">{{ verdictLabel(item.verdict) }}</span>
      <span v-if="extraMedia > 0" class="badge-count">+{{ extraMedia }}</span>
      <span v-if="item.visibility === 'private'" class="badge-private">仅自己可见</span>

      <span v-if="item.rating" class="rating" :aria-label="`${item.rating} 星`">
        <i v-for="n in 5" :key="n" :class="{ on: n <= item.rating }">★</i>
      </span>
    </div>

    <div class="body">
      <h3 class="title">
        {{ item.spot.name }}
        <span v-if="item.spot.category" class="chip">{{ item.spot.category }}</span>
      </h3>

      <p class="meta">
        <span v-if="item.spot.address" class="addr">
          <svg viewBox="0 0 24 24" width="12" height="12" aria-hidden="true">
            <path d="M12 21s7-6.1 7-11a7 7 0 1 0-14 0c0 4.9 7 11 7 11z" fill="none" stroke="currentColor" stroke-width="1.7" />
            <circle cx="12" cy="10" r="2.5" fill="none" stroke="currentColor" stroke-width="1.7" />
          </svg>
          {{ item.spot.address }}
        </span>
        <span v-if="priceText(item.spot.pricePerPerson)" class="price">{{ priceText(item.spot.pricePerPerson) }}</span>
      </p>

      <p v-if="item.content" class="text">{{ item.content }}</p>

      <footer class="foot">
        <span class="author">
          <span class="avatar">
            <img v-if="item.authorAvatar" :src="item.authorAvatar" alt="" />
            <span v-else>{{ initial }}</span>
          </span>
          <span class="who">
            <b>{{ item.authorName }}</b>
            <span>{{ timeAgo(item.createdAt) }}</span>
          </span>
        </span>

        <span class="actions">
          <span class="act views" title="阅读量">
            <svg viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
              <path
                d="M2 12s3.6-6.5 10-6.5S22 12 22 12s-3.6 6.5-10 6.5S2 12 2 12z"
                fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"
              />
              <circle cx="12" cy="12" r="2.6" fill="none" stroke="currentColor" stroke-width="1.6" />
            </svg>
            <span>{{ item.viewCount ?? 0 }}</span>
          </span>

          <button type="button" class="act" :class="{ on: liked }" :aria-pressed="liked" @click.stop="emit('like')">
            <svg viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
              <path
                d="M12 20s-7.2-4.4-9-9a5 5 0 0 1 9-3 5 5 0 0 1 9 3c-1.8 4.6-9 9-9 9z"
                :fill="liked ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"
              />
            </svg>
            <span>{{ item.likeCount ?? 0 }}</span>
          </button>

          <button
            v-if="!item.mine"
            type="button"
            class="act want"
            :class="{ on: wanted }"
            :disabled="wanted"
            @click.stop="emit('want')"
          >
            {{ wanted ? '已在待打卡' : '+ 待打卡' }}
          </button>

          <template v-else-if="mineView">
            <button type="button" class="act ghost" @click.stop="emit('edit')">编辑</button>
            <button type="button" class="act danger" @click.stop="emit('remove')">删除</button>
          </template>
        </span>
      </footer>

      <p v-if="item.wantCount > 0" class="want-count">被 {{ item.wantCount }} 人加入了待打卡</p>
    </div>
  </article>
</template>

<style scoped>
.fcard {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
  overflow: hidden;
  cursor: pointer;
  transition: border-color 180ms linear, box-shadow 220ms var(--ease-out), transform 220ms var(--ease-out);
}

.fcard:hover {
  border-color: var(--line-dash);
  box-shadow: var(--shadow-2);
  transform: translateY(-3px);
}

.fcard.pending {
  opacity: 0.55;
  pointer-events: none;
}

/* ---------- 媒体 ---------- */
.media {
  position: relative;
  aspect-ratio: 16 / 10;
  background: var(--surface-2);
  overflow: hidden;
}

.media.empty {
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, rgba(217, 119, 87, 0.14), rgba(217, 119, 87, 0.04));
  color: rgba(217, 119, 87, 0.72);
}

.cover {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
  transition: transform 420ms var(--ease-out);
}

.fcard:hover .cover {
  transform: scale(1.04);
}

.media-fallback {
  display: grid;
  place-items: center;
}

.badge-verdict {
  position: absolute;
  top: 10px;
  left: 10px;
  padding: 3px 10px;
  border-radius: var(--radius-full);
  font-family: var(--font-ui);
  font-size: 11px;
  letter-spacing: 0.4px;
  color: #fff;
  backdrop-filter: blur(6px);
}

.badge-verdict.good {
  background: rgba(203, 96, 60, 0.92);
}

.badge-verdict.bad {
  background: rgba(84, 100, 118, 0.92);
}

.badge-count {
  position: absolute;
  top: 10px;
  right: 10px;
  padding: 3px 8px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 10.5px;
}

.badge-private {
  position: absolute;
  bottom: 10px;
  right: 10px;
  padding: 3px 9px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.55);
  color: rgba(255, 255, 255, 0.9);
  font-family: var(--font-ui);
  font-size: 10.5px;
}

.rating {
  position: absolute;
  bottom: 10px;
  left: 10px;
  display: inline-flex;
  gap: 1px;
  padding: 3px 8px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.48);
  backdrop-filter: blur(6px);
}

.rating i {
  font-style: normal;
  font-size: 10px;
  line-height: 1;
  color: rgba(255, 255, 255, 0.24);
}

.rating i.on {
  color: #ffce7a;
}

/* ---------- 正文 ---------- */
.body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px 16px 12px;
}

.title {
  margin: 0;
  font-size: 16px;
  letter-spacing: 0.4px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.title:hover {
  text-decoration: underline;
  text-underline-offset: 4px;
}

.chip {
  padding: 1px 8px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 10.5px;
  font-weight: 400;
}

.meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
  min-height: 16px;
}

.addr {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.price {
  flex: 0 0 auto;
  color: var(--ink-2);
}

.text {
  margin: 0;
  font-family: var(--font-body);
  font-size: 13.5px;
  line-height: 1.8;
  color: var(--ink-2);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: 2px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
}

.author {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.avatar {
  width: 26px;
  height: 26px;
  flex: 0 0 auto;
  border-radius: 50%;
  overflow: hidden;
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, #e8a184, #c56a48);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 12px;
}

.avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.who {
  display: grid;
  gap: 1px;
  min-width: 0;
}

.who b {
  font-family: var(--font-ui);
  font-size: 11.5px;
  font-weight: 500;
  color: var(--ink-2);
}

.who span {
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex: 0 0 auto;
}

/* 阅读量：只读展示，不做按钮 */
.act.views {
  cursor: default;
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 11px;
}

.act {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 4px 9px;
  border: 1px solid transparent;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: background 140ms linear, color 140ms linear, border-color 140ms linear;
}

.act:hover {
  background: var(--surface-2);
  color: var(--ink-2);
}

.act.on {
  color: #d2683f;
}

.act.on:hover {
  background: rgba(210, 104, 63, 0.1);
}

.act.want {
  border-color: var(--line);
  color: var(--ink-2);
}

.act.want.on {
  border-color: rgba(210, 104, 63, 0.45);
  background: rgba(210, 104, 63, 0.09);
  color: #c05c36;
  cursor: default;
}

.act.ghost {
  border-color: var(--line);
}

.act.danger {
  color: #c05252;
}

.act.danger:hover {
  background: rgba(192, 82, 82, 0.1);
}

.want-count {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

@media (max-width: 640px) {
  .media {
    aspect-ratio: 4 / 3;
  }
}
</style>
