<script setup lang="ts">
/**
 * 叙事渲染：把 StoryBlock 渲染成前台语义化版式。
 * 站点关于页与项目案例页共用，排版由这里统一决定。
 */
import { marked } from 'marked';
import type { StoryBlock } from '../api/types';
import PortalImage from './PortalImage.vue';
import { isVideoRef, mediaSrc } from '../utils/media';

withDefaults(defineProps<{ blocks?: StoryBlock[] | null }>(), { blocks: () => [] });

function html(text: string | null | undefined): string {
  if (!text || !text.trim()) {
    return '';
  }
  return marked.parse(text, { async: false }) as string;
}

function toneClass(block: StoryBlock): string {
  return block.tone ? `tone-${block.tone}` : '';
}

function ratioOf(block: StoryBlock): string | null {
  return block.layout === 'full' ? null : '16:9';
}
</script>

<template>
  <div v-if="blocks && blocks.length" class="story">
    <template v-for="(block, index) in blocks" :key="block.id || index">
      <div v-if="block.type === 'divider'" class="story-divider" :class="toneClass(block)" role="separator"></div>

      <section
        v-else-if="block.type === 'text'"
        class="story-block story-text"
        :class="toneClass(block)"
      >
        <div class="story-prose" v-html="html(block.text)"></div>
      </section>

      <figure
        v-else-if="block.type === 'image'"
        class="story-block story-image"
        :class="[toneClass(block), block.layout === 'full' ? 'is-full' : '']"
      >
        <PortalImage :media="block.media" :ratio="ratioOf(block)" sizes="(max-width: 860px) 100vw, 860px" />
        <figcaption v-if="block.text || block.media?.caption || block.media?.credit">
          <span v-if="block.text" v-html="html(block.text)"></span>
          <span v-else-if="block.media?.caption">{{ block.media.caption }}</span>
          <em v-if="block.media?.credit">{{ block.media.credit }}</em>
        </figcaption>
      </figure>

      <section
        v-else-if="block.type === 'imageText'"
        class="story-block story-split"
        :class="[toneClass(block), block.layout === 'right' ? 'media-right' : 'media-left']"
      >
        <div class="story-split-media">
          <PortalImage :media="block.media" ratio="4:3" sizes="(max-width: 860px) 100vw, 420px" />
        </div>
        <div class="story-split-body">
          <h3 v-if="block.title">{{ block.title }}</h3>
          <div class="story-prose" v-html="html(block.text)"></div>
        </div>
      </section>

      <section
        v-else-if="block.type === 'gallery'"
        class="story-block story-gallery"
        :class="[toneClass(block), block.layout === 'carousel' ? 'is-carousel' : '']"
      >
        <h3 v-if="block.title">{{ block.title }}</h3>
        <div class="story-gallery-grid">
          <figure v-for="(item, itemIndex) in block.items" :key="itemIndex">
            <PortalImage :media="item" ratio="4:3" :sizes="block.layout === 'carousel' ? '320px' : '(max-width: 860px) 50vw, 288px'" />
            <figcaption v-if="item?.caption">{{ item.caption }}</figcaption>
          </figure>
        </div>
        <div v-if="block.text" class="story-prose story-gallery-note" v-html="html(block.text)"></div>
      </section>

      <figure v-else-if="block.type === 'video'" class="story-block story-video" :class="toneClass(block)">
        <video
          v-if="isVideoRef(block.media)"
          :src="mediaSrc(block.media)"
          controls
          playsinline
          preload="metadata"
        ></video>
        <PortalImage v-else :media="block.media" ratio="16:9" />
        <figcaption v-if="block.media?.caption">{{ block.media.caption }}</figcaption>
      </figure>

      <blockquote v-else-if="block.type === 'quote'" class="story-block story-quote" :class="toneClass(block)">
        <p v-html="html(block.text)"></p>
        <cite v-if="block.source">— {{ block.source }}</cite>
      </blockquote>

      <section v-else-if="block.type === 'stats'" class="story-block story-stats" :class="toneClass(block)">
        <h3 v-if="block.title">{{ block.title }}</h3>
        <dl>
          <div v-for="(stat, statIndex) in block.stats" :key="statIndex">
            <dt>{{ stat.value }}</dt>
            <dd>{{ stat.label }}</dd>
          </div>
        </dl>
      </section>

      <section v-else-if="block.type === 'cta'" class="story-block story-cta" :class="toneClass(block)">
        <h3>{{ block.title }}</h3>
        <div v-if="block.text" class="story-prose" v-html="html(block.text)"></div>
        <a v-if="block.url" class="story-cta-link" :href="block.url" target="_blank" rel="noreferrer noopener">
          前往 →
        </a>
      </section>
    </template>
  </div>
