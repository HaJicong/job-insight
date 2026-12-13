import { ref } from 'vue';

export const commandPaletteOpen = ref(false);

export function openCommandPalette() {
  commandPaletteOpen.value = true;
}

export function toggleCommandPalette() {
  commandPaletteOpen.value = !commandPaletteOpen.value;
}
