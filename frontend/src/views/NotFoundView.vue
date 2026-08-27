<script setup lang="ts">
import { useRouter } from 'vue-router';

const router = useRouter();
</script>

<template>
  <main class="grid min-h-screen place-items-center bg-[var(--app-bg)] px-6">
    <section class="glass-panel max-w-md rounded-lg p-8 text-center">
      <p class="text-6xl font-semibold text-emerald-100">404</p>
      <h1 class="mt-4 text-xl font-semibold text-primary">页面不存在</h1>
      <p class="mt-2 text-sm text-muted">当前访问的路径没有匹配到系统页面。</p>
      <n-button class="mt-6" type="primary" @click="router.push('/dashboard')">回到工作台</n-button>
    </section>
  </main>
</template>
