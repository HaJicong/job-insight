<script setup lang="ts">
/**
 * 领航侧栏导航：四组入口（带 S1-S7 服务编号角标 + 3D 数据大屏专属高亮启动卡），可折叠为图标栏。
 * Props：collapsed 折叠；mobile 抽屉内使用（不显示折叠按钮）
 * 事件：toggle 切换折叠；navigate 点击入口（抽屉据此关闭）
 */
import { computed } from 'vue';
import { useRoute } from 'vue-router';
import { NTooltip } from 'naive-ui';
import { ChevronsLeft, ChevronsRight, Cpu, ExternalLink } from 'lucide-vue-next';
import BrandMark from '@/components/common/BrandMark.vue';
import { prefetchRoute } from '@/router';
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

const engineText = computed(() => {
  if (!system.info) return '正在连接数仓服务…';
  if (system.llmEnabled) return `LLM 在线${system.info.llmModel ? ' · ' + system.info.llmModel : ''}`;
  return '词典+别名双擎极速模式';
});
</script>

<template>
  <nav class="side" :class="{ 'is-mini': mini }" aria-label="主导航">
    <RouterLink
      to="/"
      class="side__brand"
      title="返回门面首页"
      @pointerenter="prefetchRoute('/')"
      @focus="prefetchRoute('/')"
    >
      <BrandMark :size="mini ? 34 : 32" :text="!mini" />
    </RouterLink>

    <div class="side__groups">
      <section v-for="g in groups" :key="g.title" class="side__group">
        <p v-if="!mini" class="side__group-title">{{ g.title }}</p>
        <div v-else class="side__group-sep" />
        <template v-for="item in g.items" :key="item.to">
          <template v-if="mini">
            <n-tooltip placement="right">
              <template #trigger>
                <a
                  v-if="item.external"
                  :href="item.to"
                  target="_blank"
                  rel="noopener"
                  class="side__item"
                  :class="{ 'is-highlight': item.highlight }"
                  @pointerenter="prefetchRoute(item.to)"
                  @focus="prefetchRoute(item.to)"
                  @click="emit('navigate')"
                >
                  <component :is="item.icon" :size="18" :stroke-width="1.8" class="side__icon" />
                </a>
                <RouterLink
                  v-else
                  :to="item.to"
                  class="side__item"
                  :class="{ 'is-active': isActive(item.to) }"
                  @pointerenter="prefetchRoute(item.to)"
                  @focus="prefetchRoute(item.to)"
                  @click="emit('navigate')"
                >
                  <component :is="item.icon" :size="18" :stroke-width="1.8" class="side__icon" />
                </RouterLink>
              </template>
              {{ item.label }}
            </n-tooltip>
          </template>
          <a
            v-else-if="item.external"
            :href="item.to"
            target="_blank"
            rel="noopener"
            class="side__item"
            :class="{ 'is-highlight': item.highlight }"
            @pointerenter="prefetchRoute(item.to)"
            @focus="prefetchRoute(item.to)"
            @click="emit('navigate')"
          >
            <component :is="item.icon" :size="18" :stroke-width="1.8" class="side__icon" />
            <span class="side__label">{{ item.label }}</span>
            <span v-if="item.badge" class="side__badge is-live num-cond">{{ item.badge }}</span>
            <ExternalLink :size="12" class="side__ext" />
          </a>
          <RouterLink
            v-else
            :to="item.to"
            class="side__item"
            :class="{ 'is-active': isActive(item.to) }"
            @pointerenter="prefetchRoute(item.to)"
            @focus="prefetchRoute(item.to)"
            @click="emit('navigate')"
          >
            <component :is="item.icon" :size="18" :stroke-width="1.8" class="side__icon" />
            <span class="side__label">{{ item.label }}</span>
            <span v-if="item.badge" class="side__badge num-cond">{{ item.badge }}</span>
          </RouterLink>
        </template>
      </section>
    </div>

    <footer class="side__foot">
      <div v-if="!mini" class="side__status" :title="engineText">
        <i class="side__status-dot" :class="system.llmEnabled ? 'is-on' : 'is-dual'" />
        <Cpu :size="12" class="side__status-icon" />
        <span>{{ engineText }}</span>
      </div>
      <button v-if="!mobile" type="button" class="side__toggle" :aria-label="collapsed ? '展开侧栏' : '收起侧栏'" @click="emit('toggle')">
        <ChevronsRight v-if="collapsed" :size="16" />
        <template v-else><ChevronsLeft :size="16" /><span>收起导航</span></template>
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
  height: 42px;
  padding: 0 8px;
  margin-bottom: 16px;
  text-decoration: none;
}
.is-mini .side__brand { padding: 0; justify-content: center; }
.side__groups {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  width: 100%;
}
.side__group + .side__group { margin-top: 15px; }
.side__group-title {
  margin: 0 0 6px;
  padding: 0 12px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.15em;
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
  gap: 11px;
  height: 40px;
  margin: 3px 0;
  padding: 0 11px;
  border-radius: var(--radius-ctl);
  border: 1px solid transparent;
  color: var(--text-2);
  font-size: var(--fs-14);
  text-decoration: none;
  transition:
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.is-mini .side__item { justify-content: center; width: 48px; padding: 0; }
.side__item:hover {
  color: var(--text-1);
  background: rgba(130, 175, 255, 0.09);
}
.side__item.is-active {
  color: var(--text-1);
  font-weight: 600;
  background: linear-gradient(90deg, rgba(45, 212, 230, 0.2), rgba(124, 140, 255, 0.08));
  border-color: rgba(45, 212, 230, 0.28);
  box-shadow: 0 8px 20px -12px rgba(45, 212, 230, 0.45);
}
.side__item.is-active::before {
  content: '';
  position: absolute;
  left: -1px;
  top: 9px;
  bottom: 9px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--brand);
  box-shadow: 0 0 12px var(--brand);
}
.side__item.is-active .side__icon {
  color: var(--brand);
  filter: drop-shadow(0 0 6px rgba(45, 212, 230, 0.65));
}

