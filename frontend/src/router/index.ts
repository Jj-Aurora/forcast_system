// Implements: [ARCH-ADR-02] 路由表（tasks.md T201/T302，来源 plan.md#3.1 页面与前端架构）
// plan.md#3.1 路由表 11 个页面模块；路由名/路径与 plan.md#3.1 逐一对应，组件指向 Phase 5 实际页面。
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router';
import { registerAuthGuards } from './guards';
import LoginView from '../views/LoginView.vue';
import DashboardView from '../views/dashboard/DashboardView.vue';
import ImportUploadView from '../views/imports/ImportUploadView.vue';
import ImportDetailView from '../views/ImportDetailView.vue';
import AnalysisView from '../views/analysis/AnalysisView.vue';
import TagAdminView from '../views/skills/TagAdminView.vue';
import TargetEnterpriseView from '../views/enterprises/TargetEnterpriseView.vue';
import CurriculumView from '../views/curricula/CurriculumView.vue';
import AdjustmentView from '../views/adjustments/AdjustmentView.vue';
import CourseUpdateView from '../views/course-updates/CourseUpdateView.vue';
import AuditView from '../views/audit/AuditView.vue';
import AdminView from '../views/admin/AdminView.vue';

const routes: RouteRecordRaw[] = [
  // 登录 [plan.md#3.1]
  { path: '/login', name: 'login', component: LoginView },
  // 产业数据看板 [plan.md#3.1]
  { path: '/dashboard', name: 'dashboard', component: DashboardView },
  // 数据导入与分析 [plan.md#3.1]
  { path: '/imports', name: 'imports', component: ImportUploadView },
  { path: '/imports/:id', name: 'importDetail', component: ImportDetailView },
  // 多维查询与报告 [plan.md#3.1]
  { path: '/analysis/jobs', name: 'analysisJobs', component: AnalysisView },
  { path: '/analysis/reports', name: 'analysisReports', component: AnalysisView },
  // 标签治理 [plan.md#3.1]
  { path: '/skills/tags', name: 'skillTags', component: TagAdminView },
  // 目标企业清单 [plan.md#3.1]
  { path: '/enterprises/targets', name: 'targetEnterprises', component: TargetEnterpriseView },
  // 课程维护 [plan.md#3.1]
  { path: '/curricula', name: 'curricula', component: CurriculumView },
  { path: '/courses/:id', name: 'courseDetail', component: CurriculumView },
  // 专业调整 [plan.md#3.1]
  { path: '/adjustments', name: 'adjustments', component: AdjustmentView },
  // 课程更新审批 [plan.md#3.1]
  { path: '/course-updates', name: 'courseUpdates', component: CourseUpdateView },
  // 审计 [plan.md#3.1]
  { path: '/audit/logs', name: 'auditLogs', component: AuditView },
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
