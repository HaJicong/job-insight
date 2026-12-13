<script setup lang="ts">
/**
 * 舱段标题区：发光能量竖条 + 胶囊眉标 + 标题 + 说明 + 右侧操作区。
 * Props：title；description；eyebrow（如「S1 · JD 透镜」，青色大写小字）
 * 插槽：#actions（右侧按钮等）、#meta（说明下方的徽标、筛选摘要）
 */
withDefaults(defineProps<{ title: string; description?: string; eyebrow?: string }>(), { description: '', eyebrow: '' });
</script>

<template>
  <header class="page-header">
    <div class="page-header__main min-w-0 flex-1">
      <div v-if="eyebrow" class="page-header__eyebrow-row">
        <span class="page-header__pill">
          <i class="page-header__dot" aria-hidden="true" />
          <span class="eyebrow">{{ eyebrow }}</span>
        </span>
      </div>
      <h1 class="page-header__title">{{ title }}</h1>
      <p v-if="description" class="page-header__desc">{{ description }}</p>
      <div v-if="$slots.meta" class="mt-3 flex flex-wrap items-center gap-2"><slot name="meta" /></div>
    </div>
    <div v-if="$slots.actions" class="page-header__actions"><slot name="actions" /></div>
  </header>
</template>

<style scoped>
.page-header {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px 24px;
  margin-bottom: calc(var(--gutter) + 2px);
  padding: 16px 22px 18px 24px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background:
    radial-gradient(60% 120% at 0% 0%, rgba(45, 212, 230, 0.11), transparent 70%),
    radial-gradient(45% 100% at 100% 0%, rgba(124, 140, 255, 0.09), transparent 70%),
    linear-gradient(180deg, rgba(16, 26, 48, 0.65), rgba(11, 19, 37, 0.42));
  box-shadow: var(--specular-top), 0 14px 36px -18px rgba(0, 0, 0, 0.55);
  overflow: hidden;
}
.page-header::before {
  content: '';
  position: absolute;
  left: 0;
  top: 14px;
  bottom: 14px;
  width: 3px;
  border-radius: 0 4px 4px 0;
  background: var(--grad-brand);
  box-shadow: 0 0 14px var(--brand);
}
.page-header__eyebrow-row {
  margin-bottom: 6px;
}
.page-header__pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 2px 10px 2px 8px;
  border-radius: 999px;
  border: 1px solid rgba(45, 212, 230, 0.28);
  background: rgba(45, 212, 230, 0.08);
}
.page-header__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
}
.page-header__title {
  margin: 0;
  font-size: var(--fs-28);
  font-weight: 800;
  line-height: 36px;
  letter-spacing: 0.03em;
  color: var(--text-1);
  text-shadow: 0 0 24px rgba(45, 212, 230, 0.22);
}
.page-header__desc {
  margin: 6px 0 0;
  max-width: 800px;
  font-size: var(--fs-14);
  color: var(--text-2);
}
.page-header__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

/* ========== Round 4: Obsidian PageHeader Overrides ========== */
:where(html[data-theme='obsidian']) .page-header {
  padding: 4px 0 20px;
  border: none;
  border-bottom: 1px solid var(--line);
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  overflow: visible;
}
html[data-theme='obsidian'] .page-header::before,
html[data-theme='obsidian'] .page-header__dot {
  display: none;
}
html[data-theme='obsidian'] .page-header__eyebrow-row {
  margin-bottom: 6px;
}
html[data-theme='obsidian'] .page-header__pill {
  gap: 0;
  padding: 0;
  border: none;
  border-radius: 0;
  background: transparent;
}
html[data-theme='obsidian'] .page-header__pill .eyebrow {
  color: var(--text-3);
  letter-spacing: 0.16em;
}
html[data-theme='obsidian'] .page-header__title {
  font-weight: 700;
  line-height: 1.25;
  letter-spacing: -0.02em;
  text-shadow: none;
}
html[data-theme='obsidian'] .page-header__desc {
  margin-top: 8px;
  max-width: 720px;
  color: var(--text-2);
}
</style>
