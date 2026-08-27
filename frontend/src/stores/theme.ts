import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { darkTheme, lightTheme, type GlobalThemeOverrides } from 'naive-ui';
import type { ThemeMode } from '@/types';

const storageKey = 'job-insight-theme';

const darkOverrides: GlobalThemeOverrides = {
  common: {
    primaryColor: '#89b4fa',
    primaryColorHover: '#b4befe',
    primaryColorPressed: '#74c7ec',
    infoColor: '#89b4fa',
    successColor: '#a6e3a1',
    warningColor: '#fab387',
    errorColor: '#f38ba8',
    bodyColor: '#11111b',
    cardColor: 'rgba(30, 30, 46, 0.9)',
    modalColor: '#1e1e2e',
    popoverColor: '#1e1e2e',
    borderColor: 'rgba(69, 71, 90, 0.72)',
    textColorBase: '#cdd6f4',
    textColor1: '#cdd6f4',
    textColor2: '#bac2de',
    textColor3: '#7f849c',
    borderRadius: '8px',
  },
};

const lightOverrides: GlobalThemeOverrides = {
  common: {
    primaryColor: '#667cf0',
    primaryColorHover: '#55b7e8',
    primaryColorPressed: '#5667d9',
    infoColor: '#667cf0',
    successColor: '#25c87a',
    warningColor: '#f2a317',
    errorColor: '#ff4e83',
    bodyColor: '#e9eef6',
    cardColor: 'rgba(243,247,252,0.86)',
    modalColor: 'rgba(246,249,253,0.94)',
    popoverColor: 'rgba(246,249,253,0.95)',
    borderColor: 'rgba(171,184,202,0.48)',
    textColorBase: '#273246',
    textColor1: '#273246',
    textColor2: '#596579',
    textColor3: '#8994a6',
    borderRadius: '8px',
  },
};

function initialTheme(): ThemeMode {
  const saved = localStorage.getItem(storageKey);
  return saved === 'light' ? 'light' : 'dark';
}

export const useThemeStore = defineStore('theme', () => {
  const mode = ref<ThemeMode>(initialTheme());

  const naiveTheme = computed(() => (mode.value === 'dark' ? darkTheme : lightTheme));
  const themeOverrides = computed(() => (mode.value === 'dark' ? darkOverrides : lightOverrides));
  const isDark = computed(() => mode.value === 'dark');

  function applyTheme(nextMode = mode.value) {
    document.documentElement.dataset.theme = nextMode;
    document.documentElement.style.colorScheme = nextMode;
    localStorage.setItem(storageKey, nextMode);
  }

  function setTheme(nextMode: ThemeMode) {
    mode.value = nextMode;
    applyTheme(nextMode);
  }

  function toggleTheme() {
    setTheme(mode.value === 'dark' ? 'light' : 'dark');
  }

  applyTheme();

  return {
    mode,
    isDark,
    naiveTheme,
    themeOverrides,
    setTheme,
    toggleTheme,
  };
});
