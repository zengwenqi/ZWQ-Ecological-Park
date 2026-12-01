<script setup lang="ts">
/**
 * 声明式表单容器：把 SectionDef 渲染成分组卡片。
 * 新增后台可编辑内容时，只需要扩展 schema，不用改这里。
 */
import { computed } from 'vue';
import SchemaNode from './SchemaNode.vue';
import {
  getAtPath,
  type Dict,
  type FieldDef,
  type SectionDef
} from './schema';

const props = defineProps<{
  model: Dict;
  sections: SectionDef[];
}>();

const pillSections = computed(() => props.sections);

function scopeOf(section: SectionDef): Dict | null {
  const scope = section.path ? getAtPath(props.model, section.path) : props.model;
  return scope && typeof scope === 'object' ? (scope as Dict) : null;
}

function arrayField(section: SectionDef): FieldDef {
  return {
    key: section.arrayKey ?? '',
    label: section.title,
    kind: 'repeater',
    span: 'full',
    fields: section.itemFields,
    factory: section.itemFactory,
    titleKey: section.itemTitleKey,
    maxItems: section.maxItems,
    addLabel: section.addLabel
  };
}

function scrollTo(key: string): void {
  document.getElementById(`schema-sec-${key}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
}
</script>

<template>
  <div class="schema-form">
    <nav v-if="pillSections.length > 2" class="schema-pills" aria-label="内容章节">
      <button
        v-for="(section, index) in pillSections"
        :key="section.key"
        type="button"
        class="schema-pill"
        @click="scrollTo(section.key)"
      >
        <span class="mono">{{ String(index + 1).padStart(2, '0') }}</span>
        {{ section.title }}
      </button>
    </nav>

    <section
      v-for="section in sections"
      :id="`schema-sec-${section.key}`"
      :key="section.key"
      class="admin-panel schema-section"
    >
      <header class="admin-panel-head">
        <div>
          <h2>{{ section.title }}</h2>
          <p v-if="section.desc">{{ section.desc }}</p>
        </div>
      </header>

      <template v-if="section.fields">
        <div v-if="scopeOf(section)" class="schema-grid">
          <SchemaNode
            v-for="field in section.fields"
            :key="field.key"
            :field="field"
            :model="scopeOf(section) as Dict"
            :base-path="section.path ?? []"
          />
        </div>
        <p v-else class="admin-hint">这一节还没有数据，保存一次后即可编辑。</p>
      </template>

      <SchemaNode
        v-if="section.arrayKey"
        :field="arrayField(section)"
        :model="model"
        :base-path="section.path ?? []"
      />
    </section>
  </div>
</template>

<style scoped>
.schema-form {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.schema-pills {
  position: sticky;
  top: 76px;
  z-index: 10;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 8px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--panel);
  box-shadow: var(--shadow-sm);
  backdrop-filter: blur(12px);
}

.schema-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 5px 12px;
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 12px;
  transition: background 200ms var(--ease-pop), color 160ms ease, transform 300ms var(--ease-pop);
}

.schema-pill .mono {
  color: var(--ink-3);
  font-size: 9px;
}

.schema-pill:hover {
  background: var(--hover);
  color: var(--ink);
  transform: translateY(-1px);
}

.schema-section {
  scroll-margin-top: 132px;
}

.schema-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

@media (max-width: 760px) {
  .schema-pills {
    position: static;
  }

  .schema-grid {
    grid-template-columns: 1fr;
  }
}
</style>
