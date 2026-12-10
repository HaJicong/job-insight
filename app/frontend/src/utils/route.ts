/** 安全的站内跳转目标：只接受以单个 / 开头的路径，防止开放重定向 */
export function safeRedirect(target: unknown, fallback = '/app/cockpit'): string {
  return typeof target === 'string' && target.startsWith('/') && !target.startsWith('//') ? target : fallback;
}
