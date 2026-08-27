<script setup lang="ts">
defineProps<{
  title: string;
  subtitle: string;
}>();
</script>

<template>
  <section class="glass-panel mb-6 min-w-0 rounded-lg px-4 py-5 md:px-6">
    <div class="relative z-[1] flex min-w-0 flex-col gap-4 md:flex-row md:items-center md:justify-between">
      <div class="min-w-0">
        <div class="mb-3 inline-flex items-center gap-2 rounded-full glass-chip px-3 py-1 text-xs font-medium text-emerald-100">
          <span class="h-1.5 w-1.5 rounded-full bg-emerald-200 shadow-[0_0_14px_rgba(167,243,208,0.72)]"></span>
          Job Insight Platform
        </div>
        <h1 class="break-words text-2xl font-semibold tracking-normal text-primary md:text-3xl">{{ title }}</h1>
        <p class="mt-2 max-w-3xl text-sm leading-6 text-muted">{{ subtitle }}</p>
      </div>
      <div class="flex shrink-0 flex-wrap items-center gap-2">
        <slot name="actions" />
      </div>
    </div>
  </section>
</template>
