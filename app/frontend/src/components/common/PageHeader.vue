<script setup lang="ts">
/**
 * 页面标题区：眉标 + 标题 + 说明 + 右侧操作区。
 * Props：title；description；eyebrow（如「S1 · JD 透镜」，青色大写小字）
 * 插槽：#actions（右侧按钮等）、#meta（说明下方的徽标、筛选摘要）
 */
withDefaults(defineProps<{ title: string; description?: string; eyebrow?: string }>(), { description: '', eyebrow: '' });
</script>

<template>
  <header class="page-header">
    <div class="min-w-0 flex-1">
      <p v-if="eyebrow" class="eyebrow mb-1">{{ eyebrow }}</p>
      <h1 class="page-header__title">{{ title }}</h1>
      <p v-if="description" class="page-header__desc">{{ description }}</p>
      <div v-if="$slots.meta" class="mt-3 flex flex-wrap items-center gap-2"><slot name="meta" /></div>
    </div>
    <div v-if="$slots.actions" class="page-header__actions"><slot name="actions" /></div>
  </header>
</template>

<style scoped>
.page-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px 24px;
  margin-bottom: var(--gutter);
}
.page-header__title {
  margin: 0;
  font-size: var(--fs-28);
  font-weight: 700;
  line-height: 36px;
  letter-spacing: 0.02em;
  color: var(--text-1);
}
.page-header__desc {
  margin: 6px 0 0;
  max-width: 760px;
  font-size: var(--fs-14);
  color: var(--text-2);
}
.page-header__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
</style>
