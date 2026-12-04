// Implements: [ARCH-ADR-02] 路由占位（tasks.md T201，来源 plan.md#3.1 页面与前端架构）
// plan.md#3.1 路由表 11 个页面模块占位齐备；路由名/路径与 plan.md#3.1 逐一对应，本阶段不做页面实现。
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router';
import { registerAuthGuards } from './guards';
import LoginView from '../views/LoginView.vue';
import DashboardView from '../views/DashboardView.vue';
import ImportsView from '../views/ImportsView.vue';
import ImportDetailView from '../views/ImportDetailView.vue';
import AnalysisJobsView from '../views/AnalysisJobsView.vue';
import AnalysisReportsView from '../views/AnalysisReportsView.vue';
import SkillTagsView from '../views/SkillTagsView.vue';
import TargetEnterprisesView from '../views/TargetEnterprisesView.vue';
import CurriculaView from '../views/CurriculaView.vue';
import CourseDetailView from '../views/CourseDetailView.vue';
import AdjustmentsView from '../views/AdjustmentsView.vue';
import CourseUpdatesView from '../views/CourseUpdatesView.vue';
import AuditLogsView from '../views/AuditLogsView.vue';
import AdminView from '../views/AdminView.vue';

const routes: RouteRecordRaw[] = [
  // 登录 [plan.md#3.1]
  { path: '/login', name: 'login', component: LoginView },
  // 产业数据看板 [plan.md#3.1]
  { path: '/dashboard', name: 'dashboard', component: DashboardView },
  // 数据导入与分析 [plan.md#3.1]
  { path: '/imports', name: 'imports', component: ImportsView },
  { path: '/imports/:id', name: 'importDetail', component: ImportDetailView },
  // 多维查询与报告 [plan.md#3.1]
  { path: '/analysis/jobs', name: 'analysisJobs', component: AnalysisJobsView },
  { path: '/analysis/reports', name: 'analysisReports', component: AnalysisReportsView },
  // 标签治理 [plan.md#3.1]
  { path: '/skills/tags', name: 'skillTags', component: SkillTagsView },
  // 目标企业清单 [plan.md#3.1]
  { path: '/enterprises/targets', name: 'targetEnterprises', component: TargetEnterprisesView },
  // 课程维护 [plan.md#3.1]
  { path: '/curricula', name: 'curricula', component: CurriculaView },
  { path: '/courses/:id', name: 'courseDetail', component: CourseDetailView },
  // 专业调整 [plan.md#3.1]
  { path: '/adjustments', name: 'adjustments', component: AdjustmentsView },
  // 课程更新审批 [plan.md#3.1]
  { path: '/course-updates', name: 'courseUpdates', component: CourseUpdatesView },
  // 审计 [plan.md#3.1]
  { path: '/audit/logs', name: 'auditLogs', component: AuditLogsView },
  // 系统管理 [plan.md#3.1]
  { path: '/admin/:pathMatch(.*)*', name: 'admin', component: AdminView },
];

const router = createRouter({
  history: createWebHistory(),
  routes,
});

// Implements: [REQ-01] [AC-01] [AC-02] 路由守卫未登录拦截（tasks.md T205，plan.md#3.1）
registerAuthGuards(router);

export default router;