/* 3D 数据大屏专属高亮启动入口 */
.side__item.is-highlight {
  margin-top: 6px;
  color: var(--text-1);
  border-color: rgba(45, 212, 230, 0.35);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.12), rgba(124, 140, 255, 0.14));
  box-shadow: var(--specular-top);
}
.side__item.is-highlight .side__icon {
  color: var(--brand);
}
.side__item.is-highlight:hover {
  border-color: var(--brand);
  box-shadow: 0 0 20px -4px rgba(45, 212, 230, 0.45);
}

.side__icon { flex-shrink: 0; }
.side__label { flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.side__badge {
  padding: 1px 6px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: rgba(6, 10, 20, 0.45);
  color: var(--text-3);
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 0.08em;
}
.side__item.is-active .side__badge {
  color: var(--brand);
  border-color: rgba(45, 212, 230, 0.4);
  background: rgba(45, 212, 230, 0.12);
}
.side__badge.is-live {
  color: var(--brand);
  border-color: rgba(45, 212, 230, 0.45);
  background: rgba(45, 212, 230, 0.16);
}
.side__ext { color: var(--brand); opacity: 0.8; }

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
  gap: 6px;
  padding: 6px 10px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: rgba(6, 10, 20, 0.5);
  font-size: 11px;
  color: var(--text-2);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.side__status-icon {
  flex-shrink: 0;
  color: var(--brand-2);
}
.side__status-dot {
  flex-shrink: 0;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--text-3);
}
.side__status-dot.is-on { background: var(--ok); box-shadow: 0 0 8px var(--ok); }
.side__status-dot.is-dual { background: var(--brand); box-shadow: 0 0 8px var(--brand); }
.side__toggle {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 32px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: rgba(16, 26, 48, 0.45);
  color: var(--text-3);
  font-size: var(--fs-12);
  cursor: pointer;
  transition: all var(--dur-1) var(--ease);
}
.side__toggle:hover { color: var(--text-1); border-color: var(--line-strong); }

