<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ArrowRight, MousePointer2, Palette, Power, RefreshCw, Sparkles } from 'lucide-vue-next';
import FluidCursor from '@/components/effects/FluidCursor.vue';
import GalaxyBackground from '@/components/effects/GalaxyBackground.vue';
import GlitchText from '@/components/effects/GlitchText.vue';
import IconCloud from '@/components/effects/IconCloud.vue';
import LetterPullup from '@/components/effects/LetterPullup.vue';
import LightfallBackground from '@/components/effects/LightfallBackground.vue';
import Text3D from '@/components/effects/Text3D.vue';
import { useAuthStore } from '@/stores/auth';

const router = useRouter();
const authStore = useAuthStore();
const BACKGROUND_STORAGE_KEY = 'job-insight-landing-background';
const CURSOR_STORAGE_KEY = 'job-insight-landing-cursor-enabled';

type LandingBackgroundMode = 'galaxy' | 'lightfall';

const target = computed(() => (authStore.isAuthenticated ? '/dashboard' : '/login'));
const backgroundMode = ref<LandingBackgroundMode>('galaxy');
const cursorEnabled = ref(true);
const nextBackgroundName = computed(() => (backgroundMode.value === 'galaxy' ? '光瀑' : '银河'));
const cursorToggleLabel = computed(() => (cursorEnabled.value ? '光效开' : '光效关'));

onMounted(() => {
  const savedMode = window.localStorage.getItem(BACKGROUND_STORAGE_KEY);
  if (savedMode === 'galaxy' || savedMode === 'lightfall') {
    backgroundMode.value = savedMode;
  }

  const savedCursorEnabled = window.localStorage.getItem(CURSOR_STORAGE_KEY);
  if (savedCursorEnabled === 'true' || savedCursorEnabled === 'false') {
    cursorEnabled.value = savedCursorEnabled === 'true';
  }
});

watch(backgroundMode, (mode) => {
  window.localStorage.setItem(BACKGROUND_STORAGE_KEY, mode);
});

watch(cursorEnabled, (enabled) => {
  window.localStorage.setItem(CURSOR_STORAGE_KEY, String(enabled));
});

async function start() {
  await router.push(target.value);
}

function toggleBackground() {
  backgroundMode.value = backgroundMode.value === 'galaxy' ? 'lightfall' : 'galaxy';
}

function toggleCursorEffect() {
  cursorEnabled.value = !cursorEnabled.value;
}
</script>

<template>
  <main class="landing-stage">
    <div class="landing-stage__background" aria-hidden="true">
      <Transition name="landing-bg-fade" mode="out-in">
        <GalaxyBackground
          v-if="backgroundMode === 'galaxy'"
          key="galaxy"
          class="landing-background-layer"
        />
        <LightfallBackground v-else key="lightfall" class-name="landing-background-layer" />
      </Transition>
    </div>
    <div
      :class="['landing-fluid-cursor-shell', { 'is-off': !cursorEnabled }]"
      :style="{ opacity: cursorEnabled ? 0.46 : 0, visibility: cursorEnabled ? 'visible' : 'hidden' }"
      aria-hidden="true"
    >
      <FluidCursor
        class="landing-fluid-cursor"
        :dye-resolution="1024"
        :splat-radius="0.24"
        :splat-force="7600"
        :color-update-speed="14"
        :density-dissipation="3.1"
        :velocity-dissipation="1.85"
      />
    </div>

    <div class="landing-control-panel" aria-label="首页特效控制">
      <button
        class="landing-control-button landing-background-toggle"
        type="button"
        :aria-label="`切换首页背景为${nextBackgroundName}`"
        :title="`切换为${nextBackgroundName}背景`"
        @click="toggleBackground"
      >
        <Palette class="landing-control-button__icon" :size="17" />
        <span class="landing-control-button__text">{{ nextBackgroundName }}</span>
        <RefreshCw class="landing-control-button__refresh" :size="15" />
      </button>

      <button
        :class="['landing-control-button', 'landing-cursor-toggle', { 'is-off': !cursorEnabled }]"
        type="button"
        :aria-pressed="cursorEnabled"
        :aria-label="cursorEnabled ? '关闭鼠标彩色光效' : '开启鼠标彩色光效'"
        :title="cursorEnabled ? '关闭鼠标彩色光效' : '开启鼠标彩色光效'"
        @click="toggleCursorEffect"
      >
        <MousePointer2 class="landing-control-button__icon" :size="17" />
        <span class="landing-control-button__text">{{ cursorToggleLabel }}</span>
        <Power class="landing-control-button__power" :size="15" />
      </button>
    </div>

    <section class="landing-stage__content">
      <div v-motion :initial="{ opacity: 0, y: 24 }" :enter="{ opacity: 1, y: 0 }" class="landing-copy">
        <div class="landing-pill">
          <Sparkles :size="16" />
          <span class="landing-pill__text">AI 岗位需求、技能画像与薪资趋势</span>
        </div>
        <Text3D
          as="h1"
          class="landing-title-3d"
          text-color="#f8fbff"
          stroke-color="#07111f"
          shadow-color="#bfdbfe"
          :stroke-size="1.5"
          :shadow1-size="1.5"
          :shadow2-size="4"
          :animate="true"
          :animation-duration="3200"
        >
          智岗洞察数据分析平台
        </Text3D>
        <p
          class="landing-description-pullup"
          aria-label="汇聚招聘岗位、城市薪资、技能组合与大数据链路运行结果，形成可演示、可追踪、可解释的就业决策分析工作台。"
        >
          <LetterPullup
            as="span"
            class="landing-description-pullup__line"
            words="汇聚招聘岗位、城市薪资、技能组合与大数据链路运行结果，"
            :delay="0.012"
          />
          <LetterPullup
            as="span"
            class="landing-description-pullup__line"
            words="形成可演示、可追踪、可解释的就业决策分析工作台。"
            :delay="0.012"
          />
        </p>
        <button class="landing-start" type="button" aria-label="进入智岗洞察数据分析平台" @click="start">
          <span class="landing-start__label-wrap">
            <GlitchText class="landing-start__glitch" text="开始" :speed="0.34" :enable-on-hover="true" />
          </span>
          <ArrowRight class="landing-start__icon" :size="19" />
        </button>
      </div>

      <div v-motion :initial="{ opacity: 0, scale: 0.94 }" :enter="{ opacity: 1, scale: 1 }" class="landing-cloud">
        <IconCloud />
      </div>
    </section>
  </main>
</template>
