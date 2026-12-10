/** 是否开启了系统「减少动态效果」（JS 驱动的动画都要先问它） */
export function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true;
}
