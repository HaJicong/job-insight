/**
 * Tailwind 只引用 src/styles/tokens.css 的 CSS 变量，不写死任何色值。
 * 透明度修饰（如 bg-brand/20）用 color-mix 实现，令牌仍只有一份十六进制值。
 */
const token = (name) => `color-mix(in srgb, var(${name}) calc(<alpha-value> * 100%), transparent)`;

/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{vue,ts}'],
  theme: {
    extend: {
      colors: {
        bg: { 0: token('--bg-0'), 1: token('--bg-1'), 2: token('--bg-2') },
        ink: { 1: token('--text-1'), 2: token('--text-2'), 3: token('--text-3') },
        brand: { DEFAULT: token('--brand'), 2: token('--brand-2') },
        gap: token('--gap'),
        ok: token('--ok'),
        risk: token('--risk'),
        line: { DEFAULT: 'var(--line)', strong: 'var(--line-strong)' },
        surface: { DEFAULT: 'var(--surface)', strong: 'var(--surface-strong)', hover: 'var(--surface-hover)', sunken: 'var(--surface-sunken)' },
      },
      fontFamily: {
        sans: 'var(--font-sans)',
        num: 'var(--font-num)',
        cond: 'var(--font-num-cond)',
        mono: 'var(--font-mono)',
      },
      fontSize: {
        12: ['var(--fs-12)', { lineHeight: '18px' }],
        14: ['var(--fs-14)', { lineHeight: '22px' }],
        16: ['var(--fs-16)', { lineHeight: '24px' }],
        20: ['var(--fs-20)', { lineHeight: '28px' }],
        28: ['var(--fs-28)', { lineHeight: '36px' }],
        40: ['var(--fs-40)', { lineHeight: '48px' }],
        56: ['var(--fs-56)', { lineHeight: '60px' }],
      },
      borderRadius: {
        card: 'var(--radius-card)',
        ctl: 'var(--radius-ctl)',
        sm: 'var(--radius-sm)',
      },
      boxShadow: {
        card: 'var(--shadow-card)',
        pop: 'var(--shadow-pop)',
        glow: 'var(--glow-brand)',
        'glow-strong': 'var(--glow-brand-strong)',
        'glow-gap': 'var(--glow-gap)',
      },
      backgroundImage: {
        'grad-brand': 'var(--grad-brand)',
        'grad-brand-soft': 'var(--grad-brand-soft)',
      },
      spacing: {
        gutter: 'var(--gutter)',
        topbar: 'var(--topbar-h)',
      },
      maxWidth: {
        content: 'var(--content-max)',
      },
      transitionDuration: {
        1: 'var(--dur-1)',
        2: 'var(--dur-2)',
        3: 'var(--dur-3)',
      },
      transitionTimingFunction: {
        compass: 'var(--ease)',
      },
      backdropBlur: {
        glass: '16px',
      },
    },
  },
  plugins: [],
};