/* ========== Round 4: Obsidian SideNav Overrides ========== */
html[data-theme='obsidian'] .side {
  padding: 0;
}
html[data-theme='obsidian'] .side.is-mini {
  padding: 0;
}
html[data-theme='obsidian'] .side__brand {
  width: 100%;
  height: var(--topbar-h);
  flex-shrink: 0;
  margin-bottom: 0;
  padding: 0 20px;
  border-bottom: 1px solid var(--line);
}
html[data-theme='obsidian'] .side.is-mini .side__brand {
  padding: 0;
  justify-content: center;
}
html[data-theme='obsidian'] .side__brand :deep(.brand__icon) {
  filter: none;
}
html[data-theme='obsidian'] .side__groups {
  padding: 14px 12px 8px;
}
html[data-theme='obsidian'] .side.is-mini .side__groups {
  padding: 14px 10px 8px;
}
html[data-theme='obsidian'] .side__group + .side__group {
  margin-top: 18px;
}
html[data-theme='obsidian'] .side__group-title {
  padding: 0 10px;
  font-weight: 500;
  letter-spacing: 0.08em;
  opacity: 0.85;
}
html[data-theme='obsidian'] .side__item {
  height: 36px;
  margin: 2px 0;
  padding: 0 10px;
  border-radius: var(--radius-sm);
}
html[data-theme='obsidian'] .is-mini .side__item {
  margin: 2px auto;
  padding: 0;
}
html[data-theme='obsidian'] .side__item:hover {
  background: rgba(255, 255, 255, 0.045);
}
html[data-theme='obsidian'] .side__item.is-active {
  background: var(--surface-2);
  border-color: rgba(255, 255, 255, 0.08);
  box-shadow: var(--specular-top);
}
html[data-theme='obsidian'] .side__item.is-active::before {
  left: 0;
  top: 8px;
  bottom: 8px;
  width: 2px;
  border-radius: 999px;
  background: var(--brand);
  box-shadow: none;
}
html[data-theme='obsidian'] .side__item.is-active .side__icon {
  color: var(--brand);
  filter: none;
}
html[data-theme='obsidian'] .side__item.is-highlight {
  margin-top: 4px;
  border-color: var(--line);
  background: var(--surface-1);
  box-shadow: none;
}
html[data-theme='obsidian'] .side__item.is-highlight:hover {
  border-color: rgba(45, 212, 230, 0.45);
  background: var(--surface-2);
  box-shadow: none;
}
html[data-theme='obsidian'] .side__badge {
  padding: 0;
  border: none;
  border-radius: 0;
  background: transparent;
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 10.5px;
  font-weight: 500;
  letter-spacing: 0.04em;
  opacity: 0.78;
}
html[data-theme='obsidian'] .side__item.is-active .side__badge {
  border: none;
  background: transparent;
  color: var(--brand);
  opacity: 1;
}
html[data-theme='obsidian'] .side__badge.is-live {
  border: none;
  background: transparent;
  color: var(--brand);
  font-weight: 600;
  opacity: 0.95;
}
html[data-theme='obsidian'] .side__foot {
  padding: 12px 12px 14px;
}
html[data-theme='obsidian'] .side.is-mini .side__foot {
  padding: 12px 10px 14px;
}
html[data-theme='obsidian'] .side__status {
  padding: 6px 8px;
  border: none;
  background: transparent;
  color: var(--text-3);
}
html[data-theme='obsidian'] .side__status-icon {
  color: var(--text-3);
}
html[data-theme='obsidian'] .side__status-dot.is-on,
html[data-theme='obsidian'] .side__status-dot.is-dual {
  box-shadow: none;
}
html[data-theme='obsidian'] .side__toggle {
  border-radius: var(--radius-sm);
  background: transparent;
}
html[data-theme='obsidian'] .side__toggle:hover {
  background: var(--surface-2);
}
</style>
