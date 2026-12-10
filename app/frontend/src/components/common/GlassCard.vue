<script setup lang="ts">
/**
 * 玻璃卡片 + 渐变描边，业务页的基本容器。
 * Props：
 * - title / subtitle 标题与副标题（也可用 #title 插槽）
 * - tone     描边色调：default | brand | violet | gap | ok | risk
 * - padding  none | sm | md | lg（默认 md = 20px 24px）
 * - glow     外发光（只给关键卡片用）
 * - hoverable 悬停上浮
 * - as       根标签，默认 section
 * 插槽：#title、#extra（右上角）、默认、#footer
 */
import { computed, useSlots } from 'vue';

const props = withDefaults(
  defineProps<{
    title?: string;
    subtitle?: string;
    tone?: 'default' | 'brand' | 'violet' | 'gap' | 'ok' | 'risk';
    padding?: 'none' | 'sm' | 'md' | 'lg';
    glow?: boolean;
    hoverable?: boolean;
    as?: string;
  }>(),
  { title: '', subtitle: '', tone: 'default', padding: 'md', glow: false, hoverable: false, as: 'section' },
);

const slots = useSlots();
const hasHeader = computed(() => Boolean(props.title || props.subtitle || slots.title || slots.extra));
</script>

<template>
  <component :is="as" class="glass-card grad-border" :data-tone="tone" :data-pad="padding" :class="{ 'is-glow': glow, 'is-hoverable': hoverable }">
    <header v-if="hasHeader" class="glass-card__head">
      <div class="min-w-0">
        <slot name="title">
          <h3 v-if="title" class="glass-card__title">{{ title }}</h3>
        </slot>
        <p v-if="subtitle" class="glass-card__subtitle">{{ subtitle }}</p>
      </div>
      <div v-if="$slots.extra" class="glass-card__extra"><slot name="extra" /></div>
    </header>
    <div class="glass-card__body"><slot /></div>
    <footer v-if="$slots.footer" class="glass-card__foot"><slot name="footer" /></footer>
  </component>
</template>

<style scoped>
.glass-card {
  --pad: 20px 24px;
  --grad-border: linear-gradient(135deg, rgba(120, 160, 255, 0.32), rgba(120, 160, 255, 0.08) 40%, rgba(120, 160, 255, 0.22));
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  border-radius: var(--radius-card);
  background: var(--surface);
  box-shadow: var(--shadow-card);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  transition:
    transform var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.glass-card[data-tone='brand'] { --grad-border: linear-gradient(135deg, rgba(45, 212, 230, 0.6), rgba(124, 140, 255, 0.12) 45%, rgba(124, 140, 255, 0.5)); }
.glass-card[data-tone='violet'] { --grad-border: linear-gradient(135deg, rgba(124, 140, 255, 0.6), rgba(192, 132, 252, 0.12) 45%, rgba(192, 132, 252, 0.4)); }
.glass-card[data-tone='gap'] { --grad-border: linear-gradient(135deg, rgba(255, 181, 71, 0.7), rgba(255, 181, 71, 0.12) 45%, rgba(255, 181, 71, 0.45)); }
.glass-card[data-tone='ok'] { --grad-border: linear-gradient(135deg, rgba(61, 220, 151, 0.6), rgba(61, 220, 151, 0.1) 45%, rgba(61, 220, 151, 0.4)); }
.glass-card[data-tone='risk'] { --grad-border: linear-gradient(135deg, rgba(255, 93, 115, 0.65), rgba(255, 93, 115, 0.1) 45%, rgba(255, 93, 115, 0.4)); }
.glass-card[data-pad='none'] { --pad: 0; }
.glass-card[data-pad='sm'] { --pad: 14px 16px; }
.glass-card[data-pad='lg'] { --pad: 28px 32px; }
.glass-card.is-glow {
  box-shadow: var(--shadow-card), 0 0 40px -8px rgba(45, 212, 230, 0.35);
}
.glass-card.is-hoverable:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-pop);
}
.glass-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: var(--pad);
  padding-bottom: 0;
}
.glass-card[data-pad='none'] .glass-card__head { padding: 16px 20px 0; }
.glass-card__title {
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 600;
  line-height: 24px;
  color: var(--text-1);
}
.glass-card__subtitle {
  margin: 2px 0 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.glass-card__extra {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 8px;
}
.glass-card__body {
  flex: 1;
  min-height: 0;
  padding: var(--pad);
}
.glass-card__head + .glass-card__body { padding-top: 14px; }
.glass-card__foot {
  padding: 12px 24px;
  border-top: 1px solid var(--line);
}
</style>
