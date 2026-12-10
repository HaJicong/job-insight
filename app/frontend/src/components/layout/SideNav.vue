<script setup lang="ts">
/**
 * 侧栏导航：四组入口（治理中心仅管理员可见），可折叠为图标栏；数据大屏新标签打开。
 * Props：collapsed 折叠；mobile 抽屉内使用（不显示折叠按钮）
 * 事件：toggle 切换折叠；navigate 点击入口（抽屉据此关闭）
 */
import { computed } from 'vue';
import { useRoute } from 'vue-router';
import { NTooltip } from 'naive-ui';
import { ChevronsLeft, ChevronsRight, ExternalLink } from 'lucide-vue-next';
import BrandMark from '@/components/common/BrandMark.vue';
import { navGroups } from '@/router/nav';
import { useAuthStore } from '@/stores/auth';
import { useSystemStore } from '@/stores/system';

const props = withDefaults(defineProps<{ collapsed?: boolean; mobile?: boolean }>(), { collapsed: false, mobile: false });
const emit = defineEmits<{ toggle: []; navigate: [] }>();

const route = useRoute();
const auth = useAuthStore();
const system = useSystemStore();

const groups = computed(() =>
  navGroups.filter((g) => !g.adminOnly || auth.isAdmin).map((g) => ({ ...g, items: g.items.filter((i) => !i.adminOnly || auth.isAdmin) })),
);
const isActive = (to: string) => route.path === to || route.path.startsWith(`${to}/`);
const mini = computed(() => props.collapsed && !props.mobile);
</script>

<template>
  <nav class="side" :class="{ 'is-mini': mini }" aria-label="主导航">
    <RouterLink to="/" class="side__brand" title="返回首页">
      <BrandMark :size="mini ? 34 : 32" :text="!mini" />
    </RouterLink>

    <div class="side__groups">
      <section v-for="g in groups" :key="g.title" class="side__group">
        <p v-if="!mini" class="side__group-title">{{ g.title }}</p>
        <div v-else class="side__group-sep" />
        <template v-for="item in g.items" :key="item.to">
          <n-tooltip placement="right" :disabled="!mini">
            <template #trigger>
              <a v-if="item.external" :href="item.to" target="_blank" rel="noopener" class="side__item" @click="emit('navigate')">
                <component :is="item.icon" :size="18" :stroke-width="1.8" class="side__icon" />
                <span v-if="!mini" class="side__label">{{ item.label }}</span>
                <ExternalLink v-if="!mini" :size="13" class="side__ext" />
              </a>
              <RouterLink v-else :to="item.to" class="side__item" :class="{ 'is-active': isActive(item.to) }" @click="emit('navigate')">
                <component :is="item.icon" :size="18" :stroke-width="1.8" class="side__icon" />
                <span v-if="!mini" class="side__label">{{ item.label }}</span>
              </RouterLink>
            </template>
            {{ item.label }}
          </n-tooltip>
        </template>
      </section>
    </div>

    <footer class="side__foot">
      <div v-if="!mini" class="side__status">
        <i class="side__status-dot" :class="system.llmEnabled ? 'is-on' : 'is-off'" />
        <span>{{ system.info ? (system.llmEnabled ? `大模型已接入${system.info.llmModel ? ' · ' + system.info.llmModel : ''}` : '规则抽取模式') : '正在连接服务…' }}</span>
      </div>
      <button v-if="!mobile" type="button" class="side__toggle" :aria-label="collapsed ? '展开侧栏' : '收起侧栏'" @click="emit('toggle')">
        <ChevronsRight v-if="collapsed" :size="16" />
        <template v-else><ChevronsLeft :size="16" /><span>收起</span></template>
      </button>
    </footer>
  </nav>
</template>

<style scoped>
.side {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 18px 14px 14px;
}
.side.is-mini { padding: 18px 10px 14px; align-items: center; }
.side__brand {
  display: flex;
  align-items: center;
  height: 40px;
  padding: 0 8px;
  margin-bottom: 18px;
  text-decoration: none;
}
.is-mini .side__brand { padding: 0; justify-content: center; }
.side__groups {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  width: 100%;
}
.side__group + .side__group { margin-top: 14px; }
.side__group-title {
  margin: 0 0 6px;
  padding: 0 12px;
  font-size: 11px;
  letter-spacing: 0.16em;
  color: var(--text-3);
}
.side__group-sep {
  height: 1px;
  margin: 6px 10px 10px;
  background: var(--line);
}
.side__item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  height: 40px;
  margin: 2px 0;
  padding: 0 12px;
  border-radius: var(--radius-ctl);
  color: var(--text-2);
  font-size: var(--fs-14);
  text-decoration: none;
  transition:
    background var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.is-mini .side__item { justify-content: center; width: 48px; padding: 0; }
.side__item:hover {
  color: var(--text-1);
  background: rgba(120, 160, 255, 0.07);
}
.side__item.is-active {
  color: var(--text-1);
  background: linear-gradient(90deg, rgba(45, 212, 230, 0.16), rgba(124, 140, 255, 0.06));
  box-shadow: inset 0 0 0 1px rgba(45, 212, 230, 0.18);
}
.side__item.is-active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 10px;
  bottom: 10px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--brand);
  box-shadow: 0 0 12px var(--brand);
}
.side__item.is-active .side__icon {
  color: var(--brand);
  filter: drop-shadow(0 0 6px rgba(45, 212, 230, 0.6));
}
.side__icon { flex-shrink: 0; }
.side__label { flex: 1; white-space: nowrap; }
.side__ext { color: var(--text-3); }
.side__foot {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.side__status {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 8px;
  font-size: 11px;
  color: var(--text-3);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.side__status-dot {
  flex-shrink: 0;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--text-3);
}
.side__status-dot.is-on { background: var(--ok); box-shadow: 0 0 8px var(--ok); }
.side__status-dot.is-off { background: var(--gap); }
.side__toggle {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 32px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: transparent;
  color: var(--text-3);
  font-size: var(--fs-12);
  cursor: pointer;
}
.side__toggle:hover { color: var(--text-1); border-color: var(--line-strong); }
</style>
