import { Building2, CalendarDays, FlaskConical, GitCompareArrows, LayoutDashboard, Network, Scale, Settings, Sparkles, TriangleAlert, Wallet, type LucideIcon } from 'lucide-react';

export interface NavItem {
  to: string;
  label: string;
  icon: LucideIcon;
  match: string;
  description: string;
}

export const NAV: NavItem[] = [
  { to: '/overview', label: 'Overview', icon: LayoutDashboard, match: 'overview', description: 'Your plan at a glance' },
  { to: '/life-map', label: 'Life Map', icon: Network, match: 'life-map', description: 'Goals and how they relate' },
  { to: '/schedule', label: 'Schedule', icon: CalendarDays, match: 'schedule', description: 'Commitments and weekly time' },
  { to: '/budget', label: 'Budget', icon: Wallet, match: 'budget', description: 'Income, expenses and savings' },
  { to: '/conflicts', label: 'Conflict Center', icon: TriangleAlert, match: 'conflicts', description: 'Explainable plan issues' },
  { to: '/what-if', label: 'What If?', icon: GitCompareArrows, match: 'what-if', description: 'Compare hypothetical decisions' },
  { to: '/assistant', label: 'AI Assistant', icon: Sparkles, match: 'assistant', description: 'Describe what you want to do' },
  { to: '/analysis', label: 'Decision Lab', icon: FlaskConical, match: 'analysis', description: 'Analyse a decision with the engine' },
  { to: '/decisions', label: 'Decisions', icon: Scale, match: 'decisions', description: 'What you chose and what happened' },
  { to: '/entities', label: 'Companies & Platforms', icon: Building2, match: 'entities', description: 'Plan beyond your own life' },
];

export const SETTINGS_NAV: NavItem = { to: '/settings', label: 'Profile & Settings', icon: Settings, match: 'settings', description: 'Account, preferences and security' };

export const ALL_NAV = [...NAV, SETTINGS_NAV];
