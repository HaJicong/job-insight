/** 侧栏导航配置（AppLayout 使用）。新增页面：在 router/index.ts 加路由，再在这里挂入口。 */
import type { Component } from 'vue';
import { BookmarkCheck, Bot, Gauge, MonitorPlay, Radar, Route, ScanSearch, ShieldCheck, Stethoscope, Target } from 'lucide-vue-next';

export interface NavItem {
  label: string;
  to: string;
  icon: Component;
  /** 服务编号角标（如 S1..S7） */
  badge?: string;
  /** 高亮特殊入口（数据大屏） */
  highlight?: boolean;
  /** 新标签打开（数据大屏） */
  external?: boolean;
  adminOnly?: boolean;
}

export interface NavGroup {
  title: string;
  items: NavItem[];
  adminOnly?: boolean;
}

export const navGroups: NavGroup[] = [
  {
    title: '求职领航舱',
    items: [
      { label: '驾驶舱', to: '/app/cockpit', icon: Gauge, badge: 'HUB' },
      { label: 'JD 透镜', to: '/app/lens', icon: ScanSearch, badge: 'S1' },
      { label: '技能体检', to: '/app/check', icon: Stethoscope, badge: 'S2' },
      { label: '学习路线', to: '/app/roadmap', icon: Route, badge: 'S3' },
      { label: '岗位匹配', to: '/app/jobs', icon: Target, badge: 'S4' },
      { label: '意向备选池', to: '/app/shortlist', icon: BookmarkCheck, badge: 'S4+' },
    ],
  },
  {
    title: '全域市场洞察',
    items: [
      { label: '六维分析', to: '/app/insight', icon: Radar, badge: 'S6' },
      { label: '3D 数据大屏', to: '/screen', icon: MonitorPlay, external: true, highlight: true, badge: 'LIVE' },
    ],
  },
  {
    title: 'AI 对话查数',
    items: [{ label: '问数助手', to: '/app/ask', icon: Bot, badge: 'S5' }],
  },
  {
    title: '数仓与标签治理',
    adminOnly: true,
    items: [{ label: '标签治理中心', to: '/app/governance', icon: ShieldCheck, adminOnly: true, badge: 'S7' }],
  },
];
