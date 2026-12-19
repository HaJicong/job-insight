<script setup lang="ts">
/** 404：航线偏离。 */
import { useRouter } from 'vue-router';
import { NButton } from 'naive-ui';
import { ArrowLeft, Home } from 'lucide-vue-next';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import { useAuthStore } from '@/stores/auth';

const router = useRouter();
const auth = useAuthStore();
</script>

<template>
  <div class="nf">
    <StarfieldGrid floor />
    <div class="nf__inner">
      <p class="eyebrow">Off Course · 404</p>
      <h1 class="nf__code num-cond">404</h1>
      <h2 class="nf__title">航线偏离：这个页面不在罗盘上</h2>
      <p class="nf__desc">链接可能已失效，或页面尚未开放。回到首页重新选择航向吧。</p>
      <div class="nf__actions">
        <n-button type="primary" size="large" @click="router.push(auth.isAuthenticated ? '/app/cockpit' : '/')">
          <template #icon><Home :size="16" /></template>
          {{ auth.isAuthenticated ? '回到驾驶舱' : '回到首页' }}
        </n-button>
        <n-button size="large" @click="router.back()">
          <template #icon><ArrowLeft :size="16" /></template>
          返回上一页
        </n-button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.nf {
  position: relative;
  display: grid;
  place-items: center;
  min-height: 100vh;
  padding: 24px;
  background: var(--bg-0);
  overflow: hidden;
  text-align: center;
}
.nf__inner { position: relative; }
.nf__code {
  margin: 8px 0 0;
  font-size: clamp(120px, 18vw, 220px);
  font-weight: 700;
  line-height: 1;
  color: transparent;
  -webkit-text-stroke: 1.5px rgba(45, 212, 230, 0.7);
  text-shadow: 0 0 40px rgba(45, 212, 230, 0.35);
}
.nf__title {
  margin: 12px 0 8px;
  font-size: var(--fs-28);
  color: var(--text-1);
}
.nf__desc {
  margin: 0;
  color: var(--text-2);
}
.nf__actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 12px;
  margin-top: 28px;
}

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .nf__code {
  color: var(--surface-2);
  -webkit-text-stroke: 1.5px var(--line-strong);
  text-shadow: none;
}
</style>
