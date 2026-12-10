/** 侧栏导航配置（AppLayout 使用）。新增页面：在 router/index.ts 加路由，再在这里挂入口。 */
import type { Component } from 'vue';
import { Bot, Gauge, MonitorPlay, Radar, Route, ScanSearch, ShieldCheck, Stethoscope, Target } from 'lucide-vue-next';

export interface NavItem {
  label: string;
  to: string;
  icon: Component;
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
    title: '求职服务',
    items: [
      { label: '驾驶舱', to: '/app/cockpit', icon: Gauge },
      { label: 'JD 透镜', to: '/app/lens', icon: ScanSearch },
      { label: '技能体检', to: '/app/check', icon: Stethoscope },
      { label: '学习路线', to: '/app/roadmap', icon: Route },
      { label: '岗位匹配', to: '/app/jobs', icon: Target },
    ],
  },
  {
    title: '市场洞察',
    items: [
      { label: '六维分析', to: '/app/insight', icon: Radar },
      { label: '数据大屏', to: '/screen', icon: MonitorPlay, external: true },
    ],
  },
  {
    title: '问数助手',
    items: [{ label: '问数助手', to: '/app/ask', icon: Bot }],
  },
  {
    title: '治理中心',
    adminOnly: true,
    items: [{ label: '标签治理', to: '/app/governance', icon: ShieldCheck, adminOnly: true }],
  },
];