</template>

<style scoped>
.story {
  display: flex;
  flex-direction: column;
  gap: 44px;
}

.story-block {
  margin: 0;
}

.story-block.tone-muted {
  opacity: 0.78;
}

.story-block.tone-accent {
  padding: 28px;
  border: 1px solid color-mix(in srgb, var(--accent) 34%, var(--line));
  border-radius: var(--radius-lg);
  background: color-mix(in srgb, var(--accent) 7%, var(--bg-elevated));
}

.story-prose {
  color: var(--ink-2);
  font-size: 15px;
  line-height: 1.85;
}

.story-prose :deep(p) {
  margin: 0 0 14px;
}

.story-prose :deep(p:last-child) {
  margin-bottom: 0;
}

.story-prose :deep(h3),
.story-prose :deep(h4) {
  margin: 26px 0 12px;
  color: var(--ink);
}

.story-prose :deep(ul),
.story-prose :deep(ol) {
  padding-left: 20px;
}

.story-prose :deep(li) {
  margin: 6px 0;
}

.story-prose :deep(code) {
  padding: 2px 6px;
  border-radius: 5px;
  background: var(--surface-2);
  font-family: var(--font-mono);
  font-size: 0.92em;
}

.story-prose :deep(blockquote) {
  margin: 18px 0;
  padding-left: 16px;
  border-left: 2px solid var(--accent);
  color: var(--ink-3);
}

.story-image figcaption {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: space-between;
  margin-top: 10px;
  color: var(--ink-3);
  font-size: 12px;
}

.story-image figcaption em {
  font-style: normal;
  opacity: 0.8;
}

.story-image.is-full {
  width: 100vw;
  margin-left: calc(50% - 50vw);
}

.story-image.is-full figcaption {
  padding: 0 var(--page-gutter, 24px);
}

.story-split {
  display: grid;
  grid-template-columns: minmax(0, 0.9fr) minmax(0, 1.1fr);
  gap: 32px;
  align-items: center;
}

.story-split.media-right .story-split-media {
  order: 2;
}

.story-split-body h3,
.story-gallery h3,
.story-cta h3,
.story-stats h3 {
  margin: 0 0 12px;
  font-size: 20px;
  color: var(--ink);
}

.story-gallery-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.story-gallery.is-carousel .story-gallery-grid {
  display: flex;
  overflow-x: auto;
  gap: 14px;
  scroll-snap-type: x mandatory;
  padding-bottom: 8px;
}

.story-gallery.is-carousel figure {
  flex: 0 0 300px;
  scroll-snap-align: start;
}

.story-gallery figure {
  margin: 0;
}

.story-gallery figcaption {
  margin-top: 6px;
  color: var(--ink-3);
  font-size: 12px;
}

.story-gallery-note {
  margin-top: 16px;
  color: var(--ink-3);
  font-size: 13px;
}

.story-video video {
  width: 100%;
  border-radius: var(--radius-md);
  background: #000;
}

.story-video figcaption {
  margin-top: 8px;
  color: var(--ink-3);
  font-size: 12px;
}

.story-quote {
  padding: 24px 28px;
  border-left: 3px solid var(--accent);
  background: var(--surface-2);
  border-radius: 0 var(--radius-md) var(--radius-md) 0;
}

.story-quote p {
  margin: 0;
  color: var(--ink);
  font-size: 19px;
  line-height: 1.7;
}

.story-quote cite {
  display: block;
  margin-top: 12px;
  color: var(--ink-3);
  font-style: normal;
  font-size: 12px;
}

.story-stats dl {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 18px;
  margin: 0;
}

.story-stats dl > div {
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--bg-elevated);
}

.story-stats dt {
  color: var(--ink);
  font-family: var(--font-mono);
  font-size: 26px;
}

.story-stats dd {
  margin: 6px 0 0;
  color: var(--ink-3);
  font-size: 12px;
}

.story-cta-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  padding: 9px 16px;
  border-radius: var(--radius-full);
  background: var(--accent);
  color: var(--accent-ink, #0b0c10);
  font-size: 13px;
}

.story-divider {
  height: 1px;
  background: var(--line);
}

@media (max-width: 760px) {
  .story-split {
    grid-template-columns: 1fr;
  }

  .story-split.media-right .story-split-media {
    order: 0;
  }

  .story-gallery-grid {
    grid-template-columns: 1fr;
  }
}
</style>
