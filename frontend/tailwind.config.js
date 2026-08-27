/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{vue,ts}'],
  theme: {
    extend: {
      fontFamily: {
        sans: ['Inter', 'HarmonyOS Sans SC', 'Microsoft YaHei', 'system-ui', 'sans-serif'],
      },
      boxShadow: {
        aura: '0 24px 80px rgba(15, 23, 42, 0.24)',
        glow: '0 0 32px rgba(34, 211, 238, 0.18)',
      },
      backgroundImage: {
        'tech-grid':
          'linear-gradient(rgba(148, 163, 184, 0.11) 1px, transparent 1px), linear-gradient(90deg, rgba(148, 163, 184, 0.11) 1px, transparent 1px)',
      },
    },
  },
  plugins: [],
};
